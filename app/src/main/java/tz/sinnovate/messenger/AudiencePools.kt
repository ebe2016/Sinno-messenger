/*
 * File: AudiencePools.kt
 * Purpose: The people a polished AI-rule message is sent to (A071): the current pool and saved pools.
 * What it does: A pool is a named list of people (name + phone number) picked from phone contacts or existing chats.
 *               The current pool and the saved pools live in files/audience_pools.json (only on this phone). Saved
 *               pools can be loaded, renamed and deleted. Numbers are compared by their digits, so the same person
 *               is never added twice.
 * Created: 2026-12-10 (A071)
 */
package tz.sinnovate.messenger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

object AudiencePools {

    const val FILE = "audience_pools.json"

    data class Member(val name: String, val number: String)
    data class Pool(val id: String, val name: String, val members: List<Member>, val updated: Long)

    // ---------- pure helpers (mirrored in tools/test_ai_rule_a071.py) ----------

    // Digits WhatsApp can open: Tanzanian 0712… becomes 255712…; other numbers keep their digits
    fun cleanNumber(raw: String): String? {
        CustomerButtons.normalizePhone(raw)?.let { return it.filter { c -> c.isDigit() } }
        val d = raw.filter { it.isDigit() }
        return if (d.length in 8..15) d else null
    }

    fun sameNumber(a: String, b: String): Boolean {
        val x = cleanNumber(a) ?: return false
        val y = cleanNumber(b) ?: return false
        return x == y || (x.length >= 9 && y.length >= 9 && x.takeLast(9) == y.takeLast(9))
    }

    // Adds people that are not in the pool yet (by number)
    fun merge(pool: List<Member>, add: List<Member>): List<Member> {
        val out = pool.toMutableList()
        for (m in add) {
            val n = cleanNumber(m.number) ?: continue
            if (out.none { sameNumber(it.number, n) }) out.add(Member(m.name.trim().ifBlank { "+$n" }, n))
        }
        return out
    }

    fun remove(pool: List<Member>, number: String): List<Member> = pool.filterNot { sameNumber(it.number, number) }

    // The people a batch goes to: valid numbers, no repeats, at most the batch cap
    fun batch(pool: List<Member>, cap: Int): List<Member> = merge(emptyList(), pool).take(CustomerButtons.clampCap(cap))

    fun cleanName(s: String): String = s.trim().replace(Regex("\\s+"), " ").take(40)

    fun membersToJson(list: List<Member>): JSONArray =
        JSONArray().also { a -> list.forEach { a.put(JSONObject().put("name", it.name).put("number", it.number)) } }

    fun membersFrom(a: JSONArray?): List<Member> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { o -> Member(o.optString("name"), o.optString("number")) }?.takeIf { it.number.isNotBlank() }
        }

    // ---------- storage ----------

    private val lock = Any()
    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, FILE)
    private fun load(ctx: Context): JSONObject =
        file(ctx).let { f -> if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrElse { JSONObject() } else JSONObject() }
    private fun save(ctx: Context, o: JSONObject) = file(ctx).writeText(o.toString())

    fun current(ctx: Context): List<Member> = synchronized(lock) { membersFrom(load(ctx).optJSONArray("current")) }

    fun setCurrent(ctx: Context, list: List<Member>) = synchronized(lock) {
        val o = load(ctx); o.put("current", membersToJson(list)); save(ctx, o)
    }

    fun pools(ctx: Context): List<Pool> = synchronized(lock) {
        val p = load(ctx).optJSONObject("pools") ?: JSONObject()
        val out = mutableListOf<Pool>()
        p.keys().forEach { id ->
            p.optJSONObject(id)?.let { o -> out.add(Pool(id, o.optString("name"), membersFrom(o.optJSONArray("members")), o.optLong("updated"))) }
        }
        out.sortedByDescending { it.updated }
    }

    // Saves the list under a name (id null = new pool); returns the pool id
    fun savePool(ctx: Context, id: String?, name: String, members: List<Member>): String = synchronized(lock) {
        val o = load(ctx)
        val p = o.optJSONObject("pools") ?: JSONObject()
        val pid = id ?: UUID.randomUUID().toString()
        p.put(pid, JSONObject().put("name", cleanName(name).ifBlank { "Pool" }).put("members", membersToJson(members))
            .put("updated", System.currentTimeMillis()))
        o.put("pools", p); save(ctx, o)
        pid
    }

    fun rename(ctx: Context, id: String, name: String) = synchronized(lock) {
        val o = load(ctx)
        o.optJSONObject("pools")?.optJSONObject(id)?.let { it.put("name", cleanName(name).ifBlank { "Pool" }); save(ctx, o) }
    }

    fun delete(ctx: Context, id: String) = synchronized(lock) {
        val o = load(ctx)
        o.optJSONObject("pools")?.let { it.remove(id); save(ctx, o) }
    }
}
