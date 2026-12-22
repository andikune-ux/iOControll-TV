package io.konnecttv.adb

import android.annotation.SuppressLint
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.annotation.RequiresApi
import java.util.concurrent.Executor

/**
 * Isolates Android 14's NSD callback type from the legacy discovery path.
 * This class is instantiated only when the platform/extension exposes the API.
 */
@SuppressLint("NewApi")
@RequiresApi(34)
internal class Api34NsdServiceInfoCallback(
    private val manager: NsdManager,
    private val serviceInfo: NsdServiceInfo,
    private val executor: Executor,
    onUpdated: (NsdServiceInfo) -> Unit
) {
    private val callback = object : NsdManager.ServiceInfoCallback {
        override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
            onUpdated(serviceInfo)
        }

        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
        override fun onServiceLost() = Unit
        override fun onServiceInfoCallbackUnregistered() = Unit
    }

    fun register() {
        manager.registerServiceInfoCallback(serviceInfo, executor, callback)
    }

    fun unregister() {
        manager.unregisterServiceInfoCallback(callback)
    }
}
