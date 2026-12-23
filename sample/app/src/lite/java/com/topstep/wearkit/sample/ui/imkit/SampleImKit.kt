package com.topstep.wearkit.sample.ui.imkit

import android.app.Application
import android.content.Context
import android.widget.Toast
import com.topstep.wearkit.apis.WKWearKit
import io.reactivex.rxjava3.core.Completable

object SampleImKit : ImKitBridge {

    override fun init(application: Application, wearKit: WKWearKit) = Unit

    override fun unbound(address: String?): Completable = Completable.complete()

    override fun openDemo(context: Context) {
        Toast.makeText(context, "Please use full build version!", Toast.LENGTH_SHORT).show()
    }
}
