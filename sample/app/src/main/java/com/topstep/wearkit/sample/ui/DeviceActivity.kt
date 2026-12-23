package com.topstep.wearkit.sample.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.github.kilnn.tool.widget.ktx.clickTrigger
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.topstep.fitcloud.sdk.v2.FcSDK
import com.topstep.flywear.sdk.model.core.FwAuthMode
import com.topstep.wearkit.apis.model.core.WKConnectorState
import com.topstep.wearkit.sample.MyApplication
import com.topstep.wearkit.sample.R
import com.topstep.wearkit.sample.data.PreferencesStorage
import com.topstep.wearkit.sample.data.UserManager
import com.topstep.wearkit.sample.databinding.ActivityDeviceBinding
import com.topstep.wearkit.sample.model.DeviceInfo
import com.topstep.wearkit.sample.model.UserInfo
import com.topstep.wearkit.sample.ui.ai.SpeechAiActivity
import com.topstep.wearkit.sample.ui.ai.SpeechAiManager
import com.topstep.wearkit.sample.ui.base.BaseActivity
import com.topstep.wearkit.sample.ui.basic.DeviceBasicActivity
import com.topstep.wearkit.sample.ui.config.DeviceConfigActivity
import com.topstep.wearkit.sample.ui.dial.base.DialBaseActivity
import com.topstep.wearkit.sample.ui.dial.style.DialBaseCustomActivity
import com.topstep.wearkit.sample.ui.dial.style.DialDanMuCustomActivity
import com.topstep.wearkit.sample.ui.dial.style.DialMultCustomActivity
import com.topstep.wearkit.sample.ui.dial.style.DialVideoCustomActivity
import com.topstep.wearkit.sample.ui.discovery.ScannerHelper
import com.topstep.wearkit.sample.ui.game.GamePushActivity
import com.topstep.wearkit.sample.ui.imkit.SampleImKit
import com.topstep.wearkit.sample.ui.measure.MeasureActivity
import com.topstep.wearkit.sample.ui.music.MediaControlActivity
import com.topstep.wearkit.sample.ui.music.MusicActivity
import com.topstep.wearkit.sample.ui.ota.LocalOtaActivity
import com.topstep.wearkit.sample.ui.others.OthersActivity
import com.topstep.wearkit.sample.ui.raw.RawFcSdkActivity
import com.topstep.wearkit.sample.ui.special.BusinessCardActivity
import com.topstep.wearkit.sample.ui.special.PaymentCodeActivity
import com.topstep.wearkit.sample.ui.sport.SportPushActivity
import com.topstep.wearkit.sample.ui.sync.SyncDataActivity
import com.topstep.wearkit.sample.utils.launchRepeatOnStarted
import com.topstep.wearkit.sample.utils.permission.PermissionHelper
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.Disposable
import kotlinx.coroutines.launch
import kotlinx.coroutines.rx3.asFlow
import timber.log.Timber

class DeviceActivity : BaseActivity() {

    private val wearKit = MyApplication.wearKit
    private lateinit var viewBind: ActivityDeviceBinding
    private lateinit var device: DeviceInfo

    private var pullLogDisposable: Disposable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewBind = ActivityDeviceBinding.inflate(layoutInflater)
        setContentView(viewBind.root)
        supportActionBar?.setTitle(R.string.device_module)

        device = intent.getParcelableExtra(EXTRA_DEVICE)!!
        PreferencesStorage.setLastDevice(device)

        viewBind.tvDeviceName.text = device.name
        viewBind.tvDeviceAddress.text = device.address

        lifecycle.launchRepeatOnStarted {
            launch {
                wearKit.connector.observeConnectorState().startWithItem(wearKit.connector.getConnectorState()).asFlow().collect {
                    viewBind.tvDeviceState.text = when (it) {
                        WKConnectorState.DISCONNECTED -> getString(R.string.device_state_disconnected)
                        WKConnectorState.PRE_CONNECTING,
                        WKConnectorState.CONNECTING,
                        WKConnectorState.PRE_CONNECTED,
                            -> getString(R.string.device_state_connecting)
                        WKConnectorState.CONNECTED -> getString(R.string.device_state_connected)
                    }
                }
            }
        }

