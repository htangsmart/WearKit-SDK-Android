package com.topstep.wearkit.sample.ui.imkit

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import com.topstep.imkit.chat.base.ChatManager
import com.topstep.imkit.max.client.MaxChat
import com.topstep.imkit.offlinestt.zipformer.ZipformerSpeechRecognizer
import com.topstep.imkit.telegram.client.TelegramChat
import com.topstep.imkit.telegram.client.TelegramConfig
import com.topstep.imkit.whatsapp.client.WhatsAppChat
import com.topstep.wearkit.apis.WKWearKit
import com.topstep.wearkit.apis.ability.special.ChainedSpeechRecognizer
import com.topstep.wearkit.apis.ability.special.SystemSpeechRecognizer
import com.topstep.wearkit.apis.ability.special.WKSpeechRecognizer
import com.topstep.wearkit.sample.BuildConfig
import com.topstep.wearkit.sample.data.UserManager
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.subjects.BehaviorSubject
import io.reactivex.rxjava3.subjects.CompletableSubject
import timber.log.Timber
import java.lang.ref.WeakReference

/**
 * Serializes close-then-build transitions on an application-owned subscription so that
 * disposing a caller (e.g. Activity rotation/finish) mid-close never leaves the old instance
 * closed without building its replacement.
 */
internal class RebuildCoordinator {

    private val lock = Any()
    private var activeRebuild: CompletableSubject? = null

    fun awaitIdle(): Completable {
        return Completable.defer {
            synchronized(lock) { activeRebuild }?.hide() ?: Completable.complete()
        }
    }

    @SuppressLint("CheckResult")
    fun run(
        closeOld: () -> Completable,
        buildNew: () -> Unit,
        buildScheduler: Scheduler? = null,
    ): Completable {
        return Completable.defer {
            val result = CompletableSubject.create()
            synchronized(lock) {
                if (activeRebuild != null) {
                    return@defer Completable.error(
                        IllegalStateException("ChatManager rebuild already in progress"),
                    )
                }
                activeRebuild = result
            }
            val closeCompletable = try {
                closeOld()
            } catch (t: Throwable) {
                Completable.error(t)
            }
            // Intentionally subscribed at process scope so Activity disposal cannot cancel the rebuild transaction.
            closeCompletable
                .onErrorComplete()
                .let { if (buildScheduler != null) it.observeOn(buildScheduler) else it }
                .andThen(Completable.fromAction { buildNew() })
                .subscribe(
                    {
                        synchronized(lock) {
                            if (activeRebuild === result) {
                                activeRebuild = null
                            }
                        }
                        result.onComplete()
                    },
                    { err ->
                        synchronized(lock) {
                            if (activeRebuild === result) {
                                activeRebuild = null
                            }
                        }
                        result.onError(err)
                    },
                )
            result.hide()
        }
    }
}

enum class TelegramRegistrationStatus {
    REGISTERED,
    PLACEHOLDER,
    INVALID_CREDENTIALS,
}

/**
 * Application-level owner of [ChatManager] in the `full` flavor.
 *
 * Production apps should build [ChatManager] once in [Application.onCreate] and never call
 * `close()` / `closeAsync()` when leaving UI pages or unbinding a watch. [rebuild] exists solely
 * so the sample demo screen can exercise Builder-level options without restarting the process.
 */
object SampleImKitManager {

    private const val TAG = "SampleImKitManager"

    private lateinit var application: Application
    private lateinit var wearKit: WKWearKit
    private lateinit var configStore: ImKitConfigStore

    // Reuse one ZipformerSpeechRecognizer across demo rebuilds to avoid reloading native models.
    private val zipformerRecognizer: ZipformerSpeechRecognizer by lazy {
        ZipformerSpeechRecognizer(application.applicationContext)
    }

    private val chatManagerSubject = BehaviorSubject.create<ChatManager>().toSerialized()
    private val lastAudioCaptureSubject = BehaviorSubject.create<AudioCaptureSummary>().toSerialized()
    private val rebuildCoordinator = RebuildCoordinator()

