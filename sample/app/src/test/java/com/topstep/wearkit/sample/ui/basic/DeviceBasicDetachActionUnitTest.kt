package com.topstep.wearkit.sample.ui.basic

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.subjects.CompletableSubject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class DeviceBasicDetachActionUnitTest {

    @Test
    fun runDetachAction_completesChainEvenWhenCallerDisposesEarly() {
        val inFlight = AtomicBoolean(false)
        val unboundSubject = CompletableSubject.create()
        var clearCalled = false

        val uiSubscription = DeviceBasicActivity.runDetachAction(inFlight) {
            unboundSubject
                .onErrorComplete()
                .andThen(Completable.fromAction { clearCalled = true })
        }.test()

        // Reject overlapping invocations while in-flight.
        DeviceBasicActivity.runDetachAction(inFlight) { Completable.complete() }
            .test()
            .assertError(IllegalStateException::class.java)

        // Simulate Activity onDestroy() disposing UI subscription before unbound completes.
        uiSubscription.dispose()
        assertTrue(inFlight.get())

        unboundSubject.onComplete()

        assertTrue(clearCalled)
        assertFalse(inFlight.get())
    }

    @Test
    fun runDetachAction_continuesAfterUnboundError_andReleasesLockOnFailure() {
        val inFlight = AtomicBoolean(false)
        val steps = mutableListOf<String>()

        DeviceBasicActivity.runDetachAction(inFlight) {
            Completable.error(IllegalStateException("imkit unbound error"))
                .onErrorComplete()
                .andThen(Completable.fromAction { steps.add("clear") })
        }.test().assertComplete().assertNoErrors()

        assertEquals(listOf("clear"), steps)
        assertFalse(inFlight.get())

        // Downstream failure still clears in-flight lock so later retries work.
        DeviceBasicActivity.runDetachAction(inFlight) {
            Completable.error(RuntimeException("clear failed"))
        }.test().assertError(RuntimeException::class.java)
        assertFalse(inFlight.get())

        DeviceBasicActivity.runDetachAction(inFlight) {
            Completable.fromAction { steps.add("retry") }
        }.test().assertComplete().assertNoErrors()
        assertEquals(listOf("clear", "retry"), steps)
    }
}
