package com.topstep.wearkit.sample.ui.notification

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import android.text.TextUtils
import androidx.core.app.NotificationManagerCompat
import com.github.kilnn.tool.widget.ktx.clickTrigger
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.topstep.wearkit.apis.ability.base.WKNotificationAbility
import com.topstep.wearkit.base.utils.notification.CommonAppPackage
import com.topstep.wearkit.base.utils.telephony.TelephonySmsUtil
import com.topstep.wearkit.sample.MyApplication
import com.topstep.wearkit.sample.databinding.ActivityNotificationBinding
import com.topstep.wearkit.sample.ui.base.BaseActivity
import com.topstep.wearkit.sample.utils.permission.PermissionHelper
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import timber.log.Timber

@Suppress("DEPRECATION")
class NotificationActivity : BaseActivity() {

    private val wearKit = MyApplication.wearKit
    private lateinit var viewBind: ActivityNotificationBinding

    private var mPhoneStateListener: MyPhoneStateListener? = null
    private var telephonyManager: TelephonyManager? = null

    private val mockApps = listOf(
        MockApp("QQ", CommonAppPackage.QQ),
        MockApp("WeChat", CommonAppPackage.WECHAT),
        MockApp("Facebook", CommonAppPackage.FACEBOOK),
        MockApp("X", CommonAppPackage.TWITTER),
        MockApp("LinkedIn", CommonAppPackage.LINKEDIN),
        MockApp("Instagram", CommonAppPackage.INSTAGRAM),
        MockApp("WhatsApp", CommonAppPackage.WHATS_APP),
        MockApp("LINE", CommonAppPackage.LINE),
        MockApp("Messenger", CommonAppPackage.FACEBOOK_MESSENGER),
        MockApp("KakaoTalk", CommonAppPackage.KAKAO_TALK),
        MockApp("Microsoft Teams", CommonAppPackage.MICROSOFT_TEAMS),
        MockApp("Telegram", CommonAppPackage.TELEGRAM),
        MockApp("Viber", CommonAppPackage.VIBER),
        MockApp("Snapchat", CommonAppPackage.SNAPCHAT),
        MockApp("Hike", CommonAppPackage.HIKE),
        MockApp("YouTube", CommonAppPackage.YOUTUBE),
        MockApp("Apple Music", CommonAppPackage.APPLE_MUSIC),
        MockApp("Zoom", CommonAppPackage.ZOOM),
        MockApp("TikTok", CommonAppPackage.TIKTOK),
        MockApp("SMS", CommonAppPackage.SMS),
        MockApp("Email", CommonAppPackage.EMAIL),
        MockApp("Gmail", CommonAppPackage.EMAIL_GMAIL),
        MockApp("Outlook", CommonAppPackage.EMAIL_OUTLOOK),
        MockApp("WhatsApp Business", CommonAppPackage.WHATS_APP_BUSINESS),
        MockApp("MyGP", CommonAppPackage.MY_GP),
        MockApp("Google Pay", CommonAppPackage.GOOGLE_PAY),
        MockApp("Amazon", CommonAppPackage.AMAZON),
        MockApp("Zalo", CommonAppPackage.ZALO),
        MockApp("DingTalk", CommonAppPackage.DING_TALK),
        MockApp("Lark", CommonAppPackage.LARK),
        MockApp("Skype", CommonAppPackage.SKYPE),
        MockApp("Pinterest", CommonAppPackage.PINTEREST),
        MockApp("Fastrack", CommonAppPackage.FASTRACK_SMART_WORLD),
        MockApp("Titan", CommonAppPackage.TITAN_SMART_WORLD),
    )

    private var selectedApp: MockApp = mockApps.first { it.packageName == CommonAppPackage.WECHAT }

