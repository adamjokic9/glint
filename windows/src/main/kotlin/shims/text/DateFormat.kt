package android.text.format

import android.content.Context
import java.text.SimpleDateFormat

object DateFormat {
    /** Follows the system's short time format (Windows regional settings as Java reports them). */
    fun is24HourFormat(ctx: Context): Boolean {
        val f = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) as? SimpleDateFormat ?: return true
        return f.toPattern().let { 'H' in it || 'k' in it }
    }
}
