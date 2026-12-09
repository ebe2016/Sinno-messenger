/*
 * File: ReplyReview.kt
 * Purpose: "Reply review (Claude)" (A060): Claude checks every reply SINNOGRAM sent, every hour, and writes a
 *          daily report with instruction lines that teach ChatGPT not to repeat its mistakes.
 * What it does: record() keeps each AI reply that was sent (auto-reply, on-screen send, quick reply, draft sent
 *               from WhatsApp): time, chat, customer's latest message(s) + short context, reply, AI and model,
 *               language. Only while review is on. Nothing here ever sends a message to a customer.
 *               runDue() (WorkManager, about every hour, needs internet, catches up after the phone was
 *               offline) sends all unreviewed replies of each ended Tanzania hour to Claude in ONE call, with
 *               exactly the instructions and knowledge the replier had (persona, fixed rules, website text,
 *               live course records, NEXT UPCOMING SESSION PER COURSE). Claude answers strict JSON per reply:
 *               ok / minor / material, category, explanation, corrected reply, suggested instruction line.
 *               A material finding goes to the 🔔 bell at once, with an Android notification.
 *               At the report time (21:00 Tanzania time by default) the day's hourly results become the
 *               daily report (counts, material mistakes, recurring patterns, 1-5 suggested lines), shown on the
 *               bell with a notification and kept for 40 days. Claude errors (bad key, quota, no internet,
 *               invalid answer) use the existing AI failure bell (AiAlerts).
 *               The pure rules are in ReplyReviewLogic.kt (tools/test_reviewer_a060.py).
 * Created: 2026-12-09 (A060)
 */
package tz.sinnovate.messenger

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import tz.sinnovate.messenger.ReplyReviewLogic.Item
import tz.sinnovate.messenger.ReplyReviewLogic.Report
import tz.sinnovate.messenger.ReplyReviewLogic.Suggestion

object ReplyReview {

    const val CHANNEL = "reply_review"
    const val EXTRA_FINDING = "tz.sinnovate.messenger.REVIEW_FINDING"
    const val EXTRA_REPORT = "tz.sinnovate.messenger.REVIEW_REPORT"
    const val TAG_HOURLY = "reply_review_hourly"
    const val TAG_DAILY = "reply_review_daily"
    private const val ITEMS = "reply_review_items.json"
    private const val FINDINGS = "reply_review_findings.json"
    private const val REPORTS = "reply_review_reports.json"
    private val lock = Any()
    private val runLock = Any()
    private val io = Executors.newSingleThreadExecutor()

    data class Finding(val item: Item, val dismissed: Boolean)

    // ---- 1. recording (never throws, never blocks the caller) ----

    // [P001] One reply that was SENT (source: auto / on screen / quick reply / draft sent from WhatsApp)
    fun record(ctx: Context, chat: String, number: String?, pkg: String?, history: List<AiClient.Msg>,
               reply: String, provider: String, source: String) {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        io.execute {
            try {
                val prefs = Prefs(app)
                if (!prefs.reviewOn || reply.isBlank()) return@execute
                val run = history.takeLastWhile { it.role == "user" }
                val customer = run.joinToString("\n") { it.text }.ifBlank { history.lastOrNull { it.role == "user" }?.text ?: "" }
                val earlier = history.dropLast(run.size).takeLast(6)
                    .joinToString("\n") { (if (it.role == "user") "Customer: " else "Us: ") + it.text.take(300) }
                val item = Item(
                    id = UUID.randomUUID().toString().take(8), time = now, chat = chat,
                    number = number ?: WaOpen.numberFromName(chat), pkg = pkg,
                    customer = customer.take(1200), context = earlier.take(1500), reply = reply.take(2000),
                    provider = AiClient.label(provider), model = prefs.model(provider),
                    lang = ReplyReviewLogic.language(customer), source = source
                )
                synchronized(lock) {
                    val keep = now - ReplyReviewLogic.KEEP_ITEMS_DAYS * ReplyReviewLogic.DAY_MS
                    saveItems(app, loadItems(app).filter { it.time >= keep }.takeLast(3000) + item)
                }
            } catch (_: Exception) { }
        }
    }