    private val sampleAudioProcessor = SampleAudioProcessor { summary ->
        lastAudioCaptureSubject.onNext(summary)
    }

    private val configLock = Any()

    @Volatile
    private var chatManager: ChatManager? = null

    @Volatile
    private var lastKnownUserId: String? = null

    @Volatile
    var currentConfig: ImKitConfig = ImKitConfig()
        private set

    @Volatile
    var telegramRegistrationStatus: TelegramRegistrationStatus = TelegramRegistrationStatus.PLACEHOLDER
        private set

    fun init(application: Application, wearKit: WKWearKit) {
        if (chatManager != null) return
        this.application = application
        this.wearKit = wearKit
        this.configStore = ImKitConfigStore(application)

        val config = configStore.load()
        synchronized(configLock) {
            currentConfig = config
        }
        val initialUserId = UserManager.flowAuthedUser.value?.id?.toString()
        lastKnownUserId = initialUserId
        val manager = buildChatManager(config, initialUserId, foregroundActivity = null)
        chatManager = manager
        chatManagerSubject.onNext(manager)
        installAudioProcessor(config.audioProcessorEnabled)
    }

    fun observeChatManager(): Observable<ChatManager> = chatManagerSubject.hide()

    fun observeLastAudioCapture(): Observable<AudioCaptureSummary> = lastAudioCaptureSubject.hide()

    fun updateLanguage(languageTag: String?) {
        val normalized = languageTag?.trim()?.takeIf { it.isNotEmpty() }
        val updated = synchronized(configLock) {
            currentConfig.copy(languageTag = normalized).also {
                currentConfig = it
                if (::configStore.isInitialized) {
                    configStore.save(it)
                }
            }
        }
        chatManager?.setLanguage(updated.languageTag)
    }

    fun applyAudioProcessor(enabled: Boolean) {
        synchronized(configLock) {
            val updated = currentConfig.copy(audioProcessorEnabled = enabled)
            currentConfig = updated
            if (::configStore.isInitialized) {
                configStore.save(updated)
            }
        }
        if (::wearKit.isInitialized) {
            installAudioProcessor(enabled)
        }
    }

    /**
     * Demo-only helper to apply [ChatManager.Builder]-level configuration changes at runtime.
     * Also demonstrates passing `.foregroundActivity(activity)` when constructing [ChatManager]
     * after an Activity has already resumed.
     */
    fun rebuild(newConfig: ImKitConfig, foregroundActivity: Activity?): Completable {
        if (!::application.isInitialized || !::wearKit.isInitialized) {
            return Completable.error(IllegalStateException("SampleImKitManager is not initialized"))
        }
        val normalizedHash = ImKitConfigValidator.normalizeTelegramApiHash(newConfig.telegramApiHash)
        val activityRef = WeakReference(foregroundActivity)
        return rebuildCoordinator.run(
            closeOld = {
                val old = chatManager
                if (old != null) {
                    lastKnownUserId = old.getUserId()
                }
                // Clear reference immediately so callers do not invoke methods on a closed instance.
                chatManager = null
                old?.closeAsync() ?: Completable.complete()
            },
            buildNew = {
                // Merge Builder-level fields onto the latest runtime config so concurrent
                // updateLanguage/applyAudioProcessor changes are not overwritten.
                val mergedConfig = synchronized(configLock) {
                    currentConfig.copy(
                        telegramApiId = newConfig.telegramApiId,
                        telegramApiHash = normalizedHash,
                        suppressOfficialNotifications = newConfig.suppressOfficialNotifications,
                        authorizationUiEnabled = newConfig.authorizationUiEnabled,
                        speechRecognizerMode = newConfig.speechRecognizerMode,
                    )
                }
                val liveActivity = activityRef.get()?.takeUnless { it.isFinishing || it.isDestroyed }
                val fresh = buildChatManager(mergedConfig, lastKnownUserId, liveActivity)
                val finalConfig = synchronized(configLock) {
                    mergedConfig.copy(
                        languageTag = currentConfig.languageTag,
                        audioProcessorEnabled = currentConfig.audioProcessorEnabled,
                    ).also {
                        currentConfig = it
                        configStore.save(it)
                    }
                }
                chatManager = fresh
                if (finalConfig.languageTag != mergedConfig.languageTag) {
                    fresh.setLanguage(finalConfig.languageTag)
                }
                chatManagerSubject.onNext(fresh)
                installAudioProcessor(finalConfig.audioProcessorEnabled)
            },
            buildScheduler = AndroidSchedulers.mainThread(),
        )
    }

