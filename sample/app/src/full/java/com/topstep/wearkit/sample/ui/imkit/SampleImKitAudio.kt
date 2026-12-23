package com.topstep.wearkit.sample.ui.imkit

import com.topstep.wearkit.apis.ability.special.WKAudioProcessor
import com.topstep.wearkit.apis.ability.special.WKAudioPurpose
import com.topstep.wearkit.apis.ability.special.WKSpeechRecognizer
import io.reactivex.rxjava3.core.Single
import timber.log.Timber
import java.util.Locale
import kotlin.math.abs

data class AudioCaptureSummary(
    val purpose: WKAudioPurpose,
    val sampleCount: Int,
    val peakAbs: Int,
    val timestampMs: Long,
)

/**
 * Sample [WKAudioProcessor] demonstrating how to inspect/process watch 16 kHz mono 16-bit PCM
 * without mutating the input array and while preserving exact `pcm.size`.
 */
class SampleAudioProcessor(
    private val onProcessed: (AudioCaptureSummary) -> Unit = {},
) : WKAudioProcessor {

    override fun process(pcm: ShortArray, purpose: WKAudioPurpose): Single<ShortArray> {
        return Single.fromCallable {
            var peak = 0
            val output = ShortArray(pcm.size) { index ->
                val sample = pcm[index]
                val magnitude = abs(sample.toInt())
                if (magnitude > peak) {
                    peak = magnitude
                }
                sample
            }
            val summary = AudioCaptureSummary(
                purpose = purpose,
                sampleCount = pcm.size,
                peakAbs = peak,
                timestampMs = System.currentTimeMillis(),
            )
            Timber.tag(TAG).i(
                "audio processed: purpose=%s samples=%d peak=%d",
                summary.purpose,
                summary.sampleCount,
                summary.peakAbs,
            )
            onProcessed(summary)
            output
        }
    }

    companion object {
        private const val TAG = "SampleAudioProcessor"
    }
}

/**
 * Minimal custom [WKSpeechRecognizer] example showing how a host app can plug in
 * a proprietary or cloud ASR engine.
 */
class CustomDemoSpeechRecognizer : WKSpeechRecognizer {

    override fun recognize(pcm: ShortArray, languageTag: String): Single<String> {
        return Single.fromCallable {
            if (pcm.isEmpty()) {
                ""
            } else {
                val seconds = pcm.size / 16_000.0
                val result = String.format(Locale.US, "Custom STT (%s, %.1fs)", languageTag, seconds)
                Timber.tag(TAG).i("custom stt: samples=%d lang=%s result=%s", pcm.size, languageTag, result)
                result
            }
        }
    }

    companion object {
        private const val TAG = "CustomDemoStt"
    }
}
