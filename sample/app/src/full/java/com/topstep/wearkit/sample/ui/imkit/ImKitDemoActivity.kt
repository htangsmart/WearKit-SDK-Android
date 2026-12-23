package com.topstep.wearkit.sample.ui.imkit

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import com.github.kilnn.tool.widget.ktx.clickTrigger
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.topstep.imkit.chat.base.ChatError
import com.topstep.imkit.chat.base.ChatManager
import com.topstep.imkit.chat.base.ChatPhase
import com.topstep.imkit.chat.base.ChatState
import com.topstep.wearkit.apis.model.core.WKConnectorState
import com.topstep.wearkit.apis.model.special.chatapp.WKChatApp
import com.topstep.wearkit.apis.util.WKChatAppNotificationGate
import com.topstep.wearkit.sample.MyApplication
import com.topstep.wearkit.sample.R
import com.topstep.wearkit.sample.data.PreferencesStorage
import com.topstep.wearkit.sample.data.UserManager
import com.topstep.wearkit.sample.databinding.ActivityImkitDemoBinding
import com.topstep.wearkit.sample.ui.base.BaseActivity
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.disposables.CompositeDisposable
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class CustomAuthVisibility(
    val showPasswordRow: Boolean,
    val showWatchLogoutRow: Boolean,
) {
    val showContainer: Boolean
        get() = showPasswordRow || showWatchLogoutRow

    companion object {
        fun compute(
            authorizationUiEnabled: Boolean,
            phase: ChatPhase,
            watchLogoutConfirmationRequired: Boolean,
        ): CustomAuthVisibility {
            if (authorizationUiEnabled) {
                return CustomAuthVisibility(showPasswordRow = false, showWatchLogoutRow = false)
            }
            return CustomAuthVisibility(
                showPasswordRow = phase == ChatPhase.PASSWORD_REQUIRED,
                showWatchLogoutRow = watchLogoutConfirmationRequired,
            )
        }
    }
}

class ImKitDemoActivity : BaseActivity() {

    private val wearKit = MyApplication.wearKit
    private lateinit var viewBind: ActivityImkitDemoBinding

    private val uiDisposables = CompositeDisposable()
    private var managerDisposables = CompositeDisposable()
    private val eventLogLines = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private var activeManager: ChatManager? = null
    private var latestStates: Map<WKChatApp, ChatState> = emptyMap()
    private var bindingBuilderControls = false

    private val requestPostNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            toast(if (granted) R.string.imkit_notifications_granted else R.string.imkit_notifications_denied)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewBind = ActivityImkitDemoBinding.inflate(layoutInflater)
        setContentView(viewBind.root)
        supportActionBar?.setTitle(R.string.imkit_title)

