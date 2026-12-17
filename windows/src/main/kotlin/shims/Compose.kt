package androidx.compose.ui.platform

import android.content.AppContext
import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf

val LocalContext = staticCompositionLocalOf<Context> { AppContext }

/** Android's Configuration: only the screen size in dp, which the shared screens read. */
class Configuration(val screenWidthDp: Int, val screenHeightDp: Int)

/** Set by Main.kt to the window's size (in the app's scaled dp). */
val LocalConfiguration = androidx.compose.runtime.compositionLocalOf { Configuration(960, 540) }
