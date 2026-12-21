package app.adamtv.tv

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.adamtv.tv.player.PlayerHost
import app.adamtv.tv.player.RefreshRate
import app.adamtv.tv.ui.AppRoot
import app.adamtv.tv.ui.HoldBack

class MainActivity : ComponentActivity() {
    private val egg = EasterEgg(this)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        egg.onKey(event)
        if ((event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE) &&
            HoldBack.onBack(event.action == KeyEvent.ACTION_DOWN, event.repeatCount)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        RefreshRate.attach(this)
        setContent { AppRoot() }
    }

    override fun onStop() {
        super.onStop()
        PlayerHost.stop()
        RefreshRate.onAppStopped()
    }
}
