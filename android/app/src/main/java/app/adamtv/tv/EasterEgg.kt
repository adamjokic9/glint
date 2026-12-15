package app.adamtv.tv

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Hidden easter egg: ↑ ↑ ↓ ↓ ← → ← → on the remote shows a photo popup. Keys still work as usual. */
class EasterEgg(private val activity: Activity) {
    private val combo = intArrayOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
    )
    private val recent = ArrayDeque<Int>()
    private var dialog: Dialog? = null
    private var sound: MediaPlayer? = null

    fun onKey(e: KeyEvent) {
        if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount > 0) return
        recent.addLast(e.keyCode)
        while (recent.size > combo.size) recent.removeFirst()
        if (recent.size == combo.size && recent.toIntArray().contentEquals(combo)) {
            recent.clear()
            show()
        }
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics)

    private fun show() {
        if (dialog?.isShowing == true) return
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val p = dp(14f).toInt(); setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                cornerRadius = dp(22f)
                setColor(Color.argb(240, 20, 26, 58))
                setStroke(dp(1.5f).toInt(), Color.argb(153, 139, 92, 246))
            }
        }
        val photo = ImageView(activity).apply {
            setImageResource(R.drawable.egg)
            adjustViewBounds = true
            clipToOutline = true
            background = GradientDrawable().apply { cornerRadius = dp(14f); setColor(Color.BLACK) }
        }
        card.addView(photo, LinearLayout.LayoutParams(dp(220f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
        val caption = TextView(activity).apply {
            text = "Don't type that code in again partner"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, dp(12f).toInt(), 0, dp(2f).toInt())
        }
        caption.post {
            caption.paint.shader = LinearGradient(0f, 0f, caption.width.toFloat(), 0f,
                Color.rgb(34, 211, 238), Color.rgb(167, 139, 250), Shader.TileMode.CLAMP)
            caption.invalidate()
        }
        card.addView(caption, LinearLayout.LayoutParams(dp(220f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(TextView(activity).apply {
            text = "Press OK or Back to close"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            setTextColor(Color.argb(128, 255, 255, 255))
        })

        dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(card)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.setDimAmount(0.65f)
            setOnKeyListener { d, code, ev ->
                if (ev.action == KeyEvent.ACTION_UP && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER)) {
                    d.dismiss(); true
                } else false
            }
            setOnDismissListener { dialog = null; sound?.release(); sound = null }
            show()
        }
        // Short wild-west jingle (William Tell galop, public domain, synthesized for the app).
        sound = MediaPlayer.create(activity, R.raw.egg)?.apply {
            setOnCompletionListener { it.release(); if (sound === it) sound = null }
            start()
        }
    }
}
