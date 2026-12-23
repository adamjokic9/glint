package app.adamtv.tv.player

/**
 * Notices a live channel whose picture has stopped. Channels that never showed a picture (radio,
 * offline) are left to the normal error handling.
 */
class LiveWatch {
    enum class Action { None, Reopen, GiveUp }

    private var frames = 0
    /** Pictures have been shown since the channel was last opened. */
    val showing get() = frames > 0
    private var started = false
    private var movedAt = 0L
    private var limit = HUNG_MS
    private var reopens = 0

    /** Another channel was opened. */
    fun reset(now: Long) { frames = 0; started = false; reopens = 0; limit = HUNG_MS; movedAt = now }

    /** The same channel was opened again: give it time to start, more each time (some take 15 seconds). */
    fun reopened(now: Long) { frames = 0; limit = START_MS[(reopens - 1).coerceIn(0, START_MS.size - 1)]; movedAt = now }

    /** [shown] = pictures shown by the decoder so far; [wanted] = it should be playing now. */
    fun check(now: Long, shown: Int, wanted: Boolean): Action {
        if (shown != frames) {
            frames = shown
            if (shown > 0) { started = true; movedAt = now; limit = HUNG_MS }
        }
        if (!wanted) { movedAt = now; return Action.None }
        if (now - movedAt < limit) {
            if (limit == HUNG_MS && movedAt == now) steady(now)
            return Action.None
        }
        if (!started) return Action.None
        if (reopens >= MAX_REOPENS) return Action.GiveUp
        reopens++
        lastReopen = now
        return Action.Reopen
    }

    private val jumps = ArrayDeque<Long>()

    /** The feed's clock jumped. Opened again at most 3 times a minute; [check] covers the rest. */
    fun mayReopenAfterJump(now: Long): Boolean {
        while (jumps.isNotEmpty() && now - jumps.first() > 60_000) jumps.removeFirst()
        if (jumps.size >= 3 || (jumps.isNotEmpty() && now - jumps.last() < 5_000)) return false
        jumps.addLast(now)
        return true
    }

    private var lastReopen = 0L
    /** Playing well for a minute: earlier hangs no longer count. */
    private fun steady(now: Long) { if (reopens > 0 && now - lastReopen > 60_000) reopens = 0 }

    companion object {
        const val HUNG_MS = 12_000L   // longer than the gaps of 5 to 10 s some feeds have

        /**
         * Is a jump of the stream's clock the feed starting over? Backwards: yes. Forwards it is
         * usually a few lost seconds, which play on by themselves; opening the channel again only
         * makes the server send the same gap once more.
         */
        fun isRestart(jumpUs: Long) = jumpUs <= -5_000_000 || jumpUs >= 60_000_000
        private val START_MS = longArrayOf(15_000, 25_000, 40_000)
        const val MAX_REOPENS = 5
    }
}
