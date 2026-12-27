package com.esp32.lightcontrol

import android.app.Application

/**
 * Keeps [EspNetworkManager] alive at process scope so screen rotations or briefly switching
 * to another app (e.g. WhatsApp / browser on mobile data) does not drop the ESP32 Wi-Fi link.
 */
class LightControlApp : Application() {
    lateinit var espNetworkManager: EspNetworkManager
        private set

    override fun onCreate() {
        super.onCreate()
        espNetworkManager = EspNetworkManager(this)
    }
}
