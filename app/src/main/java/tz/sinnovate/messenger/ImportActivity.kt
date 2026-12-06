/*
 * File: ImportActivity.kt
 * Purpose: Brings a WhatsApp "Export chat" into SINNO MESSENGER.
 * What it does: Receives the export when you share it to SINNO MESSENGER (a .txt file, a .zip,
 *               or the .txt plus photos), or lets you pick the file. It reads the messages,
 *               asks which person is the customer when that is unclear, keeps the last messages
 *               as AI context, saves up to 4 photos from the unanswered part, and puts the chat
 *               on the Unanswered list so the AI can draft a reply.
 * Created: 2026-12-05 (ver003)
 */
package tz.sinnovate.messenger

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.LinearLayout
import java.io.File
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

class ImportActivity : Activity() {

    private val io = Executors.newSingleThreadExecutor()
    private lateinit var body: LinearLayout
    private lateinit var store: ChatStore
    private lateinit var prefs: Prefs

    // A shared file: where it is and what it is called
    private data class Src(val uri: Uri, val name: String)

    companion object { private const val PICK = 41 }

    // [P001] Screen and where the files come from
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!InfoMode.consumeBack()) super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ChatStore(this)
        prefs = Prefs(this)
        body = UiKit.screen(this, "Import chat", onGear = null, onBack = { finish() })
        val srcs = sharedSources(intent)
        if (srcs.isNotEmpty()) start(srcs) else showHelp()
    }

    @Suppress("DEPRECATION")
    private fun sharedSources(i: Intent?): List<Src> {
        val uris = mutableListOf<Uri>()
        when (i?.action) {
            Intent.ACTION_SEND -> (i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris.add(it) }
            Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
        }
        return uris.map { Src(it, displayName(it)) }
    }

    private fun displayName(u: Uri): String = try {
        contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: (u.lastPathSegment ?: "")
    } catch (e: Exception) { u.lastPathSegment ?: "" }

    // [P002] How to export, plus a button to pick the file yourself
    private fun showHelp() {
        val c = UiKit.card(this, "How to import a chat")
        c.addView(UiKit.label(this,
            "1. In WhatsApp, open the customer's chat.\n" +
            "2. Tap ⋮ → More → Export chat.\n" +
            "3. Choose \"Include media\" so the AI can see the photos (or \"Without media\").\n" +
            "4. In the share list, choose SINNO MESSENGER.\n\n" +
            "Or, if you saved the export as a file, pick it here (.txt or .zip).", 0.95f))
        c.addView(UiKit.button(this, "Pick export file") {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "application/zip"))
            }, PICK)
        })
        body.addView(c)
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val u = data?.data
        if (requestCode == PICK && resultCode == RESULT_OK && u != null) {
            body.removeAllViews()
            start(listOf(Src(u, displayName(u))))
        }
    }

    // [P003] Read the export text (from the .txt, or the .txt inside the .zip)
    private fun start(srcs: List<Src>) {
        status("Reading the chat…")
        io.execute {
            try {
                val txt = srcs.firstOrNull { it.name.endsWith(".txt", true) }
                val zip = srcs.firstOrNull { it.name.endsWith(".zip", true) }
                var fileName: String? = null
                val text: String = when {
                    txt != null -> { fileName = txt.name; readText(txt.uri) }
                    zip != null -> {
                        fileName = zip.name
                        var t: String? = null
                        zipEntries(zip.uri) { name, bytes ->
                            if (t == null && name.endsWith(".txt", true)) {
                                t = String(bytes, Charsets.UTF_8)
                                if (chatNameFromFileOrNull(fileName) == null) fileName = name.substringAfterLast('/')
                            }
                        }
                        t ?: throw Exception("No chat text (.txt) inside the zip file")
                    }
                    srcs.size == 1 -> readText(srcs[0].uri)
                    else -> throw Exception("No chat text (.txt) found in what was shared")
                }
                val lines = ChatImport.parse(text)
                if (lines.isEmpty()) throw Exception("This does not look like a WhatsApp chat export")
                runOnUiThread { chooseCustomer(srcs, zip, fileName, lines) }
            } catch (e: Exception) {
                runOnUiThread { status("Import failed: ${e.message}") }
            }
        }
    }

    private fun chatNameFromFileOrNull(n: String?) = ChatImport.chatNameFromFile(n)

    private fun readText(u: Uri): String =
        contentResolver.openInputStream(u)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: throw Exception("Cannot open the file")

    private fun zipEntries(u: Uri, each: (String, ByteArray) -> Unit) {
        contentResolver.openInputStream(u)?.use { ins ->
            ZipInputStream(ins).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (!e.isDirectory) each(e.name, z.readBytes())
                }
            }
        } ?: throw Exception("Cannot open the zip file")
    }

    // [P004] Who is the customer? From the file name, or ask
    private fun chooseCustomer(srcs: List<Src>, zip: Src?, fileName: String?, lines: List<ChatImport.Line>) {
        val people = ChatImport.senders(lines)
        val fromFile = ChatImport.chatNameFromFile(fileName)
        val guess = when {
            fromFile != null && people.contains(fromFile) -> fromFile
            people.size == 1 -> people[0]
            else -> null
        }
        if (guess != null) { finishImport(srcs, zip, lines, guess); return }
        AlertDialog.Builder(this)
            .setTitle("Which one is the customer?")
            .setItems(people.toTypedArray()) { _, i -> finishImport(srcs, zip, lines, people[i]) }
            .setNegativeButton("Cancel") { _, _ -> finish() }
            .show()
    }

    // [P005] Save history, unanswered messages and their photos; put the chat on the Unanswered list
    private fun finishImport(srcs: List<Src>, zip: Src?, lines: List<ChatImport.Line>, customer: String) {
        status("Saving…")
        io.execute {
            try {
                val chatKey = "import|$customer"
                val pending = ChatImport.unanswered(lines, customer)
                val answeredEver = lines.any { it.sender != customer }

                // AI context: the last messages, customer = "user", your side = "assistant"
                store.setHistory(chatKey, lines.takeLast(prefs.historySize).map {
                    AiClient.Msg(if (it.sender == customer) "user" else "assistant", it.text)
                })

                // Photos: only the newest 4 among the unanswered messages
                val wanted = pending.mapNotNull { it.photo }.takeLast(4).toSet()
                val saved = HashMap<String, String>()
                val dir = File(filesDir, "imports").apply { mkdirs() }
                fun keep(name: String, bytes: ByteArray) {
                    val short = name.substringAfterLast('/')
                    if (short !in wanted || saved.containsKey(short)) return
                    val b64 = ImageUtil.toBase64Jpeg(bytes) ?: return
                    val f = File(dir, "${chatKey.hashCode()}_$short.b64")
                    f.writeText(b64)
                    saved[short] = f.absolutePath
                }
                if (wanted.isNotEmpty()) {
                    if (zip != null) zipEntries(zip.uri) { n, b -> keep(n, b) }
                    srcs.filter { it.name.substringAfterLast('/') in wanted }.forEach { s ->
                        contentResolver.openInputStream(s.uri)?.use { keep(s.name, it.readBytes()) }
                    }
                }

                val waitList = pending.map { ChatStore.WaitMsg(it.text, it.time, it.photo?.let { p -> saved[p] }) }
                if (waitList.isNotEmpty()) {
                    store.saveImported(chatKey, customer, WaListenerService.WAB, WaOpen.numberFromName(customer),
                        answeredEver, waitList, waitList.last().time)
                }
                store.log(customer, "INFO", "Imported chat: ${lines.size} messages, ${pending.size} unanswered, ${saved.size} photo(s)")
                runOnUiThread { done(customer, lines.size, pending.size, saved.size, wanted.size) }
            } catch (e: Exception) {
                runOnUiThread { status("Import failed: ${e.message}") }
            }
        }
    }

    // [P006] Result
    private fun done(customer: String, total: Int, unanswered: Int, photos: Int, photosWanted: Int) {
        body.removeAllViews()
        val c = UiKit.card(this, "Imported: $customer")
        c.addView(UiKit.label(this,
            "$total messages read.\n" +
            (if (unanswered == 0) "Nothing is waiting for a reply – your side answered last."
             else "$unanswered message(s) waiting for a reply.") +
            (if (photosWanted > 0) "\nPhotos ready for the AI: $photos of $photosWanted" +
                (if (photos < photosWanted) " (export again with \"Include media\" to add them)" else "") else ""),
            0.95f))
        if (unanswered > 0) c.addView(UiKit.button(this, "Open Unanswered") {
            startActivity(Intent(this, UnansweredActivity::class.java)); finish()
        })
        c.addView(UiKit.button(this, "Close", primary = false) { finish() })
        body.addView(c)
    }

    private fun status(s: String) {
        body.removeAllViews()
        body.addView(UiKit.card(this).apply { addView(UiKit.label(this@ImportActivity, s)) })
    }
}
