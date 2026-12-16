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
        fun readScreen(controller: String?) = control.begin(controller) { newController ->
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
        control.disconnected()
        assertNull(control.working.value)
        assertEquals(Access.Granted(read), readScreen("b"))
        control.finish()
    }

    @Test
    fun closingACliSessionOnlyReleasesItsOwnControl() = runTest {
        val control = PhoneControl(backgroundScope) { testScheduler.currentTime }
        control.begin("cli") { read }
        control.finish()
        control.endSession("other")
        assertEquals(Access.Busy, control.begin("next") { read })
        control.endSession("cli")
        assertEquals(Access.Granted(read), control.begin("next") { read })
        control.finish()
    }

    @Test
    fun revokingAccessBlocksNewSessionsUntilPendingCommandsFinish() = runTest {
        val control = PhoneControl(backgroundScope) { testScheduler.currentTime }
        assertEquals(Access.Granted(read), control.begin("old") { read })
        control.disconnected()
        assertNull(control.working.value)
        assertEquals(Access.Busy, control.begin("new") { read })
        control.finish()
        assertEquals(Access.Granted(read), control.begin("new") { read })
        control.finish()
    }

    @Test
    fun notificationFollowsTheLatestCommandAndExpiresFromItsCompletion() = runTest {
        val control = PhoneControl(backgroundScope) { testScheduler.currentTime }
        assertNull(control.working.value)
        control.begin("a") { read }
        control.finish()
        advanceTimeBy(20_000)
        val next = read.copy(atMillis = testScheduler.currentTime)
        control.begin("a") { next }
        advanceTimeBy(WORKING_MS)
        assertEquals(PhoneControl.Working("a", next), control.working.value)
        control.finish()
        assertEquals(testScheduler.currentTime + WORKING_MS, control.working.value?.expiresAt)
        advanceTimeBy(WORKING_MS)
        runCurrent()
        assertNull(control.working.value)
    }

    @Test
    fun resumeDoesNotRestoreThePreviousNotification() = runTest {
        val control = PhoneControl(backgroundScope) { testScheduler.currentTime }
        control.begin("a") { read }
        control.finish()
        control.setPaused(true)
        assertNull(control.working.value)
        control.setPaused(false)
        assertNull(control.working.value)
        assertEquals(Access.Granted(read), control.begin("b") { read })
        control.finish()
    }
}
