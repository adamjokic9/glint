@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.adamtv.tv.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * What the shared player loads through. Movies pass straight on to [http]. The live channel does too,
 * with a copy going to the [tape], until it's paused or rewound; then the same connection carries on in
 * the tape and this reads from there. "atvtape:" addresses play the tape from a given place.
 */
class TapeSource(
    private val http: DataSource.Factory,
    private val tape: LiveTape,
    /** Is this the live channel being watched, and should it be kept? */
    private val keep: (Uri) -> Boolean,
    private val onReader: (LiveTape.Reader) -> Unit,
) : DataSource {
    private val direct = http.createDataSource()
    private var reader: LiveTape.Reader? = null
    private var uri: Uri? = null

    override fun addTransferListener(l: TransferListener) = direct.addTransferListener(l)

    override fun open(spec: DataSpec): Long {
        uri = spec.uri
        if (spec.uri.scheme == SCHEME) {
            reader = tape.reader(spec.uri.schemeSpecificPart.toLong()).also(onReader)
            return C.LENGTH_UNSET.toLong()
        }
        // Many accounts allow one connection: the tape's has to be gone before a new one opens.
        tape.halt()
        tape.awaitClosed(1_500)
        val length = direct.open(spec)
        if (keep(spec.uri)) reader = tape.attach(spec.uri.toString(), connection(direct)) {
            val again = http.createDataSource()
            try { again.open(spec) } catch (e: java.io.IOException) { runCatching { again.close() }; throw e }
            connection(again)
        }.also(onReader)
        return length
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int = reader?.read(b, off, len) ?: direct.read(b, off, len)

    override fun getUri(): Uri? = if (uri?.scheme == SCHEME) uri else direct.uri
    override fun getResponseHeaders(): Map<String, List<String>> = if (uri?.scheme == SCHEME) emptyMap() else direct.responseHeaders

    override fun close() {
        val r = reader
        reader = null
        // A connection the tape has taken over stays open.
        if (r == null || r.close()) direct.close()
    }

    companion object {
        private const val SCHEME = "atvtape"
        fun uri(m: LiveTape.Mark) = "$SCHEME:${m.offset}"

        private fun connection(s: DataSource) = object : LiveTape.Upstream() {
            override fun read(b: ByteArray, off: Int, len: Int) = s.read(b, off, len)
            override fun close() = s.close()
        }
    }
}
