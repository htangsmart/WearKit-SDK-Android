package com.topstep.wearkit.sample

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit


fun Context.getAppStorage(): SharedPreferences {
    return getSharedPreferences("wearkit_sample", Context.MODE_PRIVATE)
}

/**
 * Get connection method.
 * Stored as int: 0=default(null), 1=BLE(true), 2=SPP(false)
 */
fun Context.getConnectionMethod(): Boolean? {
    return when (getAppStorage().getInt(KEY_CONNECTION_METHOD, 0)) {
        1 -> true
        2 -> false
        else -> null
    }
}

/**
 * Set connection method.
 * null=default, true=BLE, false=SPP
 */
fun Context.setConnectionMethod(method: Boolean?) {
    val value = when (method) {
        true -> 1
        false -> 2
        null -> 0
    }
    getAppStorage().edit {
        // Drop legacy boolean key to avoid ClassCastException if mixed types share the old name.
        remove("connection_method")
        putInt(KEY_CONNECTION_METHOD, value)
    }
}

fun Context.getSkipAuth(): Boolean {
    return getAppStorage().getBoolean("skip_auth", false)
}

fun Context.setSkipAuth(value: Boolean) {
    return getAppStorage().edit {
        putBoolean("skip_auth", value)
    }
}

private const val KEY_CONNECTION_METHOD = "connection_method_int"
