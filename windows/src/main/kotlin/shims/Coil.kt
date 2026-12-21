// The shared code uses Coil 2 (Android only); Windows uses Coil 3 under the same names.
package coil.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale

@Composable
fun AsyncImage(model: Any?, contentDescription: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Fit) =
    coil3.compose.AsyncImage(model, contentDescription, modifier, contentScale = contentScale)
