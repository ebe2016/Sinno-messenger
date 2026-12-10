/*
 * File: CampaignWorkspace.kt
 * Purpose: A068 – the Posts, Select & Sender and Audience pages of the five-button bar, plus the
 *          "SINNOGRAM — save post" share target (PostShareActivity).
 * What it does: Keeps local text drafts and saved shared text/links on the phone, lets you review a saved
 *               post and hand it to Android sharing (you pick WhatsApp and the recipients and confirm there),
 *               and searches existing one-to-one customer chats by name or number.
 * Created: 2026-12-10 (A068)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONObject
import java.util.UUID

/** Local drafts and shared text. WhatsApp remains the confirmation and sending surface. */
object CampaignWorkspace {
    private const val DRAFTS = "campaign_drafts"
    private const val COLLECTION = "campaign_collection"

    private fun records(ctx: Context, name: String) =
        ctx.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun posts(ctx: Context, body: LinearLayout, refresh: () -> Unit) {
        body.addView(UiKit.label(ctx, "Posts", bold = true))
        body.addView(UiKit.button(ctx, "Create post") { edit(ctx, DRAFTS, null, refresh = refresh) })
        showRecords(ctx, body, DRAFTS, refresh)
    }

    fun collection(ctx: Context, body: LinearLayout, refresh: () -> Unit) {
        body.addView(UiKit.label(ctx, "Select & Sender", bold = true))
        body.addView(UiKit.button(ctx, "Add text or link") { edit(ctx, COLLECTION, null, refresh = refresh) })
        showRecords(ctx, body, COLLECTION, refresh)
    }

    fun audience(ctx: Context, body: LinearLayout) {
        // A071: the Audience header has its own gear (Audience tools), separate from the settings gear in the top bar
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        head.addView(UiKit.label(ctx, "Audience", bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val gear = UiKit.gear(ctx, "Audience tools") { audienceTools(ctx) }
        InfoMode.mark(gear, "audience_gear")
        head.addView(gear)
        body.addView(head)
        val customers = ChatStore(ctx).allPeople().filterNot { it.group }
            .sortedByDescending { it.lastInAt }
        body.addView(UiKit.label(ctx, "${customers.size} customer chats on this device"))
        body.addView(UiKit.label(ctx, "Search by customer name or number"))
        val search = EditText(ctx).apply { isSingleLine = true; hint = "Search customers" }
        val results = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val summary = UiKit.label(ctx, "")
        fun show(query: String) {
            results.removeAllViews()
            val matches = customers.filter {
                it.name.contains(query, ignoreCase = true) || it.number?.contains(query) == true
            }
            summary.text = if (matches.size > 50) "Showing 50 of ${matches.size}. Search to narrow the list."
                else "${matches.size} matching chats"
            matches.take(50).forEach { chat ->
                val card = UiKit.card(ctx, chat.name)
                chat.number?.let { card.addView(UiKit.label(ctx, it)) }
                results.addView(card)
            }
        }
        body.addView(search)
        body.addView(summary)
        body.addView(results)
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = show(s.toString().trim())
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        show("")
    }

    // A071: Audience gear → a small menu with the AI rule tool
    private fun audienceTools(ctx: Context) {
        if (InfoMode.on) return
        dialog(ctx, "Audience tools")
            .setItems(arrayOf("🤖  AI rule – write, polish, send to the AI or a pool")) { _, _ ->
                val i = Intent(ctx, AiRuleActivity::class.java)
                if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { ctx.startActivity(i) } catch (_: Exception) { }
            }
            .setNegativeButton("Close", null)
            .create().showInWorkspace(ctx)
    }

    fun createPost(ctx: Context, refresh: () -> Unit) = edit(ctx, DRAFTS, null, refresh = refresh)

    fun importText(activity: Activity, text: String) = edit(activity, COLLECTION, null, text, activity::finish)

    private fun showRecords(ctx: Context, body: LinearLayout, name: String, refresh: () -> Unit) {
        val items = records(ctx, name).all.mapNotNull { (id, value) ->
            runCatching { id to JSONObject(value as String) }.getOrNull()
        }.sortedByDescending { it.second.optLong("updated") }
        if (items.isEmpty()) {
            body.addView(UiKit.label(ctx, if (name == DRAFTS) "No drafts yet." else "No saved posts yet. Share text or a link to SINNOGRAM — save post."))
        }
        for ((id, item) in items) {
            val card = UiKit.card(ctx, item.getString("title"))
            card.addView(UiKit.label(ctx, item.getString("text").take(180)))
            card.addView(UiKit.button(ctx, "Edit", primary = false) { edit(ctx, name, id, refresh = refresh) })
            if (name == DRAFTS) {
                card.addView(UiKit.button(ctx, "Copy to Select & Sender", primary = false) {
                    edit(ctx, COLLECTION, null, item.getString("text"), refresh, item.getString("title"))
                })
            } else {
                card.addView(UiKit.button(ctx, "Review and share") {
                    dialog(ctx, item.getString("title"))
                        .setMessage(item.getString("text"))
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Choose app") { _, _ ->
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, item.getString("text"))
                            }
                            ctx.startActivity(Intent.createChooser(share, "Choose WhatsApp to select recipients").apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        }.create().showInWorkspace(ctx)
                })
            }
            body.addView(card)
        }
    }

    private fun edit(
        ctx: Context, name: String, id: String?, initialText: String = "",
        refresh: () -> Unit, initialTitle: String = ""
    ) {
        val preferences = records(ctx, name)
        val item = preferences.getString(id ?: "", null)?.let { JSONObject(it) }
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val title = EditText(ctx).apply {
            hint = "Title"; isSingleLine = true; setText(item?.optString("title") ?: initialTitle)
        }
        val caption = EditText(ctx).apply {
            hint = "Post text or link"; minLines = 3; maxLines = 6
            setText(item?.optString("text") ?: initialText)
        }
        content.addView(title)
        content.addView(caption)
        val d = dialog(ctx, if (name == DRAFTS) "Post draft" else "Save to Select & Sender")
            .setView(content).setPositiveButton("Save", null)
            .setNegativeButton("Cancel") { _, _ -> if (ctx is PostShareActivity) ctx.finish() }
            .setOnCancelListener { if (ctx is PostShareActivity) ctx.finish() }
            .create()
        d.showInWorkspace(ctx)
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val headline = title.text.toString().trim()
            val message = caption.text.toString().trim()
            if (headline.isEmpty()) {
                title.error = "Enter a title"
                return@setOnClickListener
            }
            if (message.isEmpty()) {
                caption.error = "Enter post text or a link"
                return@setOnClickListener
            }
            val saved = JSONObject().put("title", headline).put("text", message)
                .put("updated", System.currentTimeMillis())
            preferences.edit().putString(id ?: UUID.randomUUID().toString(), saved.toString()).apply()
            d.dismiss()
            refresh()
        }
    }

    private fun AlertDialog.showInWorkspace(ctx: Context) {
        if (ctx !is Activity) window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        show()
    }

    private fun dialog(ctx: Context, title: String) = AlertDialog.Builder(ctx).setTitle(title)
}

class PostShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Prefs(this).locked || intent.action != Intent.ACTION_SEND || intent.type != "text/plain") {
            finish()
            return
        }
        val shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (shared.isNullOrBlank()) {
            android.widget.Toast.makeText(this, "No shared text or link was received.", android.widget.Toast.LENGTH_LONG).show()
            finish()
            return
        }
        CampaignWorkspace.importText(this, shared)
    }
}
