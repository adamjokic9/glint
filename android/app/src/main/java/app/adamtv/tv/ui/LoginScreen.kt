package app.adamtv.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.R
import app.adamtv.tv.data.Account
import app.adamtv.tv.data.Accounts
import app.adamtv.tv.data.Credentials
import app.adamtv.tv.data.XtreamApi
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun LoginScreen(onCancel: (() -> Unit)?) {
    var name by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val fr = remember { FocusRequester() }
    if (onCancel != null) BackHandler(onBack = onCancel)

    fun submit() {
        if (busy) return
        if (server.isBlank() || user.isBlank() || pass.isBlank()) { error = "Fill in the server, username and password."; return }
        busy = true; error = null
        scope.launch {
            try {
                val api = XtreamApi(Credentials(server, user, pass))
                api.login()
                val host = api.credentials.server.substringAfter("://").substringBefore(':').substringBefore('/')
                Accounts.add(Account(UUID.randomUUID().toString(), name.trim().ifBlank { host }, api.credentials))
            } catch (e: Exception) {
                error = e.message ?: "Couldn't sign in."
            }
            busy = false
        }
    }

    GlowBackground {
        Row(Modifier.fillMaxSize().padding(60.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Image(painterResource(R.mipmap.ic_launcher), null, Modifier.size(96.dp))
                SpacerH(20.dp)
                T("AdamTV", size = 40.sp, weight = FontWeight.Bold)
                SpacerH(8.dp)
                T("Sign in with your Xtream Codes details.", size = 16.sp, color = C.dim)
                T("Your login stays on this device.", size = 14.sp, color = C.dim)
            }
            Column(Modifier.width(440.dp).card(radius = 22.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                T(if (onCancel != null) "Add playlist" else "Sign in", size = 22.sp, weight = FontWeight.Bold)
                TvTextField(server, { server = it }, "Server (http://example.com:8080)", Modifier.fillMaxWidth().focusRequester(fr))
                TvTextField(user, { user = it }, "Username", Modifier.fillMaxWidth())
                TvTextField(pass, { pass = it }, "Password", Modifier.fillMaxWidth(), password = true, onDone = { submit() })
                TvTextField(name, { name = it }, "Playlist name (optional)", Modifier.fillMaxWidth())
                error?.let { T(it, color = C.bad, size = 13.sp, maxLines = 3) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pill(if (busy) "Signing in…" else "Sign in", { submit() }, icon = Icons.AutoMirrored.Filled.Login, primary = true)
                    if (onCancel != null) Pill("Cancel", onCancel)
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
}
