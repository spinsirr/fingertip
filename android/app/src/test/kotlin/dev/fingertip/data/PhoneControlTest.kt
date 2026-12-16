package dev.fingertip.data

import dev.fingertip.data.ActivityRepository.Companion.WORKING_MS
import dev.fingertip.data.PhoneControl.Access
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneControlTest {
    private val read = Action(atMillis = 0, kind = ActionKind.ReadScreen, description = "Read the screen", agent = "codex")

    @Test
    fun onlyOneSessionCanReadUntilThirtySecondsAfterItsLastCommandFinishes() = runTest {
        val control = PhoneControl(backgroundScope) { testScheduler.currentTime }
        val fresh = mutableListOf<Boolean>()
        fun readScreen(controller: String?) = control.begin("mac", controller) { newController ->
            fresh.add(newController)
            read
        }

        assertEquals(Access.Invalid, readScreen(null))
        assertEquals(Access.Invalid, readScreen(" "))
        assertEquals(Access.Granted(read), readScreen("a"))
        assertEquals(Access.Granted(read), readScreen("a"))
        control.finish()
        advanceTimeBy(WORKING_MS + 1)
        assertEquals(Access.Busy, readScreen("b"))
        control.finish()
        advanceTimeBy(WORKING_MS - 1)
        assertEquals(Access.Busy, readScreen("b"))
        assertEquals(read, control.working.value?.action)
        advanceTimeBy(1)
        runCurrent()
        assertNull(control.working.value)
        assertEquals(Access.Granted(read), readScreen("b"))
        assertEquals(listOf(true, false, true), fresh)

        control.setPaused(true)
        assertNull(control.working.value)
        assertEquals(Access.Paused, readScreen("a"))
        control.setPaused(false)
        assertEquals(Access.Busy, readScreen("a"))
        control.finish()
        assertNull(control.working.value)
        assertEquals(Access.Granted(read), readScreen("a"))
        control.finish()
        control.disconnected("mac")
        assertNull(control.working.value)
        assertEquals(Access.Granted(read), readScreen("b"))
        control.finish()
    }

    @Test
    fun twoMacsCannotShareAControllerOrReleaseEachOther() = runTest {
        val control = PhoneControl(backgroundScope) { testScheduler.currentTime }
        fun readFrom(mac: String) = control.begin(mac, "same-id") { read }
        assertEquals(Access.Granted(read), readFrom("one"))
        control.disconnected("two")
        assertEquals("one", control.working.value?.url)
        assertEquals(Access.Busy, readFrom("two"))
        control.disconnected("one")
        assertEquals(Access.Busy, readFrom("two"))
        control.finish()
        assertEquals(Access.Granted(read), readFrom("two"))
        control.finish()
        control.disconnected("one")
        assertEquals(Access.Busy, readFrom("one"))
        advanceTimeBy(WORKING_MS)
        assertEquals(Access.Granted(read), readFrom("one"))
        control.finish()
        control.setPaused(true)
        assertEquals(Access.Paused, readFrom("one"))
        assertEquals(Access.Paused, readFrom("two"))
    }

    @Test
    fun notificationFollowsTheLatestCommandAndExpiresFromItsCompletion() = runTest {
        val control = PhoneControl(backgroundScope) { testScheduler.currentTime }
        assertNull(control.working.value)
        control.begin("mac", "a") { read }
        control.finish()
        advanceTimeBy(20_000)
        val next = read.copy(atMillis = testScheduler.currentTime)
        control.begin("mac", "a") { next }
        advanceTimeBy(WORKING_MS)
        assertEquals(PhoneControl.Working("mac", "a", next), control.working.value)
        control.finish()
        assertEquals(testScheduler.currentTime + WORKING_MS, control.working.value?.expiresAt)
        advanceTimeBy(WORKING_MS)
        runCurrent()
        assertNull(control.working.value)
    }

    @Test
    fun resumeDoesNotRestoreThePreviousNotification() = runTest {
        val control = PhoneControl(backgroundScope) { testScheduler.currentTime }
        control.begin("mac", "a") { read }
        control.finish()
        control.setPaused(true)
        assertNull(control.working.value)
        control.setPaused(false)
        assertNull(control.working.value)
        assertEquals(Access.Granted(read), control.begin("mac", "b") { read })
        control.finish()
    }
}
