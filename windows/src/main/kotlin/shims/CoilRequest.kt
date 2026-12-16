package coil.request

import android.content.Context

object ImageRequest {
    class Builder(ctx: Context) {
        private val b = coil3.request.ImageRequest.Builder(coil3.PlatformContext.INSTANCE)
        fun data(d: Any?) = apply { b.data(d) }
        fun size(px: Int) = apply { b.size(px) }
        fun build(): coil3.request.ImageRequest = b.build()
    }
}
