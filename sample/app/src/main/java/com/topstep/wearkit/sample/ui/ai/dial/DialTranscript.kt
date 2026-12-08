package com.topstep.wearkit.sample.ui.ai.dial

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * AI 表盘会话状态，由 [com.topstep.wearkit.sample.ui.ai.handler.DialHandler] 写入，
 * [DialActivity] 展示。
 */
object DialTranscript {

    enum class Phase {
        /** 已就绪 */
        READY,

        /** 识别中 */
        RECOGNIZING,

        /** 识别完成 */
        RECOGNIZED,

        /** 生图中 */
        GENERATING_IMAGE,

        /** 生图完成，正在自动推送图片 */
        IMAGE_READY,

        /** 推送图片中 */
        PUSHING_IMAGE,

        /** 图片已推送，可主动推送表盘 */
        IMAGE_PUSHED,

        /** 推送表盘中 */
        PUSHING_DIAL,

        /** 表盘已推送 */
        DIAL_PUSHED,

        /** 出错 */
        ERROR,
    }

    private val _phase = MutableStateFlow(Phase.READY)
    val phase: StateFlow<Phase> = _phase

    private val _recognizedText = MutableStateFlow("")
    val recognizedText: StateFlow<String> = _recognizedText

    private val _imagePath = MutableStateFlow<String?>(null)
    val imagePath: StateFlow<String?> = _imagePath

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage

    /** Handler 注册：页面点击「主动推送表盘」时回调 */
    @Volatile
    var pushDialAction: (() -> Unit)? = null
        private set

    fun onSessionStarted() {
        _phase.value = Phase.RECOGNIZING
        _recognizedText.value = ""
        _imagePath.value = null
        _errorMessage.value = null
        pushDialAction = null
    }

    fun onRecognizing(partialText: String? = null) {
        _phase.value = Phase.RECOGNIZING
        if (!partialText.isNullOrEmpty()) {
            _recognizedText.value = partialText
        }
    }

    fun onRecognized(text: String) {
        _recognizedText.value = text
        _phase.value = Phase.RECOGNIZED
    }

    fun onGeneratingImage() {
        _phase.value = Phase.GENERATING_IMAGE
    }

    fun onImageReady(path: String) {
        _imagePath.value = path
        _phase.value = Phase.IMAGE_READY
    }

    fun onPushingImage() {
        _phase.value = Phase.PUSHING_IMAGE
    }

    fun onImagePushed(pushDial: (() -> Unit)?) {
        pushDialAction = pushDial
        when (_phase.value) {
            Phase.PUSHING_DIAL, Phase.DIAL_PUSHED -> Unit
            else -> _phase.value = Phase.IMAGE_PUSHED
        }
    }

    fun onPushingDial() {
        _phase.value = Phase.PUSHING_DIAL
    }

    fun onDialPushed() {
        pushDialAction = null
        _phase.value = Phase.DIAL_PUSHED
    }

    fun onError(message: String) {
        _errorMessage.value = message
        _phase.value = Phase.ERROR
    }

    fun onSessionEnded() {
        pushDialAction = null
        when (_phase.value) {
            Phase.IMAGE_READY,
            Phase.IMAGE_PUSHED,
            Phase.DIAL_PUSHED,
            Phase.ERROR,
                -> Unit
            else -> _phase.value = Phase.READY
        }
    }

    fun requestPushDial(): Boolean {
        val action = pushDialAction ?: return false
        action.invoke()
        return true
    }
}
