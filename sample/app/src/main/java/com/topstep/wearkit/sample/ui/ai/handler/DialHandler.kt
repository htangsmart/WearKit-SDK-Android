package com.topstep.wearkit.sample.ui.ai.handler

import android.content.Context
import android.graphics.Point
import android.net.Uri
import com.topstep.aikit.AiKit
import com.topstep.aikit.model.AiAsrParams
import com.topstep.aikit.model.AiAsrResult
import com.topstep.wearkit.apis.ability.dial.WKDialStyleAbility
import com.topstep.wearkit.apis.ability.speech.WKSpeechAiAbility
import com.topstep.wearkit.apis.model.speech.WKSpeechAiError
import com.topstep.wearkit.apis.model.speech.WKSpeechAiMessage
import com.topstep.wearkit.apis.model.speech.WKSpeechSession
import com.topstep.wearkit.base.download.AnyDownloader
import com.topstep.wearkit.sample.MyApplication
import com.topstep.wearkit.sample.MyDialStyleProvider
import com.topstep.wearkit.sample.ui.ai.dial.DialTranscript
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import timber.log.Timber
import java.io.File

/**
 * [WKSpeechSession.Scene.DIAL]
 *
 * 1. 语音 → AiKit ASR → [sendText]
 * 2. [DIAL_GENERATE_IMAGE]：确认用文字生图 → [aiKit.text.generateImage] → 自动 [sendImage] 推**图片**预览
 * 3. 页面「主动推送表盘」或 [DIAL_GENERATE_DIAL] 触发 [prepareDial] → [install]；
 *    仅生成表盘失败时 [sendError]（安装失败不上报）
 */
