/*
 * File: HandwritingPad.kt
 * Purpose: Handwriting to text for "Suggest a feature" (A074).
 * What it does: HandwritingPad is a white writing area: write with a finger; each stroke keeps its points and times.
 *               Undo removes the last stroke, Clear removes all. HandwritingText turns the strokes into text on the
 *               phone with Google ML Kit Digital Ink: the first time it downloads the language model (English, or
 *               Kiswahili when Google offers it – otherwise English, which also reads Kiswahili words written in
 *               Latin letters); after that it works offline and costs nothing. The text is only suggested: you
 *               correct it before it is added to the request.
 * Created: 2026-12-11 (A074)
 */
package tz.sinnovate.messenger

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.Ink

class HandwritingPad(ctx: Context) : View(ctx) {
    // One stroke = points (x, y, time ms)
    val strokes = mutableListOf<MutableList<Triple<Float, Float, Long>>>()
    private val paths = mutableListOf<Path>()
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1F2933.toInt(); style = Paint.Style.STROKE; strokeWidth = 7f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val line = Paint().apply { color = 0x2266727F; strokeWidth = 2f }
    var onChange: (() -> Unit)? = null

    init {
        setBackgroundColor(Color.WHITE)
        contentDescription = "Handwriting area: write here with your finger"
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val t = System.currentTimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)   // writing must not scroll the page
                strokes.add(mutableListOf(Triple(e.x, e.y, t)))
                paths.add(Path().apply { moveTo(e.x, e.y) })
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.historySize) {
                    strokes.last().add(Triple(e.getHistoricalX(i), e.getHistoricalY(i), e.getHistoricalEventTime(i)))
                    paths.last().lineTo(e.getHistoricalX(i), e.getHistoricalY(i))
                }
                strokes.last().add(Triple(e.x, e.y, t))
                paths.last().lineTo(e.x, e.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                onChange?.invoke()
            }
        }
        invalidate()
        return true
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        var y = height / 4f
        while (y < height) { c.drawLine(0f, y, width.toFloat(), y, line); y += height / 4f }
        paths.forEach { c.drawPath(it, pen) }
    }

    fun undo() {
        if (strokes.isNotEmpty()) { strokes.removeAt(strokes.size - 1); paths.removeAt(paths.size - 1); invalidate(); onChange?.invoke() }
    }

    fun clear() { strokes.clear(); paths.clear(); invalidate(); onChange?.invoke() }
}

object HandwritingText {
    // [P001] Strokes → text (on the phone). done(text or null, plain message) runs on the main thread.
    fun recognize(strokes: List<List<Triple<Float, Float, Long>>>, lang: String, done: (String?, String) -> Unit) {
        if (strokes.isEmpty()) { done(null, "Write something first"); return }
        val wanted = if (lang == "sw") "sw" else "en-US"
        var note = ""
        val first: DigitalInkRecognitionModelIdentifier? = try {
            DigitalInkRecognitionModelIdentifier.fromLanguageTag(wanted)
        } catch (_: Exception) { null }
        val ident = first ?: run {
            note = "Kiswahili handwriting is not offered by Google; English was used. "
            try { DigitalInkRecognitionModelIdentifier.fromLanguageTag("en-US") } catch (_: Exception) { null }
        }
        if (ident == null) { done(null, "Handwriting is not available on this phone"); return }
        val model = DigitalInkRecognitionModel.builder(ident).build()
        val mgr = RemoteModelManager.getInstance()
        val ink = Ink.builder().apply {
            strokes.forEach { s ->
                val sb = Ink.Stroke.builder()
                s.forEach { (x, y, t) -> sb.addPoint(Ink.Point.create(x, y, t)) }
                addStroke(sb.build())
            }
        }.build()
        val run = {
            val rec = DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build())
            rec.recognize(ink)
                .addOnSuccessListener { r ->
                    val text = r.candidates.firstOrNull()?.text?.trim()
                    if (text.isNullOrBlank()) done(null, note + "Could not read that – try writing larger")
                    else done(text, note + "Check the text, then tap Add")
                    rec.close()
                }
                .addOnFailureListener { e -> done(null, note + "Could not read it: " + (e.message ?: "error")); rec.close() }
        }
        mgr.isModelDownloaded(model)
            .addOnSuccessListener { have ->
                if (have) run() else {
                    done(null, "Downloading the handwriting model once (needs internet)…")
                    mgr.download(model, DownloadConditions.Builder().build())
                        .addOnSuccessListener { run() }
                        .addOnFailureListener { e -> done(null, "Could not download the handwriting model: " + (e.message ?: "error")) }
                }
            }
            .addOnFailureListener { e -> done(null, "Handwriting is not ready: " + (e.message ?: "error")) }
    }
}
