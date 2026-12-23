package com.topstep.wearkit.sample.ui.imkit

import android.content.Context

enum class SpeechRecognizerMode {
    ZIPFORMER,
    SYSTEM,
    CHAINED_ZIPFORMER_SYSTEM,
    CUSTOM_DEMO,
}

/**
 * Sample-only configuration for demonstrating all [com.topstep.imkit.chat.base.ChatManager.Builder]
 * options.
 *
 * Telegram credentials default to placeholder values (0 / ""). To test Telegram end-to-end,
 * replace them with your own Telegram apiId & apiHash and configure your real applicationId.
 */
data class ImKitConfig(
    val telegramApiId: Int = DEFAULT_TELEGRAM_API_ID,
    val telegramApiHash: String = DEFAULT_TELEGRAM_API_HASH,
    val suppressOfficialNotifications: Boolean = false,
    val authorizationUiEnabled: Boolean = true,
    val speechRecognizerMode: SpeechRecognizerMode = SpeechRecognizerMode.ZIPFORMER,
    val audioProcessorEnabled: Boolean = false,
    val languageTag: String? = null,
) {
    companion object {
        // Placeholder defaults; real Telegram testing requires your own apiId, apiHash, and package name.
        const val DEFAULT_TELEGRAM_API_ID = 0
        const val DEFAULT_TELEGRAM_API_HASH = ""
    }
}

sealed class TelegramInputResult {
    data class Valid(val apiId: Int, val apiHash: String) : TelegramInputResult()
    object InvalidApiId : TelegramInputResult()
    object InvalidApiHash : TelegramInputResult()
}

object ImKitConfigValidator {

    fun normalizeTelegramApiHash(raw: String?): String = raw?.trim().orEmpty()

    fun isValidTelegramConfig(apiId: Int, apiHash: String?): Boolean {
        if (apiId <= 0) return false
        val normalized = normalizeTelegramApiHash(apiHash)
        if (normalized.length != 32) return false
        return normalized.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }

    /**
     * Parses raw Telegram credential inputs from the demo form.
     * Both blank -> placeholder/unregistered (`Valid(0, "")`).
     * Either non-blank -> requires both a positive integer `apiId` and a 32-char hex `apiHash`.
     */
    fun parseTelegramInput(rawApiId: String?, rawApiHash: String?): TelegramInputResult {
        val trimmedId = rawApiId?.trim().orEmpty()
        val normalizedHash = normalizeTelegramApiHash(rawApiHash)
        if (trimmedId.isEmpty() && normalizedHash.isEmpty()) {
            return TelegramInputResult.Valid(
                apiId = ImKitConfig.DEFAULT_TELEGRAM_API_ID,
                apiHash = ImKitConfig.DEFAULT_TELEGRAM_API_HASH,
            )
        }
        val apiId = trimmedId.toIntOrNull()
        if (apiId == null || apiId <= 0) {
            return TelegramInputResult.InvalidApiId
        }
        if (!isValidTelegramConfig(apiId, normalizedHash)) {
            return TelegramInputResult.InvalidApiHash
        }
        return TelegramInputResult.Valid(apiId = apiId, apiHash = normalizedHash)
    }
}

class ImKitConfigStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): ImKitConfig {
        val modeName = prefs.getString(KEY_STT_MODE, SpeechRecognizerMode.ZIPFORMER.name)
        val mode = runCatching {
            SpeechRecognizerMode.valueOf(modeName ?: SpeechRecognizerMode.ZIPFORMER.name)
        }.getOrDefault(SpeechRecognizerMode.ZIPFORMER)

        return ImKitConfig(
            telegramApiId = prefs.getInt(KEY_TELEGRAM_API_ID, ImKitConfig.DEFAULT_TELEGRAM_API_ID),
            telegramApiHash = prefs.getString(KEY_TELEGRAM_API_HASH, ImKitConfig.DEFAULT_TELEGRAM_API_HASH)
                ?: ImKitConfig.DEFAULT_TELEGRAM_API_HASH,
            suppressOfficialNotifications = prefs.getBoolean(KEY_SUPPRESS_NOTIFICATIONS, false),
            authorizationUiEnabled = prefs.getBoolean(KEY_AUTHORIZATION_UI, true),
            speechRecognizerMode = mode,
            audioProcessorEnabled = prefs.getBoolean(KEY_AUDIO_PROCESSOR, false),
            languageTag = prefs.getString(KEY_LANGUAGE_TAG, null)?.takeIf { it.isNotBlank() },
        )
    }

    fun save(config: ImKitConfig) {
        prefs.edit()
            .putInt(KEY_TELEGRAM_API_ID, config.telegramApiId)
            .putString(KEY_TELEGRAM_API_HASH, ImKitConfigValidator.normalizeTelegramApiHash(config.telegramApiHash))
            .putBoolean(KEY_SUPPRESS_NOTIFICATIONS, config.suppressOfficialNotifications)
            .putBoolean(KEY_AUTHORIZATION_UI, config.authorizationUiEnabled)
            .putString(KEY_STT_MODE, config.speechRecognizerMode.name)
            .putBoolean(KEY_AUDIO_PROCESSOR, config.audioProcessorEnabled)
            .apply {
                val lang = config.languageTag?.trim()?.takeIf { it.isNotEmpty() }
                if (lang == null) {
                    remove(KEY_LANGUAGE_TAG)
                } else {
                    putString(KEY_LANGUAGE_TAG, lang)
                }
            }
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "imkit_sample_config"
        private const val KEY_TELEGRAM_API_ID = "telegram_api_id"
        private const val KEY_TELEGRAM_API_HASH = "telegram_api_hash"
        private const val KEY_SUPPRESS_NOTIFICATIONS = "suppress_notifications"
        private const val KEY_AUTHORIZATION_UI = "authorization_ui"
        private const val KEY_STT_MODE = "stt_mode"
        private const val KEY_AUDIO_PROCESSOR = "audio_processor"
        private const val KEY_LANGUAGE_TAG = "language_tag"
    }
}