    // The chat as the AI saw it: stored history plus the unanswered customer messages (call BEFORE the reply is stored)
    fun historyFor(store: ChatStore, chatKey: String): List<AiClient.Msg> = try {
        var h = store.history(chatKey)
        if (h.isEmpty() || h.last().role != "user") h = h + (store.chat(chatKey)?.pending?.map { AiClient.Msg("user", it.text) } ?: emptyList())
        h
    } catch (_: Exception) { emptyList() }

    // ---- 2. the hourly review and the daily report (WorkManager thread) ----

    // [P002] Review every ended hour that still has unreviewed replies, then make any report that is due.
    // includeCurrentHour = "Run review now" in AI jobs (the current hour too).
    fun runDue(ctx: Context, includeCurrentHour: Boolean = false): String {
        synchronized(runLock) { return runLocked(ctx.applicationContext, includeCurrentHour) }
    }

    private fun runLocked(app: Context, includeCurrentHour: Boolean): String {
        val prefs = Prefs(app)
        if (!prefs.reviewOn) return "Off"
        val key = prefs.apiKey("claude").trim()
        if (key.isBlank()) { prefs.reviewLastLine = ReplyReviewLogic.NO_KEY; return ReplyReviewLogic.NO_KEY }
        val now = System.currentTimeMillis()
        val pending = synchronized(lock) { loadItems(app) }
            .filter { it.verdict.isEmpty() && (includeCurrentHour || ReplyReviewLogic.dueForReview(it.time, now)) }
        var reviewed = 0
        var material = 0
        var failed: String? = null
        if (pending.isNotEmpty()) {
            try { CourseData.refreshIfStale(prefs) } catch (_: Exception) { }
            val system = ReplyReviewLogic.reviewerSystem(AiClient.systemFor(prefs, "the customer", false, emptyList()))
            val groups = try { AutoReplyLog.load(app).filter { it.outcome == "GROUP" } } catch (_: Exception) { emptyList() }
            val hours = pending.groupBy { ReplyReviewLogic.hourStart(it.time) }.toSortedMap()
            outer@ for ((_, hourItems) in hours) {
                for (batch in hourItems.chunked(ReplyReviewLogic.MAX_PER_CALL)) {
                    val glog = batch.associate { b ->
                        b.id to groups.filter { g -> g.chat == b.chat && g.time in (b.time - 600_000L)..(b.time + 3 * ReplyReviewLogic.HOUR_MS) }
                            .joinToString("; ") { g -> ReplyReviewLogic.clock(g.time) + " " + g.detail }
                    }
                    var verdicts: List<ReplyReviewLogic.Verdict>? = null
                    try {
                        val raw = AiClient.askDirect("claude", key, prefs.reviewModel, system,
                            listOf(AiClient.Msg("user", ReplyReviewLogic.batchMessage(batch, glog))), maxTokens = 8000)
                        verdicts = ReplyReviewLogic.parseVerdicts(raw)
                    } catch (e: Exception) {
                        if (e is IllegalArgumentException || e is org.json.JSONException)
                            AiAlerts.failedMessage("claude", key, "Reply review: Claude's answer was not valid JSON")
                        failed = AutoReplyLog.scrub(e.message ?: "Claude failed")
                    }
                    if (verdicts == null) break@outer
                    val at = System.currentTimeMillis()
                    val byId = verdicts.associateBy { it.id }
                    synchronized(lock) {
                        saveItems(app, loadItems(app).map { x -> byId[x.id]?.let { v -> ReplyReviewLogic.apply(x, v, at) } ?: x })
                    }
                    for (b in batch) {
                        val v = byId[b.id] ?: continue
                        reviewed++
                        if (ReplyReviewLogic.ringsBell(v)) {
                            material++
                            addFinding(app, ReplyReviewLogic.apply(b, v, at))
                        }
                    }
                }
            }
        }
        val made = try { makeDueReports(app, prefs, System.currentTimeMillis()) } catch (_: Exception) { 0 }
        prefs.reviewLastRunAt = now
        val line = StringBuilder().append("Last review ").append(SleepSchedule.dateTime(now, prefs))
        val f = failed
        when {
            f != null -> line.append(": failed (").append(f).append(") – will try again next hour")
            pending.isEmpty() -> line.append(": nothing new to review")
            else -> line.append(": ").append(reviewed).append(" reviewed · ").append(material).append(" material")
        }
        if (made > 0) line.append(" · daily report ready")
        prefs.reviewLastLine = line.toString()
        AiAlerts.changed()
        return line.toString()
    }

