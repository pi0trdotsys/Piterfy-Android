package com.eddyizm.tempus.connect

import androidx.annotation.OptIn
import androidx.fragment.app.FragmentActivity
import androidx.media3.common.util.UnstableApi

object ConnectDevicePicker {
    private const val TAG = "piterfy_devices"

    /** Otwiera okno urządzeń (jedno naraz, też przy szybkim podwójnym stuknięciu). */
    @OptIn(UnstableApi::class)
    @JvmStatic fun show(activity: FragmentActivity) {
        val manager = activity.supportFragmentManager
        if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
        ConnectDeviceSheet().showNow(manager, TAG)
    }
}
