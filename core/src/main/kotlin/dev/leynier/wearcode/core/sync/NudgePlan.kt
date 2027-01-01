package dev.leynier.wearcode.core.sync

/**
 * When the phone tells the watch to look. An alert goes out at once, but a burst becomes one message; the
 * lasting "agents at work" notification changes all the time and would keep the watch's radio busy.
 */
class NudgePlan(private val gapMs: Long = 8_000, private val progressGapMs: Long = 10 * 60_000) {
    enum class Event(val delayMs: Long) { Alert(0), Progress(0), Removed(5_000) }

    private var sentAt: Long? = null
    private var plannedAt: Long? = null

    /** The time to send at, or null when a message that covers this event is already on its way. */
    fun next(event: Event, nowMs: Long): Long? {
        val gap = if (event == Event.Progress) progressGapMs else gapMs
        val last = sentAt
        if (event == Event.Progress && last != null && nowMs - last < gap) return null
        val at = maxOf(nowMs + event.delayMs, if (last == null) 0 else last + gap)
        val planned = plannedAt
        if (planned != null && planned <= at && planned >= nowMs) return null
        plannedAt = at
        return at
    }

    fun sent(nowMs: Long) {
        sentAt = nowMs
        plannedAt = null
    }
}
