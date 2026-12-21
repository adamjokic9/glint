package app.adamtv.tv.ui

import app.adamtv.tv.desktop.KeyRepeat

/** Android KeyEvent.repeatCount for the AWT key events Compose wraps on Windows. */
val Any.repeatCount: Int get() = KeyRepeat.count(this)
