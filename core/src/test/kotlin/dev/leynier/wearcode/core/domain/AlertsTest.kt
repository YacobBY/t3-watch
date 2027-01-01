package dev.leynier.wearcode.core.domain

import dev.leynier.wearcode.core.T3Json
import dev.leynier.wearcode.core.str
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlertsTest {
    private val now = Instant.parse("2027-01-01T12:00:00Z")

    private fun item(id: String, status: String = "completed", extra: String = ""): ThreadItem {
        val row = ThreadRow.parse(
            T3Json.parseToJsonElement("""{"id":"$id","projectId":"p","title":"T","status":"$status","latestRunId":"r","updatedAt":"2027-01-01T11:59:00Z"$extra}""").jsonObject,
        )!!
        return ThreadItem(row, ThreadList.status(row), emptyList())
    }

    private fun done(at: String, visited: String?) = ""","latestRunCompletedAt":"$at","lastVisitedAt":${visited?.let { "\"$it\"" }}"""
    private val approval = ""","pendingRuntimeRequest":{"id":"q1","kind":"command","createdAt":"2027-01-01T11:59:30Z"}"""
    private val fresh = done("2027-01-01T11:59:00Z", "2027-01-01T11:00:00Z")
    private val known = AlertLog(mapOf("env" to emptyMap()))

    private fun plan(log: AlertLog, vararg items: ThreadItem, mode: AlertMode = AlertMode.All, quiet: Boolean = false) =
        Alerts.plan("env", items.toList(), log, now, mode, quiet)

    @Test fun theFirstLookOnlyTakesNote() {
        val first = plan(AlertLog(), item("a", "running", approval), item("b", extra = fresh))
        assertTrue(first.post.isEmpty())
        assertEquals(setOf("a", "b"), first.current.keys)
        assertTrue(plan(first.log, item("a", "running", approval), item("b", extra = fresh)).post.isEmpty())
    }

    @Test fun eachEventIsAnnouncedOnceMostUrgentFirst() {
        val plan = plan(known, item("b", extra = fresh), item("a", "running", approval))
        assertEquals(listOf(AlertKind.Approval, AlertKind.Finished), plan.post.map { it.kind })
        assertEquals("q1", plan.post[0].requestId)
        assertTrue(plan(plan.log, item("b", extra = fresh), item("a", "running", approval)).post.isEmpty())
        // The next answer in the same thread is news again.
        assertEquals(listOf("b"), plan(plan.log, item("b", extra = done("2027-01-01T11:59:40Z", "2027-01-01T11:59:10Z"))).post.map { it.threadId })
    }

    @Test fun readResultsClearAndStayQuietWhenMarkedUnread() {
        val posted = plan(known, item("b", extra = fresh))
        val read = plan(posted.log, item("b", extra = done("2027-01-01T11:59:00Z", "2027-01-01T11:59:20Z")))
        assertTrue(read.current.isEmpty())
        assertTrue(plan(read.log, item("b", extra = done("2027-01-01T11:59:00Z", "2027-01-01T11:58:59Z"))).post.isEmpty())
    }

    @Test fun modesAgeAndAnOpenApp() {
        val items = arrayOf(item("b", extra = fresh), item("a", "running", approval), item("c", "failed", fresh))
        assertEquals(listOf("a", "c"), plan(known, *items, mode = AlertMode.Needed).post.map { it.threadId })
        assertTrue(plan(known, *items, mode = AlertMode.Off).post.isEmpty())
        assertTrue(plan(known, item("b", extra = done("2027-01-01T02:00:00Z", "2027-01-01T01:00:00Z"))).post.isEmpty())
        val open = plan(known, *items, quiet = true)
        assertTrue(open.post.isEmpty())
        assertTrue(plan(open.log, *items).post.isEmpty())
    }

    @Test fun stoppedRunsAndThreadsAtWorkAreNoNews() {
        assertNull(Alerts.of(item("a", "interrupted", fresh)))
        assertNull(Alerts.of(item("a", "running", fresh)))
        assertNull(Alerts.of(item("a")))
        // Nobody opened it yet: unknown to T3 Code's unread mark, but its first answer is news.
        assertEquals(AlertKind.Finished, Alerts.of(item("a", extra = done("2027-01-01T11:59:00Z", null)))?.kind)
    }

    @Test fun removedThreadsLeaveTheLog() {
        val log = plan(known, item("a", extra = fresh), item("b", extra = fresh)).log
        assertEquals(setOf("b"), plan(log, item("b", extra = fresh)).log.known.getValue("env").keys)
    }

    @Test fun unreadFollowsT3Code() {
        assertTrue(item("a", extra = fresh).isUnread)
        assertTrue(item("a", "failed", fresh).isUnread)
        assertFalse(item("a", "interrupted", fresh).isUnread)
        assertFalse(item("a", "running", fresh).isUnread)
        assertFalse(item("a", extra = done("2027-01-01T11:59:00Z", null)).isUnread)
        assertFalse(item("a", extra = done("2027-01-01T11:59:00Z", "2027-01-01T11:59:01Z")).isUnread)
        // A quiet scheduled check has nothing to read; the result before it may.
        val quiet = ""","latestRunQuiet":true,"lastResultAt":"2027-01-01T10:00:00Z","latestRunCompletedAt":"2027-01-01T11:59:00Z""""
        assertFalse(item("a", extra = """$quiet,"lastVisitedAt":"2027-01-01T10:30:00Z"""").isUnread)
        assertTrue(item("a", extra = """$quiet,"lastVisitedAt":"2027-01-01T09:30:00Z"""").isUnread)
    }

    @Test fun visits() {
        val unread = item("a", extra = fresh).row
        assertEquals(unread.updatedAt, Visits.due(unread, opening = false))
        val read = item("a", extra = done("2027-01-01T11:59:00Z", "2027-01-01T11:59:01Z")).row
        assertNull(Visits.due(read, opening = false))
        assertEquals(read.updatedAt, Visits.due(read, opening = true))
        assertEquals("true", Commands.visit("t", "x", opened = true)["opened"].toString())
        assertNull(Commands.visit("t", "x", opened = false)["opened"])
        assertEquals("thread.visit", Commands.visit("t", "x", opened = false).str("type"))
    }
}
