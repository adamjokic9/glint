package android.util

/** android.util.JsonReader has the same API as Gson's streaming reader. */
typealias JsonReader = com.google.gson.stream.JsonReader
typealias JsonToken = com.google.gson.stream.JsonToken

object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val URL_SAFE = 8

    fun encodeToString(input: ByteArray, flags: Int): String {
        var enc = if (flags and URL_SAFE != 0) java.util.Base64.getUrlEncoder() else java.util.Base64.getEncoder()
        if (flags and NO_PADDING != 0) enc = enc.withoutPadding()
        return enc.encodeToString(input)
    }

    fun decode(str: String, flags: Int): ByteArray = decode(str.toByteArray(Charsets.US_ASCII), flags)

    fun decode(input: ByteArray, flags: Int): ByteArray =
        if (flags and URL_SAFE != 0) java.util.Base64.getUrlDecoder().decode(input.filterNot { it == '\n'.code.toByte() || it == '\r'.code.toByte() }.toByteArray())
        else java.util.Base64.getMimeDecoder().decode(input)
}

object Log {
    fun d(tag: String, msg: String) = 0
    fun i(tag: String, msg: String) = 0
    fun w(tag: String, msg: String) = 0
    fun e(tag: String, msg: String, t: Throwable? = null) = 0
}
