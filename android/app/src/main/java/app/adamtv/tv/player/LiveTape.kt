package app.adamtv.tv.player

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * The last half hour (or so) of the live channel being watched, kept in files so it can be paused and
 * rewound. Everything comes over the channel's one connection:
 *
 *  - Normally the player reads the channel straight from the server, and what passes is also written here.
 *  - On the first pause or rewind the connection is handed over ([detach]): a thread of our own keeps
 *    reading it, and the player reads from the files, at any point and at its own pace.
 *
 * Times are "tape time": milliseconds that follow the clock inside the stream, but never jump when the
 * feed starts over or is connected again. Such places are marked as a break; a [Reader] stops there,
 * because the player can't play across one, and playback is opened again right after it.
 */
class LiveTape(
    private val dir: File,
    /** How much to keep, in ms. */
    private val keepMs: () -> Long,
    private val freeBytes: () -> Long = { dir.usableSpace },
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val segmentBytes: Long = 8L shl 20,
    private val reserveBytes: Long = 500L shl 20,
    private val retryDelayMs: Long = 1_500,
) {
    /** An open connection to the channel. */
    abstract class Upstream {
        /** Bytes read, or -1 at the end. */
        abstract fun read(b: ByteArray, off: Int, len: Int): Int
        abstract fun close()

        /** Held while reading, so the player and our thread never read it at the same time. */
        internal val reading = ReentrantLock()
        /** Read, and later closed, by our thread instead of the player. */
        @Volatile internal var handedOver = false
    }

    /** A place playback can start from: just before a key picture. [cut] = right after a break. */
    data class Mark(val offset: Long, val ms: Long, val cut: Boolean)

    private class Segment(val file: File, val start: Long) { var size = 0L }

    /** Guards everything below. Held only briefly, never while waiting for the network. */
    private val lock = ReentrantLock()
    private val grew = lock.newCondition()

    private val segments = ArrayDeque<Segment>()
    private var writer: RandomAccessFile? = null
    private val marks = ArrayDeque<Mark>()
    private var end = 0L
    private var nextFile = 0
    private var url: String? = null
    private var up: Upstream? = null
    private var reopen: (() -> Upstream)? = null
    /** Goes up when the connection is replaced or dropped, which ends the thread reading the old one. */
    private var generation = 0
    private var pump: Thread? = null
    private var pumpFailure: IOException? = null
    private var broken = false
    /** Ends the wait between two tries to connect. */
    private val halted = lock.newCondition()

    /** The connection has been handed over: the player reads from the files. */
    val detached: Boolean get() = lock.withLock { pump != null }
    val failed: Boolean get() = lock.withLock { pumpFailure != null }
    val startMs: Long get() = lock.withLock { marks.firstOrNull()?.ms ?: tapeMs }
    val endMs: Long get() = lock.withLock { tapeMs }
    /** There's something to go back to. */
    val ready: Boolean get() = lock.withLock { !broken && marks.isNotEmpty() && end > marks.first().offset }

    // MARK: Connection

    /** A new connection to [url], read by the player itself through the returned reader. */
    fun attach(url: String, connection: Upstream, reopen: () -> Upstream): Reader {
        halt()
        lock.withLock {
            if (url != this.url || broken) wipe()
            this.url = url; up = connection; this.reopen = reopen
            connected()
            return Reader(end, tapeMs, connection, generation)
        }
    }

    /** Hands the connection over to a thread of our own. False when nothing is being kept. */
    fun detach(): Boolean = lock.withLock {
        if (pump != null) return true
        val conn = up
        if (conn == null || !ready) return false
        val gen = generation
        conn.handedOver = true
        pump = thread(name = "live-tape", isDaemon = true) { pump(conn, gen) }.also { closing = it }
        grew.signalAll()
        true
    }

    /** Lets go of the connection; what was kept stays. */
    fun halt() {
        lock.withLock {
            generation++
            // The player closes a connection it reads itself; the thread closes the one it reads.
            up = null; pump = null; pumpFailure = null
            grew.signalAll(); halted.signalAll()
        }
    }

    /** Waits until the thread has closed its connection: many accounts allow only one at a time. */
    fun awaitClosed(ms: Long) { closing?.join(ms) }
    @Volatile private var closing: Thread? = null

    /** Forgets everything, e.g. when another channel is opened. */
    fun clear() { halt(); lock.withLock { wipe(); url = null } }

    /** Files left from the last run (the app was closed while playing). */
    fun deleteLeftovers() { dir.listFiles()?.forEach { f -> if (lock.withLock { segments.none { it.file == f } }) f.delete() } }

    private fun wipe() {
        runCatching { writer?.close() }
        writer = null
        val old = segments.map { it.file }
        segments.clear(); marks.clear()
        broken = false
        if (old.isNotEmpty()) thread(isDaemon = true) { old.forEach { it.delete() } }
    }

    private fun pump(first: Upstream, gen: Int) {
        val buf = ByteArray(64 * 1024)
        var tries = 0
        var conn = first
        while (true) {
            var bytes = 0L
            var error: IOException? = null
            conn.reading.withLock {
                try {
                    while (lock.withLock { generation == gen }) {
                        val n = conn.read(buf, 0, buf.size)
                        if (n < 0) break
                        write(buf, 0, n, gen)
                        if (lock.withLock { broken }) throw IOException("Storage is full")
                        bytes += n
                    }
                } catch (e: IOException) { error = e }
                runCatching { conn.close() }
            }
            if (bytes > 1L shl 20) tries = 0
            // Dropped: connect again. What was kept stays, with a break where the gap is.
            while (true) {
                val open = lock.withLock {
                    if (generation != gen) return
                    if (broken || ++tries > MAX_TRIES) {
                        pumpFailure = error ?: IOException("The channel stopped")
                        grew.signalAll()
                        return
                    }
                    halted.await(retryDelayMs * tries, TimeUnit.MILLISECONDS)
                    if (generation != gen) return
                    reopen!!
                }
                try {
                    val c = open()
                    val mine = lock.withLock { (generation == gen).also { if (it) { up = c; connected() } } }
                    if (!mine) { runCatching { c.close() }; return }
                    conn = c
                    break
                } catch (e: IOException) { error = e }
            }
        }
    }

    // MARK: Reading

    /** Opens the tape at a mark. */
    fun reader(offset: Long): Reader = lock.withLock { Reader(offset, marks.lastOrNull { it.offset <= offset }?.ms ?: tapeMs, null, -1) }

    /** The last place to start from at or before [ms]; the oldest one if that's gone. */
    fun markAt(ms: Long): Mark? = lock.withLock { marks.lastOrNull { it.ms <= ms } ?: marks.firstOrNull() }

    /** The first break after [ms]. */
    fun cutAfter(ms: Long): Mark? = lock.withLock { marks.firstOrNull { it.cut && it.ms > ms } }

    inner class Reader internal constructor(val fromOffset: Long, val fromMs: Long, private val conn: Upstream?, private val gen: Int) {
        private var pos = fromOffset
        private var file: RandomAccessFile? = null
        private var fileSeg: Segment? = null
        @Volatile private var closed = false

        /** Where to carry on after this reader reached a break, or fell off the old end of the tape. */
        @Volatile var next: Mark? = null
            private set

        fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (true) {
                var direct = false
                try {
                    lock.withLock {
                        val oldest = segments.firstOrNull()?.start ?: end
                        if (closed) return -1
                        if (pos < oldest) { next = marks.firstOrNull(); return -1 }
                        if (pos < end) {
                            val cut = marks.firstOrNull { it.cut && it.offset > fromOffset && it.offset >= pos }
                            if (cut?.offset == pos) { next = cut; return -1 }
                            return readFile(b, off, minOf(len.toLong(), (cut?.offset ?: end) - pos).toInt())
                        }
                        if (conn != null && gen == generation && pump == null) direct = true
                        else {
                            pumpFailure?.let { throw it }
                            if (pump == null) return -1
                            grew.await(500, TimeUnit.MILLISECONDS)
                        }
                    }
                } catch (e: InterruptedException) { throw InterruptedIOException() }
                if (!direct) continue
                conn!!.reading.withLock {
                    if (!conn.handedOver) {
                        val n = conn.read(b, off, len)
                        if (n > 0) lock.withLock { if (write(b, off, n, gen)) pos = end }
                        return n
                    }
                }
            }
        }

        private fun readFile(b: ByteArray, off: Int, len: Int): Int {
            val seg = segments.last { it.start <= pos }
            if (seg !== fileSeg) { file?.close(); file = RandomAccessFile(seg.file, "r"); fileSeg = seg }
            val at = pos - seg.start
            val n = file!!.run { seek(at); read(b, off, minOf(len.toLong(), seg.size - at).toInt()) }
            if (n <= 0) throw IOException("Rewind file ended early")
            pos += n
            return n
        }

        /** True when the connection is still the player's own, and has to be closed along with this. */
        fun close(): Boolean = lock.withLock {
            closed = true
            runCatching { file?.close() }
            file = null; fileSeg = null
            if (conn == null || conn.handedOver) return false
            if (up === conn) up = null
            true
        }
    }

    // MARK: Writing

    /** False when the connection has been replaced meanwhile: what it still sends isn't wanted. */
    private fun write(b: ByteArray, off: Int, n: Int, gen: Int): Boolean = lock.withLock {
        if (gen != generation) return false
        if (broken) return true
        try {
            var o = off
            var left = n
            while (left > 0) {
                val seg = segments.lastOrNull()?.takeIf { it.size < segmentBytes && writer != null } ?: newSegment(end + (o - off))
                val k = minOf(left.toLong(), segmentBytes - seg.size).toInt()
                writer!!.write(b, o, k)
                seg.size += k; o += k; left -= k
            }
        } catch (e: IOException) {
            // Out of space: go on without rewind. Playing straight from the server isn't affected.
            wipe(); broken = true
            grew.signalAll()
            return true
        }
        scan(b, off, n)
        end += n
        grew.signalAll()
        true
    }

    private fun newSegment(start: Long): Segment {
        writer?.close()
        dir.mkdirs()   // before asking for its free space
        val keep = keepMs()
        // Whole files are dropped from the old end: by age, and when the device runs low on space.
        while (segments.size > 1) {
            val second = segments[1].start
            val old = marks.lastOrNull { it.offset <= second } ?: break
            if (tapeMs - old.ms < keep && freeBytes() > reserveBytes + segmentBytes) break
            segments.removeFirst().file.delete()
            while (marks.isNotEmpty() && marks.first().offset < second) marks.removeFirst()
        }
        if (freeBytes() < reserveBytes / 2) throw IOException("Low on space")
        val s = Segment(File(dir, "live-${nextFile++}.ts"), start)
        writer = RandomAccessFile(s.file, "rw").apply { setLength(0) }
        segments.addLast(s)
        return s
    }

    // MARK: Finding time and key pictures in the transport stream

    private var tapeMs = 0L
    private var clockPid = -1
    private var lastClock = -1L
    private var lastClockAt = 0L
    private var lastClockPos = -1L
    private var lastWriteAt = 0L
    private var lastPat = -1L
    private val head = ByteArray(HEAD)
    private var packet = 0        // bytes of the current packet seen so far

    /** A new connection: its clock and packets have nothing to do with what came before. */
    private fun connected() {
        packet = 0; clockPid = -1; lastClock = -1; lastPat = -1
        lastClockAt = now(); lastWriteAt = now()
        cut(end)
    }

    private fun cut(offset: Long) {
        // Two breaks in one spot (a connection that sent nothing) are one.
        if (marks.lastOrNull()?.offset == offset) marks.removeLast()
        marks.addLast(Mark(offset, tapeMs, true))
    }

    private fun scan(b: ByteArray, off: Int, n: Int) {
        val t = now()
        // Streams without a clock: go by the time it is.
        if (t - lastClockAt > 3_000) tapeMs += (t - lastWriteAt).coerceIn(0, 60_000)
        lastWriteAt = t
        var i = 0
        while (i < n) {
            if (packet == 0 && b[off + i] != SYNC) { i++; continue }
            if (packet < HEAD) {
                head[packet++] = b[off + i++]
                if (packet == HEAD) header(end + i - HEAD, t)
            } else {
                val skip = minOf(PACKET - packet, n - i)
                packet += skip; i += skip
                if (packet == PACKET) packet = 0
            }
        }
    }

    private fun header(at: Long, t: Long) {
        fun u(i: Int) = head[i].toInt() and 0xff
        val pid = (u(1) and 0x1f shl 8) or u(2)
        if (pid == 0 && u(1) and 0x40 != 0) {
            lastPat = at
            // No key pictures marked in this stream: any spot the player can join will do.
            if (tapeMs - (marks.lastOrNull()?.ms ?: 0) >= 3_000) marks.addLast(Mark(at, tapeMs, false))
        }
        if (u(3) and 0x20 == 0 || u(4) == 0) return
        val flags = u(5)
        if (flags and 0x10 != 0 && u(4) >= 7) {
            if (pid != clockPid && (clockPid < 0 || t - lastClockAt > 3_000)) { clockPid = pid; lastClock = -1 }
            if (pid == clockPid) clock(
                ((u(6).toLong() shl 25) or (u(7).toLong() shl 17) or (u(8).toLong() shl 9) or (u(9).toLong() shl 1) or (u(10).toLong() shr 7)) / 90, at, t)
        }
        if (flags and 0x40 != 0 && pid == clockPid) {
            val last = marks.lastOrNull()
            if (lastPat >= 0 && (last == null || lastPat > last.offset && tapeMs - last.ms >= 400)) marks.addLast(Mark(lastPat, tapeMs, false))
        }
    }

    private fun clock(ms: Long, at: Long, t: Long) {
        if (lastClock >= 0) {
            var d = ms - lastClock
            if (d < -WRAP_MS / 2) d += WRAP_MS   // the clock starts at 0 again after 26.5 hours
            // The new start usually comes with a PAT of its own, just before the clock.
            if (LiveWatch.isRestart(d * 1000)) cut(if (lastPat > lastClockPos) lastPat else at) else if (d > 0) tapeMs += d
        }
        lastClock = ms; lastClockAt = t; lastClockPos = at
    }

    private companion object {
        const val PACKET = 188
        const val HEAD = 12
        const val SYNC = 0x47.toByte()
        const val WRAP_MS = (1L shl 33) / 90
        const val MAX_TRIES = 6
    }
}
