package app.adamtv.tv

import app.adamtv.tv.player.LiveTape
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger

/** Pausing and rewinding live TV, over a made-up channel. */
class LiveTapeTest {
    private lateinit var dir: File
    private val open = AtomicInteger()

    @Before fun setUp() { dir = Files.createTempDirectory("tape").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    /** A connection that delivers what the test puts in. */
    private inner class Feed : LiveTape.Upstream() {
        val data = LinkedBlockingQueue<Any>()
        private var cur = ByteArray(0)
        private var at = 0
        @Volatile var closed = false
        init { open.incrementAndGet() }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at == cur.size) {
                when (val d = data.take()) { is ByteArray -> { cur = d; at = 0 }; is IOException -> throw d; else -> return -1 }
            }
            val n = minOf(len, cur.size - at)
            System.arraycopy(cur, at, b, off, n); at += n
            return n
        }
        override fun close() { if (!closed) { closed = true; open.decrementAndGet() } }
    }

    private var count = 0

    /** [seconds] of video from [fromMs] on the stream's clock: a key picture and a PAT every second, [filler] packets between. */
    private fun video(fromMs: Long, seconds: Int, filler: Int = 20): ByteArray {
        val out = ByteArrayOutputStream()
        fun packet(pid: Int, start: Boolean, clock: Long? = null, key: Boolean = false) {
            val p = ByteArray(188) { 0x47 }   // sync bytes everywhere, so losing step would show
            p[1] = ((if (start) 0x40 else 0) or (pid shr 8)).toByte(); p[2] = pid.toByte()
            p[3] = if (clock != null) 0x30 else 0x10
            if (clock != null) {
                val c = (clock * 90) and ((1L shl 33) - 1)
                p[4] = 7; p[5] = (0x10 or if (key) 0x40 else 0).toByte()
                p[6] = (c shr 25).toByte(); p[7] = (c shr 17).toByte(); p[8] = (c shr 9).toByte(); p[9] = (c shr 1).toByte(); p[10] = (c shl 7).toByte()
            }
            val n = count++
            for (i in 0..3) p[180 + i] = (n shr (8 * i)).toByte()
            out.write(p)
        }
        for (s in 0 until seconds) {
            packet(0, true); packet(256, true, fromMs + s * 1000L, key = true)
            repeat(filler) { packet(256, false) }
            packet(256, false, fromMs + s * 1000L + 500)
        }
        return out.toByteArray()
    }

    private fun tape(keepMs: Long = 600_000, free: () -> Long = { 1L shl 40 }, segment: Long = 40_000) =
        LiveTape(dir, { keepMs }, free, segmentBytes = segment, retryDelayMs = 10)

    private fun LiveTape.Reader.bytes(n: Int): ByteArray {
        val b = ByteArray(n); var at = 0
        while (at < n) { val k = read(b, at, minOf(1000, n - at)); if (k < 0) break; at += k }
        return b.copyOf(at)
    }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!ok()) { if (System.currentTimeMillis() > until) fail("Waited for $what"); Thread.sleep(5) }
    }

    @Test fun playsStraightThroughAndKeepsACopy() {
        val t = tape(); val f = Feed(); val v = video(0, 30)
        f.data.add(v)
        val r = t.attach("a", f) { Feed() }
        assertArrayEquals(v, r.bytes(v.size))
        assertEquals(29_500, t.endMs - t.startMs)
        val m = t.markAt(t.endMs - 10_000)!!
        assertEquals(19_000, m.ms)
        assertEquals(0, m.offset % 188)
        assertArrayEquals(v.copyOfRange(m.offset.toInt(), m.offset.toInt() + 40_000), t.reader(m.offset).bytes(40_000))
        assertTrue(r.close())
    }

    @Test fun pausingCarriesOnOverTheSameConnection() {
        val t = tape(); val f = Feed(); val a = video(0, 10); val b = video(10_000, 60)
        f.data.add(a)
        val r = t.attach("a", f) { Feed() }
        assertArrayEquals(a, r.bytes(a.size))
        assertTrue(t.detach())
        f.data.add(b)
        waitFor("the recording") { t.endMs >= 69_500 }
        // The player's own reader goes on exactly where it was, now from the files.
        assertArrayEquals(b, r.bytes(b.size))
        assertFalse("the connection belongs to the tape now", r.close())
        assertFalse(f.closed)
        assertEquals(1, open.get())
        t.halt(); f.data.add(Unit); t.awaitClosed(2_000)
        assertEquals(0, open.get())
    }

    @Test fun pausingWhileTheReaderWaitsForData() {
        val t = tape(); val f = Feed(); val a = video(0, 10); val b = video(10_000, 5)
        f.data.add(a)
        val r = t.attach("a", f) { Feed() }
        r.bytes(a.size)
        var got = ByteArray(0)
        val th = kotlin.concurrent.thread { got = r.bytes(b.size) }
        Thread.sleep(50)
        t.detach()
        for (i in b.indices step 7_777) f.data.add(b.copyOfRange(i, minOf(i + 7_777, b.size)))
        th.join(5_000)
        assertArrayEquals(b, got)
    }

    @Test fun aFeedThatStartsOverIsABreak() {
        val t = tape(); val f = Feed(); val a = video(500_000, 10); val b = video(0, 10)
        f.data.add(a + b)
        val r = t.attach("a", f) { Feed() }
        // Straight from the server nothing changes: the player sees everything.
        assertArrayEquals(a + b, r.bytes(a.size + b.size))
        assertEquals(19_000, t.endMs)
        // From the files it stops at the break, and can be opened again right after it.
        val again = t.reader(0)
        assertArrayEquals(a, again.bytes(a.size + b.size))
        assertEquals(again.next, t.cutAfter(1_000))
        assertArrayEquals(b, t.reader(again.next!!.offset).bytes(b.size))
    }

    @Test fun theClockWrapsAround() {
        val t = tape(); val f = Feed(); val v = video((1L shl 33) / 90 - 5_000, 20)
        f.data.add(v)
        t.attach("a", f) { Feed() }.bytes(v.size)
        assertEquals(19_500.0, t.endMs.toDouble(), 5.0)
        assertNull(t.cutAfter(0))
    }

    @Test fun aDroppedConnectionIsOpenedAgainAndHistoryStays() {
        val t = tape(); val f = Feed(); val g = Feed(); g.close(); val a = video(0, 10); val b = video(900_000, 10)
        f.data.add(a)
        val r = t.attach("a", f) { assertTrue("one connection at a time", f.closed); g }
        r.bytes(a.size)
        t.detach()
        f.data.add(IOException("dropped")); g.data.add(b)
        waitFor("the second connection") { t.endMs >= 19_000 }
        assertEquals(0, r.read(ByteArray(10), 0, 10).coerceAtLeast(0))
        assertEquals(a.size.toLong(), r.next!!.offset)
        assertArrayEquals(b, t.reader(r.next!!.offset).bytes(b.size))
        assertEquals(0, t.startMs)
    }

    @Test fun givesUpWhenTheChannelStaysAway() {
        val t = tape(); val f = Feed(); val a = video(0, 10)
        f.data.add(a)
        val r = t.attach("a", f) { throw IOException("refused") }
        r.bytes(a.size); t.detach()
        f.data.add(Unit)
        waitFor("giving up") { t.failed }
        assertEquals(1_880, t.reader(0).bytes(1_880).size)   // what's kept still plays
        assertThrows(IOException::class.java) { r.read(ByteArray(10), 0, 10) }
    }

    @Test fun keepsOnlyTheChosenTime() {
        val t = tape(keepMs = 20_000); val f = Feed(); val v = video(0, 200)
        f.data.add(v)
        t.attach("a", f) { Feed() }.bytes(v.size)
        assertTrue("${t.endMs - t.startMs}", t.endMs - t.startMs in 20_000..45_000)
        assertTrue(dir.listFiles()!!.size < 8)
        // Someone paused for longer than that carries on from the oldest that's left.
        val r = t.reader(0)
        assertEquals(-1, r.read(ByteArray(10), 0, 10))
        assertEquals(t.startMs, r.next!!.ms)
        assertEquals(188, t.reader(r.next!!.offset).bytes(188).size)
    }

    @Test fun aFullDeviceTurnsRewindOffButKeepsPlaying() {
        var free = 1L shl 40
        val t = tape(free = { free }); val f = Feed(); val a = video(0, 60); val b = video(60_000, 60)
        f.data.add(a + b)
        val r = t.attach("a", f) { Feed() }
        assertArrayEquals(a, r.bytes(a.size))
        free = 0
        assertArrayEquals(b, r.bytes(b.size))
        assertFalse(t.ready); assertFalse(t.detach())
        assertTrue(r.close())
    }

    @Test fun anotherChannelStartsEmptyAndTheSameOneGoesOn() {
        val t = tape(); val f = Feed(); val v = video(0, 10)
        f.data.add(v)
        t.attach("a", f) { Feed() }.bytes(v.size)
        val g = Feed(); g.data.add(v)
        t.attach("a", g) { Feed() }.bytes(v.size)
        assertEquals(19_000, t.endMs - t.startMs)
        val h = Feed(); h.data.add(v)
        val r = t.attach("b", h) { Feed() }
        r.bytes(v.size)
        assertEquals(9_500, t.endMs - t.startMs)
        assertArrayEquals(v, t.reader(t.markAt(0)!!.offset).bytes(v.size))
    }

    @Test fun aSlowOldConnectionDoesntHoldUpOrMixIntoTheNewOne() {
        val t = tape(); val f = Feed(); val v = video(0, 10)
        f.data.add(v)
        val old = t.attach("a", f) { Feed() }
        old.bytes(v.size)
        val stuck = kotlin.concurrent.thread { runCatching { old.read(ByteArray(188), 0, 188) } }
        Thread.sleep(50)
        val g = Feed(); g.data.add(v)
        val r = t.attach("a", g) { Feed() }
        assertArrayEquals(v, r.bytes(v.size))
        f.data.add(ByteArray(188)); stuck.join(2_000)
        assertArrayEquals(v, t.reader(r.fromOffset).bytes(v.size))
    }

    @Test fun startsInTheMiddleOfAPacket() {
        val t = tape(); val f = Feed(); val v = video(0, 10)
        f.data.add(ByteArray(100) { 1 } + v)
        t.attach("a", f) { Feed() }.bytes(v.size + 100)
        assertEquals(9_500, t.endMs)
        assertEquals(100, t.markAt(5_000)!!.offset % 188)
    }
}
