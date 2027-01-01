package dev.leynier.wearcode.core.sync

import dev.leynier.wearcode.core.sync.NudgePlan.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NudgePlanTest {
    private val plan = NudgePlan(gapMs = 10, progressGapMs = 1_000)

    @Test fun anAlertGoesAtOnceAndABurstBecomesOneMore() {
        assertEquals(100, plan.next(Event.Alert, 100))
        plan.sent(100)
        assertEquals(110, plan.next(Event.Alert, 102))
        assertNull(plan.next(Event.Alert, 105))
        plan.sent(110)
        assertEquals(500, plan.next(Event.Alert, 500))
    }

    @Test fun anAlertOvertakesAPlannedRemoval() {
        assertEquals(5_100, plan.next(Event.Removed, 100))
        assertEquals(200, plan.next(Event.Alert, 200))
        assertNull(plan.next(Event.Removed, 200))
    }

    @Test fun progressIsRare() {
        assertEquals(100, plan.next(Event.Progress, 100))
        plan.sent(100)
        assertNull(plan.next(Event.Progress, 900))
        assertEquals(1_100, plan.next(Event.Progress, 1_100))
        plan.sent(1_100)
        assertEquals(1_120, plan.next(Event.Alert, 1_120))
    }

    @Test fun aPlanThatNeverRanDoesNotBlockTheNext() {
        assertEquals(100, plan.next(Event.Alert, 100))
        assertEquals(300, plan.next(Event.Alert, 300))
    }
}
