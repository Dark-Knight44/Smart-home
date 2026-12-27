package com.esp32.lightcontrol

import android.content.Context
import android.content.SharedPreferences

/**
 * Persistent connection configuration matching src/main.cpp defaults.
 */
data class EspConfig(
    val ssid: String = DEFAULT_SSID,
    val password: String = DEFAULT_PASSWORD,
    val ipAddress: String = DEFAULT_IP,
    val port: Int = DEFAULT_PORT,
    val activeLow: Boolean = false,
    val autoConnect: Boolean = true,
    val pollIntervalSec: Int = DEFAULT_POLL_INTERVAL_SEC
) {
    val baseUrl: String
        get() {
            val cleanHost = ipAddress.trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .trimEnd('/')
            return if (port == 80) "http://$cleanHost" else "http://$cleanHost:$port"
        }

    val cleanIp: String
        get() = ipAddress.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .trimEnd('/')
            .substringBefore(':')

    fun toEndpoint(turnLightOn: Boolean): String {
        val sendHigh = if (activeLow) !turnLightOn else turnLightOn
        return if (sendHigh) "/on" else "/off"
    }

    fun rawResponseToLightState(raw: String): LightState {
        return when (raw.trim().uppercase()) {
            "ON" -> if (activeLow) LightState.OFF else LightState.ON
            "OFF" -> if (activeLow) LightState.ON else LightState.OFF
            else -> LightState.UNKNOWN
        }
    }

    companion object {
        const val DEFAULT_SSID = "ESP32_AP"
        const val DEFAULT_PASSWORD = "@khil67!"
        const val DEFAULT_IP = "192.168.4.1"
        const val DEFAULT_PORT = 80
        const val DEFAULT_POLL_INTERVAL_SEC = 3

        private const val PREFS_NAME = "esp32_light_prefs"
        private const val KEY_SSID = "ssid"
        private const val KEY_PASSWORD = "password"
        private const val KEY_IP = "ip_address"
        private const val KEY_PORT = "port"
        private const val KEY_ACTIVE_LOW = "active_low"
        private const val KEY_AUTO_CONNECT = "auto_connect"
        private const val KEY_POLL_INTERVAL = "poll_interval_sec"

        private fun prefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun load(context: Context): EspConfig {
            val p = prefs(context)
            return EspConfig(
                ssid = p.getString(KEY_SSID, DEFAULT_SSID)?.ifBlank { DEFAULT_SSID } ?: DEFAULT_SSID,
                password = p.getString(KEY_PASSWORD, DEFAULT_PASSWORD) ?: DEFAULT_PASSWORD,
                ipAddress = p.getString(KEY_IP, DEFAULT_IP)?.ifBlank { DEFAULT_IP } ?: DEFAULT_IP,
                port = p.getInt(KEY_PORT, DEFAULT_PORT).coerceIn(1, 65535),
                activeLow = p.getBoolean(KEY_ACTIVE_LOW, false),
                autoConnect = p.getBoolean(KEY_AUTO_CONNECT, true),
                pollIntervalSec = p.getInt(KEY_POLL_INTERVAL, DEFAULT_POLL_INTERVAL_SEC).coerceIn(2, 30)
            )
        }

        fun save(context: Context, config: EspConfig) {
            prefs(context).edit()
                .putString(KEY_SSID, config.ssid.trim().ifBlank { DEFAULT_SSID })
                .putString(KEY_PASSWORD, config.password)
                .putString(KEY_IP, config.cleanIp.ifBlank { DEFAULT_IP })
                .putInt(KEY_PORT, config.port.coerceIn(1, 65535))
                .putBoolean(KEY_ACTIVE_LOW, config.activeLow)
                .putBoolean(KEY_AUTO_CONNECT, config.autoConnect)
                .putInt(KEY_POLL_INTERVAL, config.pollIntervalSec.coerceIn(2, 30))
                .apply()
        }
    }
}

enum class LightState {
    ON,
    OFF,
    UNKNOWN
}

enum class EspConnectionStatus {
    DISCONNECTED,
    SEARCHING,
    CONNECTING_WIFI,
    CONNECTED
}

enum class InternetType {
    NONE,
    MOBILE_DATA,
    WIFI,
    OTHER
}