        bindBuilderControlsFromConfig(SampleImKitManager.currentConfig)
        setupClickListeners()
        observeSharedStreams()
    }

    override fun onDestroy() {
        // Only dispose UI subscriptions; NEVER call ChatManager.close() on page exit.
        managerDisposables.dispose()
        uiDisposables.dispose()
        super.onDestroy()
    }

    private fun setupClickListeners() {
        // Overview & permissions
        viewBind.btnNotificationPermission.clickTrigger {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPostNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                toast(R.string.imkit_notifications_not_required)
            }
        }

        // Per-platform actions
        setupPlatformButtons(
            app = WKChatApp.WHATSAPP,
            pauseBtn = viewBind.btnWhatsappPause,
            logoutBtn = viewBind.btnWhatsappLogout,
            getStateBtn = viewBind.btnWhatsappGetState,
        )
        setupPlatformButtons(
            app = WKChatApp.TELEGRAM,
            pauseBtn = viewBind.btnTelegramPause,
            logoutBtn = viewBind.btnTelegramLogout,
            getStateBtn = viewBind.btnTelegramGetState,
        )
        setupPlatformButtons(
            app = WKChatApp.MAX,
            pauseBtn = viewBind.btnMaxPause,
            logoutBtn = viewBind.btnMaxLogout,
            getStateBtn = viewBind.btnMaxGetState,
        )

        // Custom authorization UI actions (active when authorizationUi = false)
        setupCustomAuthButtons(
            app = WKChatApp.TELEGRAM,
            passwordBtn = viewBind.btnTelegramPassword,
            cancelBtn = viewBind.btnTelegramCancelLogin,
            confirmLogoutBtn = viewBind.btnTelegramConfirmLogout,
            rejectLogoutBtn = viewBind.btnTelegramRejectLogout,
        )
        setupCustomAuthButtons(
            app = WKChatApp.MAX,
            passwordBtn = viewBind.btnMaxPassword,
            cancelBtn = viewBind.btnMaxCancelLogin,
            confirmLogoutBtn = viewBind.btnMaxConfirmLogout,
            rejectLogoutBtn = viewBind.btnMaxRejectLogout,
        )

        viewBind.btnClearLog.clickTrigger {
            eventLogLines.clear()
            viewBind.tvEventLog.setText(R.string.imkit_event_log_empty)
        }

        // Global controls
        viewBind.btnPauseAll.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            val nextPaused = !manager.isPaused()
            manager.setPaused(nextPaused)
            refreshGlobalAndPlatformButtons()
            toast(if (nextPaused) R.string.imkit_pause_all else R.string.imkit_resume_all)
        }

        viewBind.btnLogoutAll.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            runCompletable(manager.logout(), "logout()")
        }

        viewBind.btnUnbindCurrent.clickTrigger {
            val address = currentDeviceAddress()
            if (address.isNullOrBlank()) {
                toast(R.string.imkit_unbind_no_address)
                return@clickTrigger
            }
            runCompletable(SampleImKitManager.unbound(address), "unbound($address)")
        }

        viewBind.btnSyncUserManager.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            val userId = UserManager.flowAuthedUser.value?.id?.toString()
            manager.setUserId(userId)
            renderUserAndLanguage()
            toast("setUserId($userId)")
        }

        viewBind.btnSwitchMockUser.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            UserManager.mockSwitchUser()
            val userId = UserManager.flowAuthedUser.value?.id?.toString()
            manager.setUserId(userId)
            renderUserAndLanguage()
            toast("setUserId($userId)")
        }

        viewBind.btnClearUserId.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            manager.setUserId(null)
            renderUserAndLanguage()
            toast("setUserId(null)")
        }

        viewBind.btnLogoutClearUser.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            val flow = manager.logout()
                .observeOn(AndroidSchedulers.mainThread())
                .andThen(Completable.fromAction {
                    manager.setUserId(null)
                    renderUserAndLanguage()
                })
            runCompletable(flow, "logout() + setUserId(null)")
        }

        viewBind.btnSelectLanguage.clickTrigger {
            showLanguageDialog()
        }

        // Runtime WKAudioProcessor toggle
        viewBind.switchAudioProcessor.setOnCheckedChangeListener { _, isChecked ->
            if (bindingBuilderControls) return@setOnCheckedChangeListener
            SampleImKitManager.applyAudioProcessor(isChecked)
        }

        // Builder-level rebuild
        viewBind.btnApplyRebuild.clickTrigger {
            applyAndRebuildChatManager()
        }
    }

    private fun setupPlatformButtons(
        app: WKChatApp,
        pauseBtn: MaterialButton,
        logoutBtn: MaterialButton,
        getStateBtn: MaterialButton,
    ) {
        pauseBtn.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            val nextPaused = !manager.isPaused(app)
            manager.setPaused(app, nextPaused)
            refreshGlobalAndPlatformButtons()
            toast("${app.name} paused=$nextPaused")
        }
        logoutBtn.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            runCompletable(manager.logout(app), "logout(${app.name})")
        }
        getStateBtn.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            val state = manager.getState(app)
            val capability = manager.getCapability(app)
            toast("${app.name}: cap=$capability phase=${state.phase} aligned=${state.watchAligned}")
        }
    }

    private fun setupCustomAuthButtons(
        app: WKChatApp,
        passwordBtn: MaterialButton,
        cancelBtn: MaterialButton,
        confirmLogoutBtn: MaterialButton,
        rejectLogoutBtn: MaterialButton,
    ) {
        passwordBtn.clickTrigger {
            showPasswordDialog(app)
        }
        cancelBtn.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            runCompletable(manager.cancelLogin(app), "cancelLogin(${app.name})")
        }
        confirmLogoutBtn.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            runCompletable(manager.confirmWatchLogout(app, true), "confirmWatchLogout(${app.name}, true)")
        }
        rejectLogoutBtn.clickTrigger {
            val manager = activeManager ?: return@clickTrigger
            runCompletable(manager.confirmWatchLogout(app, false), "confirmWatchLogout(${app.name}, false)")
        }
    }

    private fun observeSharedStreams() {
        uiDisposables.add(
            wearKit.connector.observeConnectorState()
                .startWithItem(wearKit.connector.getConnectorState())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ state ->
                    renderDeviceInfo(state)
                }, { Timber.w(it) })
        )

        uiDisposables.add(
            WKChatAppNotificationGate.observeSuppressedApps()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ apps ->
                    val text = if (apps.isEmpty()) {
                        getString(R.string.imkit_suppressed_none)
                    } else {
                        apps.joinToString(", ") { it.name }
                    }
                    viewBind.tvSuppressedApps.text = getString(R.string.imkit_suppressed_apps, text)
                }, { Timber.w(it) })
        )

        uiDisposables.add(
            SampleImKitManager.observeLastAudioCapture()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ summary ->
                    viewBind.tvAudioCaptureSummary.text = getString(
                        R.string.imkit_audio_capture_summary,
                        summary.purpose.name,
                        summary.sampleCount,
                        summary.peakAbs,
                        timeFormat.format(Date(summary.timestampMs)),
                    )
                }, { Timber.w(it) })
        )

        uiDisposables.add(
            SampleImKitManager.observeChatManager()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ manager ->
                    bindChatManager(manager)
                }, { Timber.w(it) })
        )
    }

    private fun bindChatManager(manager: ChatManager) {
        activeManager = manager
        managerDisposables.dispose()
        managerDisposables = CompositeDisposable()

        bindBuilderControlsFromConfig(SampleImKitManager.currentConfig)
        renderTelegramNote()
        renderUserAndLanguage()
        refreshGlobalAndPlatformButtons()

        managerDisposables.add(
            manager.observeStates()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ states ->
                    latestStates = states
                    renderAllPlatforms(manager, states)
                }, { Timber.w(it, "observeStates error") })
        )

        // Demonstrate observeState(app, replay = false) for incremental change logging.
        WKChatApp.values().forEach { app ->
            managerDisposables.add(
                manager.observeState(app, replay = false)
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe({ state ->
                        appendEventLog(state)
                    }, { Timber.w(it, "observeState(%s) error", app) })
            )
        }
    }

    private fun renderDeviceInfo(state: WKConnectorState) {
        val address = currentDeviceAddress() ?: "-"
        viewBind.tvDeviceInfo.text = getString(R.string.imkit_device_info, address, state.name)
    }

    private fun renderTelegramNote() {
        when (SampleImKitManager.telegramRegistrationStatus) {
            TelegramRegistrationStatus.REGISTERED -> {
                viewBind.tvTelegramNote.visibility = View.GONE
            }
            TelegramRegistrationStatus.PLACEHOLDER -> {
                viewBind.tvTelegramNote.setText(R.string.imkit_telegram_note_placeholder)
                viewBind.tvTelegramNote.visibility = View.VISIBLE
            }
            TelegramRegistrationStatus.INVALID_CREDENTIALS -> {
                viewBind.tvTelegramNote.setText(R.string.imkit_telegram_note_invalid)
                viewBind.tvTelegramNote.visibility = View.VISIBLE
            }
        }
    }

    private fun renderUserAndLanguage() {
        val userIdText = activeManager?.getUserId() ?: getString(R.string.imkit_user_id_null)
        viewBind.tvUserId.text = getString(R.string.imkit_user_id_label, userIdText)

        val langText = SampleImKitManager.currentConfig.languageTag ?: getString(R.string.imkit_language_system)
        viewBind.tvLanguage.text = getString(R.string.imkit_language_label, langText)
    }

    private fun renderAllPlatforms(manager: ChatManager, states: Map<WKChatApp, ChatState>) {
        renderPlatform(
            manager = manager,
            app = WKChatApp.WHATSAPP,
            state = states[WKChatApp.WHATSAPP] ?: manager.getState(WKChatApp.WHATSAPP),
            stateView = viewBind.tvWhatsappState,
            pauseBtn = viewBind.btnWhatsappPause,
            customAuthLayout = null,
            passwordLayout = null,
            logoutConfirmLayout = null,
        )
        renderPlatform(
            manager = manager,
            app = WKChatApp.TELEGRAM,
            state = states[WKChatApp.TELEGRAM] ?: manager.getState(WKChatApp.TELEGRAM),
            stateView = viewBind.tvTelegramState,
            pauseBtn = viewBind.btnTelegramPause,
            customAuthLayout = viewBind.layoutTelegramCustomAuth,
            passwordLayout = viewBind.layoutTelegramPassword,
            logoutConfirmLayout = viewBind.layoutTelegramLogoutConfirm,
        )
        renderPlatform(
            manager = manager,
            app = WKChatApp.MAX,
            state = states[WKChatApp.MAX] ?: manager.getState(WKChatApp.MAX),
            stateView = viewBind.tvMaxState,
            pauseBtn = viewBind.btnMaxPause,
            customAuthLayout = viewBind.layoutMaxCustomAuth,
            passwordLayout = viewBind.layoutMaxPassword,
            logoutConfirmLayout = viewBind.layoutMaxLogoutConfirm,
        )
        refreshGlobalAndPlatformButtons()
    }

    private fun renderPlatform(
        manager: ChatManager,
        app: WKChatApp,
        state: ChatState,
        stateView: TextView,
        pauseBtn: MaterialButton,
        customAuthLayout: LinearLayout?,
        passwordLayout: LinearLayout?,
        logoutConfirmLayout: LinearLayout?,
    ) {
        val cap = manager.getCapability(app)
        val paused = manager.isPaused(app)
        val updatedText = if (state.updatedAt > 0) timeFormat.format(Date(state.updatedAt)) else "-"
        stateView.text = buildString {
            append("cap=").append(cap)
            append(" | phase=").append(state.phase)
            append(" | paused=").append(paused)
            append("\naccount=").append(state.accountName ?: "-")
            append(" | aligned=").append(state.watchAligned)
            append(" | watchLogoutConfirm=").append(state.watchLogoutConfirmationRequired)
            append("\nerror=").append(state.error ?: "-")
            if (!state.reason.isNullOrBlank()) {
                append(" (").append(state.reason).append(')')
            }
            append(" | updated=").append(updatedText)
        }
        pauseBtn.setText(if (paused) R.string.imkit_resume else R.string.imkit_pause)

        if (customAuthLayout != null && passwordLayout != null && logoutConfirmLayout != null) {
            val vis = CustomAuthVisibility.compute(
                authorizationUiEnabled = SampleImKitManager.currentConfig.authorizationUiEnabled,
                phase = state.phase,
                watchLogoutConfirmationRequired = state.watchLogoutConfirmationRequired,
            )
            customAuthLayout.visibility = if (vis.showContainer) View.VISIBLE else View.GONE
            passwordLayout.visibility = if (vis.showPasswordRow) View.VISIBLE else View.GONE
            logoutConfirmLayout.visibility = if (vis.showWatchLogoutRow) View.VISIBLE else View.GONE
        }
    }

    private fun refreshGlobalAndPlatformButtons() {
        val manager = activeManager ?: return
        viewBind.btnPauseAll.setText(
            if (manager.isPaused()) R.string.imkit_resume_all else R.string.imkit_pause_all
        )
        viewBind.btnWhatsappPause.setText(
            if (manager.isPaused(WKChatApp.WHATSAPP)) R.string.imkit_resume else R.string.imkit_pause
        )
        viewBind.btnTelegramPause.setText(
            if (manager.isPaused(WKChatApp.TELEGRAM)) R.string.imkit_resume else R.string.imkit_pause
        )
        viewBind.btnMaxPause.setText(
            if (manager.isPaused(WKChatApp.MAX)) R.string.imkit_resume else R.string.imkit_pause
        )
    }

    private fun appendEventLog(state: ChatState) {
        val line = "${timeFormat.format(Date())} [${state.app}] phase=${state.phase} aligned=${state.watchAligned}" +
            (state.error?.let { " err=$it" } ?: "")
        eventLogLines.addFirst(line)
        while (eventLogLines.size > MAX_LOG_LINES) {
            eventLogLines.removeLast()
        }
        viewBind.tvEventLog.text = eventLogLines.joinToString("\n")
    }

    private fun bindBuilderControlsFromConfig(config: ImKitConfig) {
        bindingBuilderControls = true
        try {
            viewBind.switchAudioProcessor.isChecked = config.audioProcessorEnabled
            viewBind.switchSuppressNotifications.isChecked = config.suppressOfficialNotifications
            viewBind.switchAuthorizationUi.isChecked = config.authorizationUiEnabled
            viewBind.etTelegramApiId.setText(if (config.telegramApiId > 0) config.telegramApiId.toString() else "")
            viewBind.etTelegramApiHash.setText(config.telegramApiHash)
            val checkedId = when (config.speechRecognizerMode) {
                SpeechRecognizerMode.ZIPFORMER -> R.id.rb_stt_zipformer
                SpeechRecognizerMode.SYSTEM -> R.id.rb_stt_system
                SpeechRecognizerMode.CHAINED_ZIPFORMER_SYSTEM -> R.id.rb_stt_chained
                SpeechRecognizerMode.CUSTOM_DEMO -> R.id.rb_stt_custom
            }
            viewBind.rgSttMode.check(checkedId)
        } finally {
            bindingBuilderControls = false
        }
    }

    private fun applyAndRebuildChatManager() {
        val parsedTelegram = ImKitConfigValidator.parseTelegramInput(
            rawApiId = viewBind.etTelegramApiId.text?.toString(),
            rawApiHash = viewBind.etTelegramApiHash.text?.toString(),
        )
        val (apiId, apiHash) = when (parsedTelegram) {
            is TelegramInputResult.Valid -> parsedTelegram.apiId to parsedTelegram.apiHash
            TelegramInputResult.InvalidApiId -> {
                toast(R.string.imkit_invalid_api_id)
                return
            }
            TelegramInputResult.InvalidApiHash -> {
                toast(R.string.imkit_invalid_api_hash)
                return
            }
        }
        val sttMode = when (viewBind.rgSttMode.checkedRadioButtonId) {
            R.id.rb_stt_system -> SpeechRecognizerMode.SYSTEM
            R.id.rb_stt_chained -> SpeechRecognizerMode.CHAINED_ZIPFORMER_SYSTEM
            R.id.rb_stt_custom -> SpeechRecognizerMode.CUSTOM_DEMO
            else -> SpeechRecognizerMode.ZIPFORMER
        }
        val newConfig = SampleImKitManager.currentConfig.copy(
            telegramApiId = apiId,
            telegramApiHash = apiHash,
            suppressOfficialNotifications = viewBind.switchSuppressNotifications.isChecked,
            authorizationUiEnabled = viewBind.switchAuthorizationUi.isChecked,
            speechRecognizerMode = sttMode,
            audioProcessorEnabled = viewBind.switchAudioProcessor.isChecked,
        )
        viewBind.btnApplyRebuild.isEnabled = false
        uiDisposables.add(
            SampleImKitManager.rebuild(newConfig, foregroundActivity = this)
                .observeOn(AndroidSchedulers.mainThread())
                .doOnTerminate { viewBind.btnApplyRebuild.isEnabled = true }
                .subscribe({
                    renderTelegramNote()
                    toast(R.string.imkit_rebuild_success)
                }, {
                    Timber.w(it, "rebuild ChatManager failed")
                    toast(it.message ?: getString(R.string.tip_failed))
                })
        )
    }

    private fun showPasswordDialog(app: WKChatApp) {
        val state = latestStates[app] ?: activeManager?.getState(app)
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setHint(R.string.imkit_password_hint)
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.imkit_password_dialog_title, app.name))
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val pwd = input.text?.toString().orEmpty()
                if (pwd.isEmpty()) {
                    toast(R.string.imkit_password_empty)
                    return@setPositiveButton
                }
                val manager = activeManager ?: return@setPositiveButton
                runCompletable(manager.submitPassword(app, pwd), "submitPassword(${app.name})")
            }
        if (state?.error == ChatError.PASSWORD_REJECTED) {
            builder.setMessage(R.string.imkit_password_rejected_hint)
        }
        builder.show()
    }

    private fun showLanguageDialog() {
        val presets = arrayOf(
            getString(R.string.imkit_language_system) to null,
            "zh-CN" to "zh-CN",
            "zh-Hant-TW" to "zh-Hant-TW",
            "en-US" to "en-US",
            "ru-RU" to "ru-RU",
            getString(R.string.imkit_language_custom) to CUSTOM_LANGUAGE_SENTINEL,
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.imkit_select_language)
            .setItems(presets.map { it.first }.toTypedArray()) { _, which ->
                val value = presets[which].second
                if (value == CUSTOM_LANGUAGE_SENTINEL) {
                    showCustomLanguageInputDialog()
                } else {
                    SampleImKitManager.updateLanguage(value)
                    renderUserAndLanguage()
                }
            }
            .show()
    }

    private fun showCustomLanguageInputDialog() {
        val input = EditText(this).apply {
            setHint(R.string.imkit_language_custom_hint)
            setText(SampleImKitManager.currentConfig.languageTag.orEmpty())
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.imkit_language_custom)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                SampleImKitManager.updateLanguage(input.text?.toString())
                renderUserAndLanguage()
            }
            .show()
    }

    private fun runCompletable(completable: Completable, label: String) {
        uiDisposables.add(
            completable
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({
                    toast("$label: OK")
                }, {
                    Timber.w(it, "%s failed", label)
                    toast("$label failed: ${it.message}")
                })
        )
    }

    private fun currentDeviceAddress(): String? {
        return wearKit.connector.getDevice()?.address ?: PreferencesStorage.getLastDevice()?.address
    }

    companion object {
        private const val MAX_LOG_LINES = 12
        private const val CUSTOM_LANGUAGE_SENTINEL = "__CUSTOM__"

        fun start(context: Context) {
            context.startActivity(Intent(context, ImKitDemoActivity::class.java))
        }
    }
}