class DialHandler(
    context: Context,
    speechAi: WKSpeechAiAbility,
    aiKit: AiKit,
    session: WKSpeechSession,
    onReleased: () -> Unit,
) : SceneHandler(context, speechAi, aiKit, session, onReleased) {

    override val scene = WKSpeechSession.Scene.DIAL
    override val tag = "DialHandler"

    private var imageWidth: Int = 0
    private var imageHeight: Int = 0

    /** 已完成的 ASR 文本，作为文生图提示词 */
    private var prompt: String = ""

    /** 预览阶段已准备好的图片（供后续组盘使用） */
    private var preparedImageFile: File? = null

    /** 图片尚未就绪时，先记下表盘推送请求 */
    @Volatile
    private var dialPushRequested = false

    @Volatile
    private var dialPushing = false

    override fun onStart() {
        Timber.tag(tag).i("start ASR")
        DialTranscript.onSessionStarted()
        val source = bindAudioSource()
        disposables.add(
            aiKit.audio.asr(
                source, AiAsrParams(
                    originalLocale = "zh-CN",
                    translateLocale = null,
                    originalFileRequired = false,
                    translateTtsRequired = false,
                    autoStop = true,
                )
            ).subscribe({ result ->
                when (result) {
                    is AiAsrResult.OriginalText -> {
                        Timber.tag(tag).i(
                            "asr[%d]: %s complete=%s",
                            result.index, result.text, result.isComplete
                        )
                        if (result.isComplete) {
                            prompt = result.text
                            DialTranscript.onRecognized(result.text)
                            speechAi.dial
                                .sendText(result.text, true)
                                .onErrorComplete()
                                .subscribe()
                        } else {
                            DialTranscript.onRecognizing(result.text)
                        }
                    }
                    else -> {}
                }
            }, {
                Timber.tag(tag).w(it, "asr error")
                DialTranscript.onError(it.message.orEmpty().ifEmpty { "asr error" })
                speechAi.dial
                    .sendError(WKSpeechAiError.UNRECOGNIZED, it.message.orEmpty())
                    .onErrorComplete()
                    .subscribe()
                release()
            })
        )
    }

    override fun onMessage(msg: WKSpeechAiMessage) {
        when (msg.type) {
            WKSpeechAiMessage.Type.DIAL_GENERATE_IMAGE -> {
                val size = msg.data as? Point
                if (size == null || size.x <= 0 || size.y <= 0) {
                    Timber.tag(tag).w("DIAL_GENERATE_IMAGE invalid device size: %s", msg.data)
                    DialTranscript.onError("invalid image size")
                    speechAi.dial
                        .sendError(WKSpeechAiError.OTHERS, "invalid image size")
                        .onErrorComplete()
                        .subscribe()
                    return
                }
                imageWidth = size.x
                imageHeight = size.y
                Timber.tag(tag).i(
                    "DIAL_GENERATE_IMAGE device %dx%d → generate image",
                    imageWidth, imageHeight
                )
                preparePreviewImage()
            }
            WKSpeechAiMessage.Type.DIAL_GENERATE_DIAL -> {
                Timber.tag(tag).i("DIAL_GENERATE_DIAL → push dial")
                requestPushDial()
            }
        }
    }

    /** 文生图完成后展示图片，并自动推送到设备。 */
    private fun preparePreviewImage() {
        val text = prompt.trim()
        if (text.isEmpty()) {
            Timber.tag(tag).w("DIAL_GENERATE_IMAGE empty prompt")
            DialTranscript.onError("empty prompt")
            speechAi.dial
                .sendError(WKSpeechAiError.OTHERS, "empty prompt")
                .onErrorComplete()
                .subscribe()
            return
        }
        DialTranscript.onGeneratingImage()
        val request = try {
            aiKit.text.generateImage(text, imageWidth, imageHeight)
        } catch (e: Throwable) {
            Single.error(e)
        }
        disposables.add(
            request
                .subscribeOn(Schedulers.io())
                .flatMap { location -> resolveImageFile(location) }
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ file ->
                    preparedImageFile = file
                    Timber.tag(tag).i(
                        "image ready %s (device %dx%d)",
                        file.absolutePath, imageWidth, imageHeight
                    )
                    DialTranscript.onImageReady(file.absolutePath)
                    pushPreparedImage(file)
                    if (dialPushRequested) {
                        requestPushDial()
                    }
                }, {
                    Timber.tag(tag).w(it, "prepareImage failed")
                    DialTranscript.onError(it.message.orEmpty().ifEmpty { "prepareImage failed" })
                    speechAi.dial
                        .sendError(WKSpeechAiError.OTHERS, it.message.orEmpty())
                        .onErrorComplete()
                        .subscribe()
                })
        )
    }

    /** 生图完成后自动把预览图发到设备，成功后才允许主动推送表盘。 */
    private fun pushPreparedImage(file: File) {
        DialTranscript.onPushingImage()
        Timber.tag(tag).i("sendImage %s", file.absolutePath)
        disposables.add(
            speechAi.dial.sendImage(file)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ progress ->
                    Timber.tag(tag).i("sendImage progress=%d", progress)
                }, {
                    Timber.tag(tag).w(it, "sendImage failed")
                    DialTranscript.onError(it.message.orEmpty().ifEmpty { "sendImage failed" })
                }, {
                    Timber.tag(tag).i("sendImage complete")
                    DialTranscript.onImagePushed {
                        requestPushDial()
                    }
                })
        )
    }

    /**
     * 将准备好的表盘文件安装到设备。
     * 仅 [prepareDial]（生成表盘）失败时 [WKSpeechAiAbility.Dial.sendError]；安装失败只打日志。
     */
    private fun requestPushDial() {
        if (dialPushing) {
            Timber.tag(tag).i("pushDial skipped: already running")
            return
        }
        if (preparedImageFile == null) {
            dialPushRequested = true
            Timber.tag(tag).i("pushDial deferred until image ready")
            return
        }
        dialPushRequested = false
        pushDial()
    }

    private fun pushDial() {
        val imageFile = preparedImageFile
        if (imageFile == null) {
            dialPushRequested = true
            Timber.tag(tag).w("pushDial: no prepared image")
            return
        }
        dialPushing = true
        DialTranscript.onPushingDial()
        disposables.add(
            prepareDial()
                .doOnError {
                    Timber.tag(tag).w(it, "prepareDial failed")
                    speechAi.dial
                        .sendError(WKSpeechAiError.OTHERS, it.message.orEmpty())
                        .onErrorComplete()
                        .subscribe()
                }
                .flatMapObservable { output ->
                    Timber.tag(tag).i(
                        "install dialId=%s file=%s",
                        output.dialId, output.dialFile.absolutePath
                    )
                    MyApplication.wearKit.dialAbility.install(output.dialId, output.dialFile)
                }
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ progress ->
                    Timber.tag(tag).i("install dial progress=%d", progress)
                }, {
                    Timber.tag(tag).w(it, "push dial failed")
                    dialPushing = false
                    DialTranscript.onImagePushed { requestPushDial() }
                }, {
                    Timber.tag(tag).i("push dial complete")
                    dialPushing = false
                    DialTranscript.onDialPushed()
                })
        )
    }

    /**
     * 把 [generateImage] 的结果收成本地文件。
     * starburst 返回 http/https，需下载；mltcloud 返回已落盘路径。
     */
    private fun resolveImageFile(location: String): Single<File> {
        val value = location.trim()
        if (value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)
        ) {
            Timber.tag(tag).i("download image %s", value)
            return AnyDownloader(context, context.cacheDir)
                .download(Uri.parse(value), null, true)
                .lastOrError()
                .map { progress ->
                    progress.result ?: throw IllegalStateException("download image empty")
                }
        }
        val path = if (value.startsWith("file://", ignoreCase = true)) {
            Uri.parse(value).path.orEmpty()
        } else {
            value
        }
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) {
            return Single.error(IllegalStateException("generated image missing"))
        }
        Timber.tag(tag).i("local image %s", file.absolutePath)
        return Single.just(file)
    }

    /**
     * 准备表盘文件（图片 → 表盘 bin）。
     */
    private fun prepareDial(): Single<WKDialStyleAbility.CreateOutput> {
        val imageFile = preparedImageFile
        if (imageFile == null) {
            return Single.error(IllegalStateException("no prepared image for dial"))
        }
        val wearKit = MyApplication.wearKit
        val backgroundUri = Uri.fromFile(imageFile)
        return MyDialStyleProvider.getResources(wearKit.deviceAbility.getDeviceInfo())
            .flatMap { optional ->
                optional.value?.let { Single.just(it) }
                    ?: wearKit.dialStyleAbility.requestCloudDialStyleResources()
            }
            .flatMap { resources ->
                wearKit.dialStyleAbility.requestConstraint(resources)
            }
            .flatMap { constraint ->
                wearKit.dialStyleAbility.createCustom(
                    constraint = constraint,
                    input = WKDialStyleAbility.CreateInput.base(
                        backgroundUri = backgroundUri,
                        style = WKDialStyleAbility.StyleConfig(
                            styleIndex = 0,
                            positionIndex = 0,
                        ),
                    ),
                )
            }
    }

    override fun onRelease() {
        imageWidth = 0
        imageHeight = 0
        prompt = ""
        preparedImageFile = null
        dialPushRequested = false
        dialPushing = false
        DialTranscript.onSessionEnded()
    }
}