    private fun makeDueReports(app: Context, prefs: Prefs, now: Long): Int {
        val min = prefs.reviewReportMinutes
        val items = synchronized(lock) { loadItems(app) }
        val latest = ReplyReviewLogic.latestDueDay(now, min)
        var made = 0
        synchronized(lock) {
            val reports = loadReports(app).toMutableList()
            val have = reports.map { it.day }.toHashSet()
            val last = java.time.LocalDate.parse(latest)
            for (back in 6 downTo 0) {
                val day = last.minusDays(back.toLong()).toString()
                if (day in have) continue
                val start = ReplyReviewLogic.reportStart(day, min)
                val end = ReplyReviewLogic.reportEnd(day, min)
                val any = items.any { it.time in start until end }
                if (!any && day != latest) continue
                if (!ReplyReviewLogic.reportReady(day, items, min, now)) continue
                val r = ReplyReviewLogic.aggregate(day, items, min, now).let { if (it.total == 0) it.copy(seen = true) else it }
                reports.add(r)
                if (r.total > 0) { made++; notifyReport(app, r) }
            }
            val keep = ReplyReviewLogic.dayKey(now - ReplyReviewLogic.KEEP_REPORTS_DAYS * ReplyReviewLogic.DAY_MS)
            saveReports(app, reports.filter { it.day >= keep }.sortedByDescending { it.day })
        }
        return made
    }

    // ---- 3. scheduling (WorkManager, Tanzania time) ----

    // [P003] Hourly review (needs internet; runs late = catches up) + the daily report at the report time
    fun schedule(ctx: Context, reportTimeChanged: Boolean = false) {
        try {
            val app = ctx.applicationContext
            val wm = WorkManager.getInstance(app)
            val prefs = Prefs(app)
            if (!prefs.reviewOn) {
                wm.cancelAllWorkByTag(TAG_HOURLY)
                wm.cancelAllWorkByTag(TAG_DAILY)
                return
            }
            val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val hourly = PeriodicWorkRequest.Builder(ReplyReviewWorker::class.java, 1, TimeUnit.HOURS)
                .setConstraints(net).addTag(TAG_HOURLY).build()
            wm.enqueueUniquePeriodicWork(TAG_HOURLY, ExistingPeriodicWorkPolicy.KEEP, hourly)
            if (reportTimeChanged) wm.cancelAllWorkByTag(TAG_DAILY)
            scheduleDaily(app)
        } catch (_: Exception) { }
    }

    fun scheduleDaily(ctx: Context) {
        try {
            val prefs = Prefs(ctx)
            val now = System.currentTimeMillis()
            val at = ReplyReviewLogic.nextReportAt(now, prefs.reviewReportMinutes)
            val req = OneTimeWorkRequest.Builder(ReplyReviewWorker::class.java)
                .setInitialDelay(at - now + 60_000L, TimeUnit.MILLISECONDS)      // a minute after, so the last hour has ended
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(TAG_DAILY).build()
            WorkManager.getInstance(ctx.applicationContext)
                .enqueueUniqueWork(TAG_DAILY + "_" + ReplyReviewLogic.dayKey(at), ExistingWorkPolicy.KEEP, req)
        } catch (_: Exception) { }
    }

