package com.topstep.wearkit.sample.ui.ai.handler

import android.content.Context
import com.topstep.aikit.audio.AiAudioSource
import com.topstep.aikit.model.AiAudioFormat
import com.topstep.wearkit.apis.model.speech.WKSpeechSession
import com.topstep.wearkit.sample.ui.ai.wav.SaveWavForDebug
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.subjects.UnicastSubject

/**
 * 将手表会话音频转发给 AiKit。
 *
 * 构造时立即订阅 [WKSpeechSession.audio] 并缓存，避免设备因超时自动 release，也避免 [onStart] 前丢帧。
 * [onStart] 再订阅这条缓存，按到达顺序补发后转为实时转发。
 *
 * 注意：[WKSpeechSession.format] 仅在订阅 [WKSpeechSession.audio] 后才有值，
 * [getFormat] 会在首帧非空数据时由 [AiAudioSource] 调用，勿在订阅前访问。
 *
 * @param onAudioStart 收到首帧音频时回调一次（用于 UI 开始计时等）。
 * @param onAudioStop 音频流结束（complete / error / 主动 [stop]）时回调一次。
 */
class SessionAudioSource(
    context: Context,
    val session: WKSpeechSession,
    private val onAudioStart: (() -> Unit)? = null,
    private val onAudioStop: ((Throwable?) -> Unit)? = null,
) : AiAudioSource(context) {

    private var rawDisposable: Disposable? = null
    private var audioDisposable: Disposable? = null
    private var upstreamReleased = false
    private val saveWavForDebug = SaveWavForDebug(context)
    private var debugStarted = false
    private var startNotified = false
    private var stopNotified = false

    /** 订阅前缓存，[onStart] 订阅后按序交出并改为实时转发。toSerialized 保证音频线程写入不并发。 */
    private val cached = UnicastSubject.create<ByteArray>().toSerialized()

    init {
        rawDisposable = session.audio().subscribe(
            { cached.onNext(it.copyOf()) },
            { cached.onError(it) },
            { cached.onComplete() },
        )
    }

    override fun getFormat(): AiAudioFormat {
        val f = session.format
            ?: error("session.format is null; audio() must be subscribed first")
        return when (f) {
            WKSpeechSession.Format.PCM -> AiAudioFormat.PCM
            is WKSpeechSession.Format.OPUS -> AiAudioFormat.OPUS(f.frameSize)
        }
    }

    override fun onStart() {
        super.onStart()
        audioDisposable = cached.subscribe({ data ->
            if (!startNotified) {
                startNotified = true
                onAudioStart?.invoke()
            }
            if (!debugStarted) {
                debugStarted = true
                saveWavForDebug.start(getFormat())
            }
            saveWavForDebug.write(data)
            sendData(data)
        }, {
            stop(it)
        }, {
            stop()
        })
    }

    /**
     * 关掉构造时的 [WKSpeechSession.audio] 订阅。
     * [AiAudioSource.stop] 在 start 之前不会回调 [onStop]，停止采集必须走这里。
     */
    internal fun releaseUpstream() {
        val upstream = synchronized(this) {
            if (upstreamReleased) return
            upstreamReleased = true
            rawDisposable.also { rawDisposable = null }
        }
        upstream?.dispose()
        cached.onComplete()
    }

    private fun notifyAudioStop(error: Throwable?) {
        if (stopNotified) return
        stopNotified = true
        onAudioStop?.invoke(error)
    }

    override fun onStop(throwable: Throwable?) {
        super.onStop(throwable)
        audioDisposable?.dispose()
        audioDisposable = null
        releaseUpstream()
        if (debugStarted) {
            saveWavForDebug.finish()
            debugStarted = false
        }
        // dispose 之后 session 已自行 release，再通知业务
        notifyAudioStop(throwable)
    }
}