        //BLE + 定位权限弹完再连接，避免设备立刻要 GPS 时权限还没批
        PermissionHelper.requestBle(this) {
            if (isDestroyed) return@requestBle
            PermissionHelper.requestLocation(this) {
                if (isDestroyed) return@requestLocation
                connect(UserManager.flowAuthedUser.value)
            }
        }

        viewBind.itemBasic.clickTrigger {
            startActivity(Intent(this, DeviceBasicActivity::class.java))
        }

        viewBind.itemConfig.clickTrigger {
            startActivity(Intent(this, DeviceConfigActivity::class.java))
        }

        viewBind.itemVersionInfo.clickTrigger {
            startActivity(Intent(this, LocalOtaActivity::class.java))
        }

        viewBind.itemMusicPush.clickTrigger {
            PermissionHelper.requestReadAudio(this) { granted ->
                if (granted) {
                    if (wearKit.connector.getConnectorState() != WKConnectorState.CONNECTED) {
                        toast("Device not connected!")
                    } else if (!wearKit.musicAbility.compat.isSupport()) {
                        toast("UnSupport!")
                    } else {
                        startActivity(Intent(this, MusicActivity::class.java))
                    }
                }
            }
        }

        viewBind.itemHealthMeasurement.clickTrigger {
            startActivity(Intent(this, MeasureActivity::class.java))
        }

        viewBind.itemMedia.clickTrigger {
            startActivity(Intent(this, MediaControlActivity::class.java))
        }

        viewBind.itemSyncData.clickTrigger {
            startActivity(Intent(this, SyncDataActivity::class.java))
        }

        viewBind.itemDialBase.clickTrigger {
            if (wearKit.connector.getConnectorState() != WKConnectorState.CONNECTED) {
                toast("Device not connected!")
            } else if (!wearKit.dialAbility.compat.isSupport()) {
                toast("UnSupport!")
            } else {
                startActivity(Intent(this, DialBaseActivity::class.java))
            }
        }

        viewBind.itemDialCustomStyle.clickTrigger {
            if (wearKit.connector.getConnectorState() != WKConnectorState.CONNECTED) {
                toast("Device not connected!")
            } else if (!wearKit.dialStyleAbility.compat.isSupport()) {
                toast("UnSupport!")
            } else {
                showDialCustomStyleDialog()
            }
        }

        viewBind.itemSportPush.clickTrigger {
            if (wearKit.connector.getConnectorState() != WKConnectorState.CONNECTED) {
                toast("Device not connected!")
            } else if (!wearKit.sportUIAbility.compat.isSupport()) {
                toast("UnSupport!")
            } else {
                startActivity(Intent(this, SportPushActivity::class.java))
            }
        }

        viewBind.itemGamePush.clickTrigger {
            if (wearKit.connector.getConnectorState() != WKConnectorState.CONNECTED) {
                toast("Device not connected!")
            } else if (!wearKit.gameUIAbility.compat.isSupport()) {
                toast("UnSupport!")
            } else {
                startActivity(Intent(this, GamePushActivity::class.java))
            }
        }

        viewBind.itemPaymentCode.clickTrigger {
            if (wearKit.connector.getConnectorState() != WKConnectorState.CONNECTED) {
                toast("Device not connected!")
            } else if (!wearKit.paymentCodeAbility.compat.isSupport()) {
                toast(R.string.tip_un_support)
            } else {
                startActivity(Intent(this, PaymentCodeActivity::class.java))
            }
        }

        viewBind.itemBusinessCard.clickTrigger {
            if (wearKit.connector.getConnectorState() != WKConnectorState.CONNECTED) {
                toast("Device not connected!")
            } else if (!wearKit.businessCardAbility.compat.isSupport()) {
                toast(R.string.tip_un_support)
            } else {
                startActivity(Intent(this, BusinessCardActivity::class.java))
            }
        }