    // "Run review now" in AI jobs (background thread; includes the current hour)
    fun runNow(ctx: Context, done: (String) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            val line = try { runDue(app, includeCurrentHour = true) } catch (e: Exception) { "Review failed: " + AutoReplyLog.scrub(e.message) }
            done(line)
        }.start()
    }

    // ---- 4. bell ----

    fun findings(ctx: Context): List<Finding> = synchronized(lock) { loadFindings(ctx) }
    fun openFindings(ctx: Context): List<Finding> = findings(ctx).filter { !it.dismissed }
    fun finding(ctx: Context, id: String): Finding? = findings(ctx).firstOrNull { it.item.id == id }
    fun reports(ctx: Context): List<Report> = synchronized(lock) { loadReports(ctx) }
    fun report(ctx: Context, day: String): Report? = reports(ctx).firstOrNull { it.day == day }
    fun unseenReports(ctx: Context): List<Report> = reports(ctx).filter { !it.seen }
    fun bellCount(ctx: Context): Int = try { openFindings(ctx).size + unseenReports(ctx).size } catch (_: Exception) { 0 }

    private fun addFinding(ctx: Context, item: Item) {
        synchronized(lock) {
            val list = loadFindings(ctx).filter { it.item.id != item.id } + Finding(item, false)
            val keep = System.currentTimeMillis() - 60 * ReplyReviewLogic.DAY_MS
            saveFindings(ctx, list.filter { it.item.time >= keep }.takeLast(200))
        }
        AiAlerts.changed()
        notifyFinding(ctx, item)
    }

    fun dismissFinding(ctx: Context, id: String) {
        synchronized(lock) { saveFindings(ctx, loadFindings(ctx).map { if (it.item.id == id) it.copy(dismissed = true) else it }) }
        cancel(ctx, notifId(id))
        AiAlerts.changed()
    }

    fun markSeen(ctx: Context, day: String) {
        synchronized(lock) { saveReports(ctx, loadReports(ctx).map { if (it.day == day) it.copy(seen = true) else it }) }
        AiAlerts.changed()
    }

    // [P004] Suggestion state. "added" is set ONLY by the "Add to instructions" tap (ReplyReviewUi).
    fun setSuggestion(ctx: Context, day: String, index: Int, state: String) {
        synchronized(lock) {
            saveReports(ctx, loadReports(ctx).map { r ->
                if (r.day != day) r
                else r.copy(suggestions = r.suggestions.mapIndexed { i, s -> if (i == index) s.copy(state = state) else s })
            })
        }
    }

    // ---- 5. notifications ----

    private fun notifId(id: String) = 7600 + Math.floorMod(id.hashCode(), 900)

    private fun channel(ctx: Context): NotificationManager {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reply review (Claude)",
                NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "A material mistake in a sent AI reply, and the daily reply review report"
            })
        }
        return nm
    }

    private fun post(ctx: Context, id: Int, title: String, text: String, extra: String, value: String) {
        try {
            val nm = channel(ctx)
            if (!NotifyPrompt.canPost(ctx, CHANNEL)) return
            val i = Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(extra, value)
            val pi = PendingIntent.getActivity(ctx, id, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(id, n)
        } catch (_: Exception) { }
    }

    private fun cancel(ctx: Context, id: Int) {
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(id) } catch (_: Exception) { }
    }

    private fun notifyFinding(ctx: Context, m: Item) {
        post(ctx, notifId(m.id), "⚠ Material mistake in a reply to " + ReplyReviewLogic.mask(m.chat),
            ReplyReviewLogic.categoryLabel(m.category) + ": " + m.why, EXTRA_FINDING, m.id)
    }

    private fun notifyReport(ctx: Context, r: Report) {
        post(ctx, 7599, "Daily reply review – " + r.day,
            "${r.reviewed} reviewed · ${r.ok} OK · ${r.minor} minor · ${r.material} material" +
                if (r.suggestions.isNotEmpty()) " · ${r.suggestions.size} suggested instruction line(s)" else "",
            EXTRA_REPORT, r.day)
    }

    // ---- 6. files ----

    private fun f(ctx: Context, n: String) = File(ctx.applicationContext.filesDir, n)
    private fun readArr(ctx: Context, n: String): JSONArray = try {
        val file = f(ctx, n); if (file.exists()) JSONArray(file.readText()) else JSONArray()
    } catch (_: Exception) { JSONArray() }
    private fun write(ctx: Context, n: String, a: JSONArray) {
        try {
            val tmp = f(ctx, "$n.tmp")
            tmp.writeText(a.toString())
            tmp.renameTo(f(ctx, n))
        } catch (_: Exception) { }
    }

    private fun itemJson(x: Item): JSONObject = JSONObject()
        .put("id", x.id).put("t", x.time).put("chat", x.chat).put("num", x.number ?: "").put("pkg", x.pkg ?: "")
        .put("cust", x.customer).put("ctx", x.context).put("reply", x.reply).put("prov", x.provider)
        .put("model", x.model).put("lang", x.lang).put("src", x.source).put("v", x.verdict).put("cat", x.category)
        .put("why", x.why).put("fix", x.corrected).put("sug", x.suggestion).put("rt", x.reviewedAt)

    private fun itemOf(o: JSONObject): Item = Item(
        o.optString("id"), o.optLong("t"), o.optString("chat"), o.optString("num").ifBlank { null },
        o.optString("pkg").ifBlank { null }, o.optString("cust"), o.optString("ctx"), o.optString("reply"),
        o.optString("prov"), o.optString("model"), o.optString("lang"), o.optString("src"), o.optString("v"),
        o.optString("cat"), o.optString("why"), o.optString("fix"), o.optString("sug"), o.optLong("rt"))

    private fun loadItems(ctx: Context): List<Item> {
        val a = readArr(ctx, ITEMS)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::itemOf) }
    }
    private fun saveItems(ctx: Context, list: List<Item>) = write(ctx, ITEMS, JSONArray().apply { list.forEach { put(itemJson(it)) } })

    private fun loadFindings(ctx: Context): List<Finding> {
        val a = readArr(ctx, FINDINGS)
        return (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { Finding(itemOf(it), it.optBoolean("dismissed")) }
        }
    }
    private fun saveFindings(ctx: Context, list: List<Finding>) =
        write(ctx, FINDINGS, JSONArray().apply { list.forEach { put(itemJson(it.item).put("dismissed", it.dismissed)) } })

    private fun reportJson(r: Report): JSONObject = JSONObject()
        .put("day", r.day).put("start", r.start).put("end", r.end).put("made", r.made).put("total", r.total)
        .put("reviewed", r.reviewed).put("ok", r.ok).put("minor", r.minor).put("material", r.material)
        .put("not", r.notReviewed).put("seen", r.seen)
        .put("mistakes", JSONArray().apply { r.mistakes.forEach { put(itemJson(it)) } })
        .put("patterns", JSONArray().apply { r.patterns.forEach { put(JSONArray().put(it.first).put(it.second)) } })
        .put("sugg", JSONArray().apply { r.suggestions.forEach { put(JSONObject().put("text", it.text).put("state", it.state)) } })

    private fun reportOf(o: JSONObject): Report {
        val m = o.optJSONArray("mistakes") ?: JSONArray()
        val p = o.optJSONArray("patterns") ?: JSONArray()
        val s = o.optJSONArray("sugg") ?: JSONArray()
        return Report(o.optString("day"), o.optLong("start"), o.optLong("end"), o.optLong("made"), o.optInt("total"),
            o.optInt("reviewed"), o.optInt("ok"), o.optInt("minor"), o.optInt("material"), o.optInt("not"),
            (0 until m.length()).mapNotNull { m.optJSONObject(it)?.let(::itemOf) },
            (0 until p.length()).mapNotNull { p.optJSONArray(it)?.let { x -> x.optString(0) to x.optInt(1) } },
            (0 until s.length()).mapNotNull { s.optJSONObject(it)?.let { x -> Suggestion(x.optString("text"), x.optString("state", "new")) } },
            o.optBoolean("seen"))
    }

    private fun loadReports(ctx: Context): List<Report> {
        val a = readArr(ctx, REPORTS)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::reportOf) }
    }
    private fun saveReports(ctx: Context, list: List<Report>) = write(ctx, REPORTS, JSONArray().apply { list.forEach { put(reportJson(it)) } })
}

// WorkManager entry point: hourly review + daily report (both just call runDue; it decides what is due)
class ReplyReviewWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        try { ReplyReview.runDue(applicationContext) } catch (_: Exception) { }
        if (tags.contains(ReplyReview.TAG_DAILY)) ReplyReview.scheduleDaily(applicationContext)
        return Result.success()
    }
}
