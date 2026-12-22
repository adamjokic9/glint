@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.adamtv.tv

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import app.adamtv.tv.player.VodLoadControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Movies load far ahead and wait longer after each stall; live TV behaves exactly as before. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33], manifest = Config.NONE)
class VodLoadControlTest {
    private val id = PlayerId.UNSET
    private val period = MediaSource.MediaPeriodId(Any())
    private var isLive = false

    private fun liveRules() = DefaultLoadControl.Builder().setBufferDurationsMs(10_000, 30_000, 1_000, 2_000).build()
    private val live = liveRules()
    private val control = VodLoadControl(live, 1 shl 20) { isLive }.apply { onPrepared(id) }

    private fun at(seconds: Double, rebuffering: Boolean = false) =
        LoadControl.Parameters(id, Timeline.EMPTY, period, 0, (seconds * 1_000_000).toLong(), 1f, true, rebuffering, C.TIME_UNSET)

    @Test fun moviesKeepLoadingWhereLiveStops() {
        assertTrue(control.shouldContinueLoading(at(31.0)))
        assertTrue(control.shouldContinueLoading(at(299.0)))
        assertFalse(control.shouldContinueLoading(at(300.0)))
    }

    @Test fun moviesStopLoadingWhenMemoryIsFull() {
        val a = control.allocator
        val held = List(16) { a.allocate() }   // 16 x 64 KB = the 1 MB limit
        assertFalse(control.shouldContinueLoading(at(5.0)))
        // Full: a stalled movie carries on with what it has instead of waiting forever.
        assertTrue(control.shouldStartPlayback(at(5.0, rebuffering = true)))
        a.release(held[0])
        assertTrue(control.shouldContinueLoading(at(5.0)))
    }

    @Test fun eachStallSavesUpMore() {
        assertTrue(control.shouldStartPlayback(at(2.5)))
        for (wait in listOf(8.0, 15.0, 30.0, 30.0)) {
            assertFalse(control.shouldStartPlayback(at(wait - 0.1, rebuffering = true)))
            assertEquals((wait * 1000).toInt(), control.waitMs)
            assertTrue(control.shouldStartPlayback(at(wait, rebuffering = true)))
            assertEquals(0, control.waitMs)
        }
        // Seeking starts quickly again, and a new title starts over.
        assertTrue(control.shouldStartPlayback(at(2.5)))
        control.onPrepared(id)
        assertTrue(control.shouldStartPlayback(at(8.0, rebuffering = true)))
    }

    @Test fun liveIsUnchanged() {
        isLive = true
        val plain = liveRules().apply { onPrepared(id) }
        assertSame(live.allocator, control.allocator)
        for (s in listOf(0.0, 0.9, 1.0, 1.9, 2.0, 9.0, 10.0, 20.0, 29.0, 30.0, 25.0, 10.0, 9.9, 15.0)) {
            assertEquals("loading at $s", plain.shouldContinueLoading(at(s)), control.shouldContinueLoading(at(s)))
            for (r in listOf(false, true))
                assertEquals("start at $s, stalled $r", plain.shouldStartPlayback(at(s, r)), control.shouldStartPlayback(at(s, r)))
        }
        assertEquals(0, control.waitMs)
        isLive = false
        assertNotSame(live.allocator, control.allocator)
    }

    @Test fun memoryLimitFollowsTheDevice() {
        val mb = 1L shl 20
        assertEquals(200 * mb, VodLoadControl.targetBytes(512 * mb).toLong())
        assertEquals(102, (VodLoadControl.targetBytes(256 * mb) / mb).toInt())
        assertEquals(64 * mb, VodLoadControl.targetBytes(96 * mb).toLong())
    }
}
