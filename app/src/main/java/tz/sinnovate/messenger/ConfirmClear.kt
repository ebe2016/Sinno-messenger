/*
 * File: ConfirmClear.kt
 * Purpose: Optional two-tap confirmation before removing a Waiting or Officer row.
 * What it does: When confirmClear is on, the first tap changes the button to
 *               "Tap again to clear" for 3 seconds; a second tap in that window runs the action.
 *               When the preference is off, one tap clears immediately.
 * Created: 2026-12-06 (ver015)
 */
package tz.sinnovate.messenger

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import android.widget.Toast

object ConfirmClear {

    private val main = Handler(Looper.getMainLooper())

    fun bind(btn: TextView, prefs: Prefs, label: String = "Clear", overlayHint: Boolean = false, onClear: () -> Unit) {
        var armed = false
        var revert: Runnable? = null
        val idleColor = btn.currentTextColor
        fun reset() {
            armed = false
            btn.text = label
            btn.setTextColor(idleColor)
            btn.background = null
            revert?.let { main.removeCallbacks(it) }
        }
        btn.text = label
        btn.setOnClickListener {
            if (InfoMode.on) {
                InfoMode.showHelp(btn.context, "clear", overlayHint)
                return@setOnClickListener
            }
            if (!prefs.confirmClear) {
                onClear()
                Toast.makeText(btn.context, "Cleared", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!armed) {
                armed = true
                btn.text = "Tap again to clear"
                btn.setTextColor(Color.WHITE)
                val d = (8 * btn.resources.displayMetrics.density).toInt()
                btn.background = GradientDrawable().apply {
                    setColor(0xFFC0392B.toInt())
                    cornerRadius = d.toFloat()
                }
                btn.setPadding(btn.paddingLeft, btn.paddingTop, btn.paddingRight, btn.paddingBottom)
                revert = Runnable { reset() }
                main.postDelayed(revert!!, 3000)
            } else {
                reset()
                onClear()
                Toast.makeText(btn.context, "Cleared", Toast.LENGTH_SHORT).show()
            }
        }
        InfoMode.mark(btn, "clear")
    }
}
