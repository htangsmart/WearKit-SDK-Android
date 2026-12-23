package com.topstep.wearkit.sample.ui.imkit

import android.app.Application
import android.content.Context
import com.topstep.wearkit.apis.WKWearKit
import io.reactivex.rxjava3.core.Completable

object SampleImKit : ImKitBridge {

    override fun init(application: Application, wearKit: WKWearKit) {
        SampleImKitManager.init(application, wearKit)
    }

    override fun unbound(address: String?): Completable {
        return SampleImKitManager.unbound(address)
    }

    override fun openDemo(context: Context) {
        ImKitDemoActivity.start(context)
    }
}