    @SuppressLint("ObsoleteSdkInt", "CheckResult")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewBind = ActivityNotificationBinding.inflate(layoutInflater)
        setContentView(viewBind.root)
        supportActionBar?.title = "notification"
        updateSelectedAppUi()
        initEvent()
        wearKit.notificationAbility.observeTelephonyHangup().subscribe({
            var endCallResult = 0
            if (it.endCall) {
                endCallResult = TelephonySmsUtil.endCall(this)
            }
            var sendSmsResult = 0
            if (!TextUtils.isEmpty(it.number) && !TextUtils.isEmpty(it.sendSms)) {
                sendSmsResult = TelephonySmsUtil.sendSms(this, null, it.number!!, it.sendSms!!)
            }
            wearKit.notificationAbility.replayTelephonyHangup(getResult(endCallResult), getResult(sendSmsResult))
                .onErrorComplete().subscribe()
        }, {
            Timber.i(it)
        })
    }

    private fun initEvent() {
        viewBind.switchNotification.setOnCheckedChangeListener { buttonView, isChecked ->
            if (buttonView.isPressed) {
                if (NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)) {
                    PermissionHelper.requestTelephony(this) {
                        startService(Intent(this, MyNotificationListenerService::class.java))
                        mPhoneStateListener = MyPhoneStateListener()
                        telephonyManager = getSystemService(Service.TELEPHONY_SERVICE) as TelephonyManager
                        telephonyManager!!.listen(mPhoneStateListener, PhoneStateListener.LISTEN_CALL_STATE)
                    }
                } else {
                    try {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) {
                            startActivity(Intent("android.settings.NOTIFICATION_LISTENER_SETTINGS"))
                        } else {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                        viewBind.switchNotification.isChecked = false
                    } catch (e: Exception) {
                        Timber.w(e)
                    }
                }
            }
        }

        viewBind.btnSelectApp.clickTrigger {
            showSelectAppDialog()
        }
        viewBind.tvAppPackage.clickTrigger {
            showSelectAppDialog()
        }

        viewBind.btnSendAppNotification.clickTrigger {
            sendMockAppNotification()
        }
    }

    private fun showSelectAppDialog() {
        val names = mockApps.map { "${it.name} (${it.packageName})" }.toTypedArray()
        val checkedIndex = mockApps.indexOf(selectedApp).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("选择应用")
            .setSingleChoiceItems(names, checkedIndex) { dialog, which ->
                selectedApp = mockApps[which]
                updateSelectedAppUi()
                dialog.dismiss()
            }
            .show()
    }

    private fun updateSelectedAppUi() {
        viewBind.tvAppPackage.text = "${selectedApp.name} (${selectedApp.packageName})"
    }

    @SuppressLint("CheckResult")
    private fun sendMockAppNotification() {
        val title = viewBind.etTitle.text?.toString()?.trim().orEmpty()
        val content = viewBind.etContent.text?.toString()?.trim().orEmpty()
        if (title.isEmpty() && content.isEmpty()) {
            toast("请输入 title 或 content")
            return
        }
        wearKit.notificationAbility.sendAppNotification(
            packageName = selectedApp.packageName,
            title = title.ifEmpty { null },
            content = content.ifEmpty { null },
            tickerText = null,
        ).observeOn(AndroidSchedulers.mainThread())
            .subscribe({
                toast("发送成功: ${selectedApp.name}")
            }, {
                Timber.w(it)
                toast("发送失败: ${it.message}")
            })
    }

    private fun getResult(result: Int): WKNotificationAbility.ReplayResult {
        when (result) {
            0 -> return WKNotificationAbility.ReplayResult.SUCCESS
            1 -> return WKNotificationAbility.ReplayResult.FAIL_NO_PERMISSION
            255 -> return WKNotificationAbility.ReplayResult.FAIL_UNKNOWN
        }
        return WKNotificationAbility.ReplayResult.SUCCESS
    }

    override fun onDestroy() {
        super.onDestroy()
        if (telephonyManager != null) {
            telephonyManager!!.listen(mPhoneStateListener, PhoneStateListener.LISTEN_NONE)
        }
        stopService(Intent(this, MyNotificationListenerService::class.java))
    }

    private data class MockApp(
        val name: String,
        val packageName: String,
    )
}
