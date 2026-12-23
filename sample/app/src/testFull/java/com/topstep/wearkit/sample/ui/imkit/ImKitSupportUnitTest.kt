package com.topstep.wearkit.sample.ui.imkit

import com.topstep.wearkit.apis.ability.special.WKAudioPurpose
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ImKitSupportUnitTest {

    @Test
    fun telegramConfigValidator_acceptsOnlyPositiveIdAnd32HexHash() {
        val validHex = "0123456789abcdefABCDEF0123456789"
        assertTrue(ImKitConfigValidator.isValidTelegramConfig(12345, validHex))
        assertTrue(ImKitConfigValidator.isValidTelegramConfig(1, "  $validHex  "))
        assertEquals(validHex, ImKitConfigValidator.normalizeTelegramApiHash("  $validHex  "))

        assertFalse(ImKitConfigValidator.isValidTelegramConfig(0, validHex))
        assertFalse(ImKitConfigValidator.isValidTelegramConfig(-1, validHex))
        assertFalse(ImKitConfigValidator.isValidTelegramConfig(12345, ""))
        assertFalse(ImKitConfigValidator.isValidTelegramConfig(12345, validHex.dropLast(1)))
        assertFalse(ImKitConfigValidator.isValidTelegramConfig(12345, validHex + "0"))
        assertFalse(ImKitConfigValidator.isValidTelegramConfig(12345, "g".repeat(32)))
    }

    @Test
    fun telegramInputParser_allowsBothBlank_andRejectsPartialOrMalformedCredentials() {
        val validHex = "0123456789abcdefABCDEF0123456789"

        assertEquals(
            TelegramInputResult.Valid(0, ""),
            ImKitConfigValidator.parseTelegramInput("", ""),
        )
        assertEquals(
            TelegramInputResult.Valid(0, ""),
            ImKitConfigValidator.parseTelegramInput("   ", "   "),
        )
        assertEquals(
            TelegramInputResult.Valid(12345, validHex),
            ImKitConfigValidator.parseTelegramInput(" 12345 ", "  $validHex  "),
        )

        assertEquals(TelegramInputResult.InvalidApiId, ImKitConfigValidator.parseTelegramInput("0", ""))
        assertEquals(TelegramInputResult.InvalidApiId, ImKitConfigValidator.parseTelegramInput("-1", validHex))
        assertEquals(TelegramInputResult.InvalidApiId, ImKitConfigValidator.parseTelegramInput("abc", validHex))
        assertEquals(TelegramInputResult.InvalidApiId, ImKitConfigValidator.parseTelegramInput("", validHex))

        assertEquals(TelegramInputResult.InvalidApiHash, ImKitConfigValidator.parseTelegramInput("12345", ""))
        assertEquals(
            TelegramInputResult.InvalidApiHash,
            ImKitConfigValidator.parseTelegramInput("12345", validHex.dropLast(1)),
        )
        assertEquals(
            TelegramInputResult.InvalidApiHash,
            ImKitConfigValidator.parseTelegramInput("12345", "g".repeat(32)),
        )
    }

    @Test
    fun sampleAudioProcessor_preservesExactLength_doesNotMutateInput_andReportsSummary() {
        val summaries = mutableListOf<AudioCaptureSummary>()
        val processor = SampleAudioProcessor { summaries.add(it) }
        val input = shortArrayOf(0, 1200, -3400, Short.MIN_VALUE)
        val snapshot = input.copyOf()

        val output = processor.process(input, WKAudioPurpose.SPEECH_TO_TEXT).blockingGet()

        assertArrayEquals(snapshot, input)
        assertArrayEquals(snapshot, output)
        assertNotSame(input, output)
        assertEquals(1, summaries.size)
        assertEquals(WKAudioPurpose.SPEECH_TO_TEXT, summaries[0].purpose)
        assertEquals(4, summaries[0].sampleCount)
        assertEquals(32768, summaries[0].peakAbs)
    }

    @Test
    fun sampleAudioProcessor_handlesEmptyPcm() {
        val summaries = mutableListOf<AudioCaptureSummary>()
        val processor = SampleAudioProcessor { summaries.add(it) }

        val output = processor.process(ShortArray(0), WKAudioPurpose.VOICE_MESSAGE).blockingGet()

        assertEquals(0, output.size)
        assertEquals(1, summaries.size)
        assertEquals(0, summaries[0].sampleCount)
        assertEquals(0, summaries[0].peakAbs)
    }

    @Test
    fun customDemoSpeechRecognizer_returnsTextForNonEmptyPcm_andBlankForEmptyPcm() {
        val recognizer = CustomDemoSpeechRecognizer()

        val emptyResult = recognizer.recognize(ShortArray(0), "zh-CN").blockingGet()
        assertEquals("", emptyResult)

        val text = recognizer.recognize(ShortArray(16_000), "zh-Hant-TW").blockingGet()
        assertTrue(text.contains("zh-Hant-TW"))
        assertTrue(text.contains("1.0"))
    }

    @Test
    fun sampleImKitManager_unboundCompletesImmediatelyForNullOrBlankAddress() {
        SampleImKitManager.unbound(null).test().assertComplete().assertNoErrors()
        SampleImKitManager.unbound("   ").test().assertComplete().assertNoErrors()
    }

    @Test
    fun rebuildTransaction_completesBuildEvenWhenCallerDisposesMidClose() {
        val gate = RebuildCoordinator()
        val closeSubject = io.reactivex.rxjava3.subjects.CompletableSubject.create()
        var buildCount = 0
        var builtValue: String? = null

        // Creating without subscribing must not lock out future rebuilds.
        gate.run(
            closeOld = { closeSubject },
            buildNew = {
                buildCount++
                builtValue = "should-not-run"
            },
        )
        assertEquals(0, buildCount)

        val caller = gate.run(
            closeOld = { closeSubject },
            buildNew = {
                buildCount++
                builtValue = "fresh-manager"
            },
        ).test()

        // Overlapping rebuild while first is in-flight is rejected.
        gate.run(
            closeOld = { io.reactivex.rxjava3.core.Completable.complete() },
            buildNew = { buildCount++ },
        ).test().assertError(IllegalStateException::class.java)

        // Simulate Activity onDestroy disposing caller before closeAsync finishes.
        caller.dispose()
        closeSubject.onComplete()

        assertEquals(1, buildCount)
        assertEquals("fresh-manager", builtValue)

        // Lock must be released after completion so a later rebuild succeeds.
        gate.run(
            closeOld = { io.reactivex.rxjava3.core.Completable.complete() },
            buildNew = { buildCount++ },
        ).test().assertComplete().assertNoErrors()
        assertEquals(2, buildCount)
    }

    @Test
    fun rebuildCoordinator_awaitIdleWaitsForInFlightRebuild_andReleasesOnFailure() {
        val gate = RebuildCoordinator()
        val closeSubject = io.reactivex.rxjava3.subjects.CompletableSubject.create()

        // Idle initially.
        gate.awaitIdle().test().assertComplete().assertNoErrors()

        val events = mutableListOf<String>()
        val rebuildObserver = gate.run(
            closeOld = { closeSubject },
            buildNew = { events.add("built") },
        ).test()

        val idleObserver = gate.awaitIdle()
            .andThen(io.reactivex.rxjava3.core.Completable.fromAction { events.add("after-idle") })
            .test()
        idleObserver.assertNotComplete()

        closeSubject.onComplete()
        rebuildObserver.assertComplete().assertNoErrors()
        idleObserver.assertComplete().assertNoErrors()
        assertEquals(listOf("built", "after-idle"), events)

        // If buildNew throws, lock is released and a subsequent rebuild succeeds.
        val failClose = io.reactivex.rxjava3.subjects.CompletableSubject.create()
        val failingRebuild = gate.run(
            closeOld = { failClose },
            buildNew = { throw IllegalStateException("boom") },
        ).test()
        val idleOnFailure = gate.awaitIdle().onErrorComplete().test()
        failClose.onComplete()
        failingRebuild.assertError(IllegalStateException::class.java)
        idleOnFailure.assertComplete()

        var retried = false
        gate.run(
            closeOld = { io.reactivex.rxjava3.core.Completable.complete() },
            buildNew = { retried = true },
        ).test().assertComplete().assertNoErrors()
        assertTrue(retried)
    }

    @Test
    fun rebuildCoordinator_runsBuildNewOnProvidedScheduler() {
        val gate = RebuildCoordinator()
        val closeSubject = io.reactivex.rxjava3.subjects.CompletableSubject.create()
        val testScheduler = io.reactivex.rxjava3.schedulers.TestScheduler()
        var built = false

        val observer = gate.run(
            closeOld = { closeSubject },
            buildNew = { built = true },
            buildScheduler = testScheduler,
        ).test()

        closeSubject.onComplete()
        // Not built yet until target scheduler executes.
        assertFalse(built)
        observer.assertNotComplete()

        testScheduler.triggerActions()
        assertTrue(built)
        observer.assertComplete().assertNoErrors()
    }

    @Test
    fun customAuthVisibility_separatesPasswordAndWatchLogoutRows() {
        val builtInUi = CustomAuthVisibility.compute(
            authorizationUiEnabled = true,
            phase = com.topstep.imkit.chat.base.ChatPhase.PASSWORD_REQUIRED,
            watchLogoutConfirmationRequired = true,
        )
        assertFalse(builtInUi.showContainer)
        assertFalse(builtInUi.showPasswordRow)
        assertFalse(builtInUi.showWatchLogoutRow)

        val logoutOnly = CustomAuthVisibility.compute(
            authorizationUiEnabled = false,
            phase = com.topstep.imkit.chat.base.ChatPhase.CONNECTED,
            watchLogoutConfirmationRequired = true,
        )
        assertTrue(logoutOnly.showContainer)
        assertFalse(logoutOnly.showPasswordRow)
        assertTrue(logoutOnly.showWatchLogoutRow)

        val passwordOnly = CustomAuthVisibility.compute(
            authorizationUiEnabled = false,
            phase = com.topstep.imkit.chat.base.ChatPhase.PASSWORD_REQUIRED,
            watchLogoutConfirmationRequired = false,
        )
        assertTrue(passwordOnly.showContainer)
        assertTrue(passwordOnly.showPasswordRow)
        assertFalse(passwordOnly.showWatchLogoutRow)
    }
}
