package app.adamtv.tv.data

import android.util.JsonReader
import android.util.JsonToken
import java.io.Reader

/**
 * Streams a JSON array of flat objects, keeping only the fields we need. Xtream panels send ids
 * and numbers as strings or numbers interchangeably, so every value comes back as a string.
 * An empty result sent as {} or "" gives an empty list.
 */
fun readFlatArray(source: Reader, fields: Set<String>): List<Map<String, String>> {
    val r = JsonReader(source)
    r.isLenient = true
    val out = ArrayList<Map<String, String>>()
    if (r.peek() != JsonToken.BEGIN_ARRAY) return out
    r.beginArray()
    while (r.hasNext()) {
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
        val row = HashMap<String, String>(fields.size * 2)
        r.beginObject()
        while (r.hasNext()) {
            val name = r.nextName()
            if (name in fields) row[name] = readScalar(r) else r.skipValue()
        }
        r.endObject()
        out.add(row)
    }
    r.endArray()
    return out
}

fun readScalar(r: JsonReader): String = when (r.peek()) {
    JsonToken.STRING, JsonToken.NUMBER -> r.nextString()
    JsonToken.BOOLEAN -> if (r.nextBoolean()) "1" else "0"
    JsonToken.NULL -> { r.nextNull(); "" }
    else -> { r.skipValue(); "" }
}