    fun unbound(address: String?): Completable {
        if (address.isNullOrBlank()) return Completable.complete()
        return rebuildCoordinator.awaitIdle()
            .onErrorComplete()
            .andThen(Completable.defer { chatManager?.unbound(address) ?: Completable.complete() })
    }

    private fun buildChatManager(
        config: ImKitConfig,
        userId: String?,
        foregroundActivity: Activity?,
    ): ChatManager {
        // Direct FcSDK integration alternative: ChatManager.Builder(application, FcSDKChatWatchHold(fcSdk))
        val builder = ChatManager.Builder(application, wearKit)
            .speechRecognizer(createRecognizer(config.speechRecognizerMode))
            .userId(userId)
            .language(config.languageTag)
            .suppressOfficialNotifications(config.suppressOfficialNotifications)
            .authorizationUi(config.authorizationUiEnabled)
            .register(WhatsAppChat())
            .register(MaxChat())

        if (foregroundActivity != null) {
            builder.foregroundActivity(foregroundActivity)
        }

        val normalizedHash = ImKitConfigValidator.normalizeTelegramApiHash(config.telegramApiHash)
        if (ImKitConfigValidator.isValidTelegramConfig(config.telegramApiId, normalizedHash)) {
            builder.register(
                TelegramChat(
                    TelegramConfig(
                        apiId = config.telegramApiId,
                        apiHash = normalizedHash,
                        applicationVersion = BuildConfig.VERSION_NAME,
                    ),
                ),
            )
            telegramRegistrationStatus = TelegramRegistrationStatus.REGISTERED
        } else if (config.telegramApiId == ImKitConfig.DEFAULT_TELEGRAM_API_ID && normalizedHash.isEmpty()) {
            telegramRegistrationStatus = TelegramRegistrationStatus.PLACEHOLDER
            Timber.tag(TAG).i(
                "Telegram not registered: placeholder credentials. Fill in your own apiId/apiHash and real app package name to test Telegram.",
            )
        } else {
            telegramRegistrationStatus = TelegramRegistrationStatus.INVALID_CREDENTIALS
            Timber.tag(TAG).w(
                "Telegram not registered: invalid credentials (apiId must be a positive integer and apiHash must be a 32-char hex string).",
            )
        }

        return builder.build()
    }

    private fun createRecognizer(mode: SpeechRecognizerMode): WKSpeechRecognizer {
        return when (mode) {
            SpeechRecognizerMode.ZIPFORMER -> zipformerRecognizer
            SpeechRecognizerMode.SYSTEM -> SystemSpeechRecognizer(application.applicationContext)
            SpeechRecognizerMode.CHAINED_ZIPFORMER_SYSTEM -> {
                // If offlinestt-whisper is also enabled in build.gradle.kts, you can chain:
                // ChainedSpeechRecognizer(listOf(zipformerRecognizer, WhisperSpeechRecognizer(appContext)), eachTimeoutMs = 8_000)
                ChainedSpeechRecognizer(
                    recognizers = listOf(
                        zipformerRecognizer,
                        SystemSpeechRecognizer(application.applicationContext),
                    ),
                    eachTimeoutMs = 8_000,
                )
            }
            SpeechRecognizerMode.CUSTOM_DEMO -> CustomDemoSpeechRecognizer()
        }
    }

    private fun installAudioProcessor(enabled: Boolean) {
        wearKit.chatAppAbility.setAudioProcessor(if (enabled) sampleAudioProcessor else null)
    }
}
