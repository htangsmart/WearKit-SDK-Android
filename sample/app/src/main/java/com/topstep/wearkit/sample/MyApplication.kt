package com.topstep.wearkit.sample

import androidx.multidex.MultiDexApplication
import com.github.kilnn.tool.system.SystemUtil
import com.polidea.rxandroidble3.RxBleClient
import com.topstep.flywear.sdk.apis.FwSDK
import com.topstep.wearkit.abmate.apis.AbMateSDK
import com.topstep.wearkit.apis.WKWearKit
import com.topstep.wearkit.prototb.apis.PbSDK
import com.topstep.wearkit.sample.data.PreferencesStorage
import com.topstep.wearkit.sample.location.SampleLocationProvider
import com.topstep.wearkit.sample.ui.ai.SpeechAiManager
import com.topstep.wearkit.sample.ui.imkit.SampleImKit
import com.topstep.wearkit.sample.ui.music.MyMediaController
import com.topstep.wearkit.sample.utils.log.AppLogger
import com.topstep.wearkit.sample.utils.log.MyCrashHandler

class MyApplication : MultiDexApplication() {

    companion object {
        @JvmStatic
        lateinit var instance: MyApplication

        @JvmStatic
        lateinit var rxBleClient: RxBleClient

        @JvmStatic
        lateinit var wearKit: WKWearKit

        @JvmStatic
        lateinit var myMediaController: MyMediaController

        fun isFlavorLite(): Boolean {
            return BuildConfig.FLAVOR.endsWith("lite")
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        initAllProcess()
        if (SystemUtil.getProcessName(this) == packageName) {
            initMainProcess()
        }
    }

    private fun initAllProcess() {
        AppLogger.init(this)
        MyCrashHandler()
    }

    private fun initMainProcess() {
        applySampleOnlyVendorTestFlags()

        rxBleClient = RxBleClient.create(this)
        PreferencesStorage.init(this)
        // Minimum WearKit setup. See wearKitInit.
        wearKit = wearKitInit(this, rxBleClient)

        // Optional IMKit setup (active in full flavor, no-op in lite flavor).
        SampleImKit.init(this, wearKit)

        // Optional. EPO / device-requested GPS before UI is ready. Not required for scan/connect.
        wearKit.locationMapAbility.setLocation(SampleLocationProvider(this))

        SpeechAiManager.init(this)
        myMediaController = MyMediaController(this, wearKit)
    }

    /**
     * Sample-only vendor test switches. Host apps must not copy this into production.
     */
    private fun applySampleOnlyVendorTestFlags() {
        PbSDK.COMPANY_ID_ALL = true
        AbMateSDK.BLE_CONNECTION = getConnectionMethod()
        PbSDK.BLE_CONNECTION = getConnectionMethod()
        FwSDK.BLE_CONNECTION = getConnectionMethod()
    }

}
