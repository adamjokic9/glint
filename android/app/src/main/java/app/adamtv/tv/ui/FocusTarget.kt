package app.adamtv.tv.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo

/**
 * A focus target that knows whether its item is on screen. A redirect such as
 * `focusProperties { enter = ... }` must never name a FocusRequester whose item isn't there (a
 * card further down a lazy list, for example): Compose throws and the app closes. Use [orDefault].
 */
class FocusTarget {
    val requester = FocusRequester()
    internal var attached = 0

    /** The target while it's on screen, else Compose's normal choice. */
    fun orDefault(): FocusRequester = if (attached > 0) requester else FocusRequester.Default
}

fun Modifier.focusTargetOf(t: FocusTarget): Modifier = focusRequester(t.requester).then(TrackElement(t))

private data class TrackElement(val t: FocusTarget) : ModifierNodeElement<TrackNode>() {
    override fun create() = TrackNode(t)
    override fun update(node: TrackNode) {
        if (node.t === t) return
        if (node.isAttached) { node.t.attached--; t.attached++ }
        node.t = t
    }
    override fun InspectorInfo.inspectableProperties() { name = "focusTargetOf" }
}

private class TrackNode(var t: FocusTarget) : Modifier.Node() {
    override fun onAttach() { t.attached++ }
    override fun onDetach() { t.attached-- }
}
