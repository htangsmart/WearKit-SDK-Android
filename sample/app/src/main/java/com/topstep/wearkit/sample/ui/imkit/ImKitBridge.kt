package com.topstep.wearkit.sample.ui.imkit

import android.app.Application
import android.content.Context
import com.topstep.wearkit.apis.WKWearKit
import io.reactivex.rxjava3.core.Completable

/**
 * Flavor-isolated IMKit bridge.
 *
 * `src/full` provides the complete IMKit integration; `src/lite` provides a no-op
 * implementation so the `lite` APK carries zero IMKit classes, native libs, assets, or services.
 */
interface ImKitBridge {
    fun init(application: Application, wearKit: WKWearKit)
    fun unbound(address: String?): Completable
    fun openDemo(context: Context)
}
