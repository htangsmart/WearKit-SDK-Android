package com.topstep.wearkit.sample.ui.ai.dial

import android.os.Bundle
import android.view.View
import com.bumptech.glide.Glide
import com.topstep.wearkit.apis.model.speech.WKSpeechSession
import com.topstep.wearkit.sample.R
import com.topstep.wearkit.sample.databinding.ActivityDialBinding
import com.topstep.wearkit.sample.ui.ai.SpeechAiManager
import com.topstep.wearkit.sample.ui.base.BaseActivity
import com.topstep.wearkit.sample.utils.launchRepeatOnStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.io.File

/**
 * AI 表盘状态页：展示识别文字和生图结果。图片自动推送，推送完成后可主动推送表盘。
 * 会话通常由手表发起，本页只观察 [DialTranscript]。
 */
class DialActivity : BaseActivity() {

    private lateinit var viewBind: ActivityDialBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewBind = ActivityDialBinding.inflate(layoutInflater)
        setContentView(viewBind.root)
        supportActionBar?.setTitle(R.string.ds_speech_dial)

        viewBind.btnDialPush.setOnClickListener {
            if (!DialTranscript.requestPushDial()) {
                toast(R.string.ds_speech_dial_no_image)
            }
        }
        viewBind.btnDialExit.setOnClickListener {
            stopDialSession()
        }

        lifecycle.launchRepeatOnStarted {
            launch {
                combine(
                    DialTranscript.phase,
                    DialTranscript.recognizedText,
                    DialTranscript.imagePath,
                    DialTranscript.errorMessage,
                ) { phase, text, imagePath, error ->
                    UiSnapshot(phase, text, imagePath, error)
                }.collect { snapshot ->
                    render(snapshot)
                }
            }
            launch {
                SpeechAiManager.activeSession.collect { session ->
                    val active = session?.scene == WKSpeechSession.Scene.DIAL
                    viewBind.btnDialExit.isEnabled = active
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            stopDialSession()
        }
        super.onDestroy()
    }

    private fun stopDialSession() {
        if (SpeechAiManager.activeSession.value?.scene == WKSpeechSession.Scene.DIAL) {
            SpeechAiManager.stopActiveSession()
        }
    }

    private fun render(snapshot: UiSnapshot) {
        if (snapshot.phase == DialTranscript.Phase.ERROR && !snapshot.error.isNullOrEmpty()) {
            viewBind.tvDialState.text = getString(R.string.tip_failed) + ": " + snapshot.error
        } else {
            viewBind.tvDialState.setText(phaseLabel(snapshot.phase))
        }
        viewBind.tvDialText.text = snapshot.text.ifEmpty { "—" }

        val showPushDial = snapshot.phase == DialTranscript.Phase.IMAGE_PUSHED ||
                snapshot.phase == DialTranscript.Phase.PUSHING_DIAL ||
                snapshot.phase == DialTranscript.Phase.DIAL_PUSHED
        viewBind.btnDialPush.visibility = if (showPushDial) View.VISIBLE else View.GONE
        viewBind.btnDialPush.isEnabled = snapshot.phase == DialTranscript.Phase.IMAGE_PUSHED &&
                DialTranscript.pushDialAction != null

        val path = snapshot.imagePath
        if (!path.isNullOrEmpty() && File(path).isFile) {
            viewBind.ivDialImage.visibility = View.VISIBLE
            viewBind.tvDialImageEmpty.visibility = View.GONE
            Glide.with(this).load(File(path)).into(viewBind.ivDialImage)
        } else {
            viewBind.ivDialImage.visibility = View.GONE
            viewBind.ivDialImage.setImageDrawable(null)
            viewBind.tvDialImageEmpty.visibility = View.VISIBLE
        }
    }

    private fun phaseLabel(phase: DialTranscript.Phase): Int {
        return when (phase) {
            DialTranscript.Phase.READY -> R.string.ds_speech_ready
            DialTranscript.Phase.RECOGNIZING -> R.string.ds_speech_dial_recognizing
            DialTranscript.Phase.RECOGNIZED -> R.string.ds_speech_dial_recognized
            DialTranscript.Phase.GENERATING_IMAGE -> R.string.ds_speech_dial_generating
            DialTranscript.Phase.IMAGE_READY -> R.string.ds_speech_dial_image_ready
            DialTranscript.Phase.PUSHING_IMAGE -> R.string.ds_speech_dial_pushing
            DialTranscript.Phase.IMAGE_PUSHED -> R.string.ds_speech_dial_image_pushed
            DialTranscript.Phase.PUSHING_DIAL -> R.string.ds_speech_dial_pushing_dial
            DialTranscript.Phase.DIAL_PUSHED -> R.string.ds_speech_dial_pushed
            DialTranscript.Phase.ERROR -> R.string.tip_failed
        }
    }

    private data class UiSnapshot(
        val phase: DialTranscript.Phase,
        val text: String,
        val imagePath: String?,
        val error: String?,
    )
}
