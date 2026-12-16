// Compile-only stand-ins for androidx.lifecycle, used only with -PlocalStubs=true in sessions
// that can't reach Google's Maven repository. Real builds use the real library.
package androidx.lifecycle

abstract class Lifecycle {
    enum class Event { ON_CREATE, ON_START, ON_RESUME, ON_PAUSE, ON_STOP, ON_DESTROY, ON_ANY }
    abstract fun addObserver(observer: LifecycleObserver)
    abstract fun removeObserver(observer: LifecycleObserver)
}
interface LifecycleObserver
fun interface LifecycleEventObserver : LifecycleObserver { fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) }
interface LifecycleOwner { val lifecycle: Lifecycle }