        viewBind.itemPullLog.clickTrigger {
            if (wearKit.connector.getConnectorState() != WKConnectorState.CONNECTED) {
                toast("Device not connected!")
            } else if (!wearKit.logAbility.compat.isSupport()) {
                toast("UnSupport!")
            } else {
                if (pullLogDisposable?.isDisposed != false) {
                    pullLogDisposable = wearKit.logAbility.pull()
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe({
                            Timber.w("pull log progress:" + it.progress)
                            val file = it.result
                            if (file != null) {
                                if (!file.exists()) {
                                    toast("Device has no logs")
                                } else {
                                    toast("Log file save:${file.path}")
                                }
                            } else {
                                toast("progress:" + it.progress)
                            }
                        }, {
                            Timber.w(it)
                            toast(it.stackTraceToString())
                        })
                }
            }
        }

        viewBind.itemDisconnect.clickTrigger {
            wearKit.connector.close()
        }

        viewBind.itemOthers.clickTrigger {
            startActivity(Intent(this, OthersActivity::class.java))
        }

        viewBind.itemRawFcsdk.clickTrigger {
            val raw = wearKit.getRawSDK() as? FcSDK
            if (raw == null) {
                toast("This is not a FcSDK device!")
                return@clickTrigger
            }
            startActivity(Intent(this, RawFcSdkActivity::class.java))
        }

        viewBind.itemSpeechAi.clickTrigger {
            showSpeechAiDialog()
        }

        viewBind.itemImkit.clickTrigger {
            SampleImKit.openDemo(this)
        }
    }

    override fun onStop() {
        super.onStop()
        //Close device
        if (isFinishing) {
            wearKit.connector.close()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        pullLogDisposable?.dispose()
    }

    private fun showSpeechAiDialog() {
        val options = arrayOf(
            getString(R.string.ds_speech_ai_starburst) to SpeechAiManager.Vendor.STAR_BURST,
            getString(R.string.ds_speech_ai_eyeear) to SpeechAiManager.Vendor.EYE_EAR,
            getString(R.string.ds_speech_ai_mltcloud) to SpeechAiManager.Vendor.MLT_CLOUD,
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ds_speech_ai_select)
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                SpeechAiManager.select(options[which].second)
                startActivity(Intent(this, SpeechAiActivity::class.java))
            }
            .show()
    }

    private fun showDialCustomStyleDialog() {
        val compat = wearKit.dialStyleAbility.compat
        val options = ArrayList<Pair<String, Class<*>>>()
        options.add(getString(R.string.dial_custom_style_base) to DialBaseCustomActivity::class.java)
        if (compat.isSupportVideoBackground()) {
            options.add(getString(R.string.dial_custom_style_video) to DialVideoCustomActivity::class.java)
        }
        if (compat.isSupportMultipleBackground()) {
            options.add(getString(R.string.dial_custom_style_multiple) to DialMultCustomActivity::class.java)
        }
        if (compat.isSupportDanMuBackground()) {
            options.add(getString(R.string.dial_custom_style_danmu) to DialDanMuCustomActivity::class.java)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dial_custom_style)
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                startActivity(Intent(this, options[which].second))
            }
            .show()
    }

    private fun connect(user: UserInfo?) {
        //Call close or connect based on whether the current user is logged in or not
        if (user == null) {
            wearKit.connector.close()
        } else {
            //When user information changes, call connect again
            wearKit.connector.connect(
                type = device.type,
                address = device.address,
                authMode = FwAuthMode.AUTO,
                authCode = null,
                userId = user.id.toString(),
                sex = user.sex,
                age = user.age,
                height = user.height.toFloat(),
                weight = user.weight.toFloat(),
                scanRecord = ScannerHelper.getScanRecordCache(device.address),
            )
        }
    }

    companion object {
        private const val EXTRA_DEVICE = "device"

        fun start(context: Context, device: DeviceInfo) {
            context.startActivity(
                Intent(context, DeviceActivity::class.java).apply {
                    putExtra(EXTRA_DEVICE, device)
                }
            )
        }

    }
}