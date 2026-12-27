package com.esp32.lightcontrol

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.esp32.lightcontrol.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var networkManager: EspNetworkManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemBarInsets()

        networkManager = (application as LightControlApp).espNetworkManager

        bindListeners()
        observeState()
    }

    override fun onStart() {
        super.onStart()
        networkManager.onUiStarted()
    }

    override fun onStop() {
        networkManager.onUiStopped()
        super.onStop()
    }

    private fun applySystemBarInsets() {
        val baseTop = binding.rootContainer.paddingTop
        val baseBottom = binding.rootContainer.paddingBottom
        val baseStart = binding.rootContainer.paddingStart
        val baseEnd = binding.rootContainer.paddingEnd

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootScroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.rootContainer.updatePadding(
                left = baseStart + bars.left,
                top = baseTop + bars.top,
                right = baseEnd + bars.right,
                bottom = baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun bindListeners() {
        binding.btnTurnOn.setOnClickListener { view ->
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            sendLightCommand(turnOn = true)
        }

        binding.btnTurnOff.setOnClickListener { view ->
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            sendLightCommand(turnOn = false)
        }

        binding.btnBulbToggle.setOnClickListener { view ->
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val state = networkManager.uiState.value
            if (!state.isEspConnected) {
                networkManager.connectToEsp()
                return@setOnClickListener
            }
            if (state.isBusySending) return@setOnClickListener
            networkManager.toggleLight { ok, message ->
                if (!ok) {
                    runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
                }
            }
        }

        binding.btnConnectToggle.setOnClickListener { view ->
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val state = networkManager.uiState.value
            when (state.connectionStatus) {
                EspConnectionStatus.CONNECTED,
                EspConnectionStatus.CONNECTING_WIFI -> networkManager.disconnectFromEsp()
                EspConnectionStatus.DISCONNECTED,
                EspConnectionStatus.SEARCHING -> networkManager.connectToEsp()
            }
        }

        binding.btnRefresh.setOnClickListener { view ->
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            networkManager.refreshNow()
        }

        binding.btnSettings.setOnClickListener {
            SettingsDialogFragment().show(supportFragmentManager, SettingsDialogFragment.TAG)
        }

        binding.btnWifiSettings.setOnClickListener {
            runCatching {
                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            }
        }
    }

    private fun sendLightCommand(turnOn: Boolean) {
        val state = networkManager.uiState.value
        if (state.isBusySending) return

        networkManager.setLight(turnOn) { ok, message ->
            runOnUiThread {
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                if (!ok && !networkManager.uiState.value.isEspConnected) {
                    binding.btnWifiSettings.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                networkManager.uiState.collect { state ->
                    renderState(state)
                }
            }
        }
    }

    private fun renderState(state: EspUiState) {
        // ESP32 status pill
        when (state.connectionStatus) {
            EspConnectionStatus.CONNECTED -> {
                binding.dotEspStatus.setBackgroundResource(R.drawable.bg_status_dot_online)
                binding.tvEspStatusPill.setText(R.string.esp_connected)
            }
            EspConnectionStatus.SEARCHING,
            EspConnectionStatus.CONNECTING_WIFI -> {
                binding.dotEspStatus.setBackgroundResource(R.drawable.bg_status_dot_pending)
                binding.tvEspStatusPill.setText(R.string.esp_connecting)
            }
            EspConnectionStatus.DISCONNECTED -> {
                binding.dotEspStatus.setBackgroundResource(R.drawable.bg_status_dot_offline)
                binding.tvEspStatusPill.setText(R.string.esp_disconnected)
            }
        }

        // Internet status pill
        when (state.internetType) {
            InternetType.MOBILE_DATA -> {
                binding.dotInternetStatus.setBackgroundResource(R.drawable.bg_status_dot_online)
                binding.tvInternetStatusPill.setText(R.string.internet_mobile)
            }
            InternetType.WIFI -> {
                binding.dotInternetStatus.setBackgroundResource(R.drawable.bg_status_dot_online)
                binding.tvInternetStatusPill.setText(R.string.internet_wifi)
            }
            InternetType.OTHER -> {
                binding.dotInternetStatus.setBackgroundResource(R.drawable.bg_status_dot_online)
                binding.tvInternetStatusPill.setText(R.string.internet_other)
            }
            InternetType.NONE -> {
                binding.dotInternetStatus.setBackgroundResource(R.drawable.bg_status_dot_offline)
                binding.tvInternetStatusPill.setText(R.string.internet_none)
            }
        }

        // Big bulb indicator
        binding.progressBusy.visibility = if (state.isBusySending) View.VISIBLE else View.GONE
        binding.ivBulbIcon.visibility = if (state.isBusySending) View.INVISIBLE else View.VISIBLE

        when (state.lightState) {
            LightState.ON -> {
                binding.btnBulbToggle.setBackgroundResource(R.drawable.bg_bulb_ring_on)
                ImageViewCompat.setImageTintList(
                    binding.ivBulbIcon,
                    ContextCompat.getColorStateList(this, R.color.accent_on)
                )
                binding.tvLightState.setText(R.string.light_on)
                binding.tvLightState.setTextColor(ContextCompat.getColor(this, R.color.accent_on))
                binding.tvLightDetail.setText(R.string.detail_on)
            }
            LightState.OFF -> {
                binding.btnBulbToggle.setBackgroundResource(R.drawable.bg_bulb_ring_off)
                ImageViewCompat.setImageTintList(
                    binding.ivBulbIcon,
                    ContextCompat.getColorStateList(this, R.color.accent_off)
                )
                binding.tvLightState.setText(R.string.light_off)
                binding.tvLightState.setTextColor(ContextCompat.getColor(this, R.color.accent_off))
                binding.tvLightDetail.setText(R.string.detail_off)
            }
            LightState.UNKNOWN -> {
                binding.btnBulbToggle.setBackgroundResource(R.drawable.bg_bulb_ring_unknown)
                ImageViewCompat.setImageTintList(
                    binding.ivBulbIcon,
                    ContextCompat.getColorStateList(this, R.color.fg_subtle)
                )
                binding.tvLightState.setText(R.string.light_unknown)
                binding.tvLightState.setTextColor(ContextCompat.getColor(this, R.color.fg_primary))
                binding.tvLightDetail.setText(R.string.detail_unknown)
            }
        }

        binding.tvConnectionMessage.text = state.statusMessage

        // Error banner
        if (!state.errorMessage.isNullOrBlank()) {
            binding.tvErrorBanner.text = state.errorMessage
            binding.tvErrorBanner.visibility = View.VISIBLE
        } else {
            binding.tvErrorBanner.visibility = View.GONE
        }

        // Control button visual enablement
        val controlsEnabled = state.isEspConnected && !state.isBusySending
        binding.btnTurnOn.isEnabled = !state.isBusySending
        binding.btnTurnOff.isEnabled = !state.isBusySending
        binding.btnTurnOn.alpha = when {
            !controlsEnabled -> 0.48f
            state.lightState == LightState.ON -> 0.72f
            else -> 1f
        }
        binding.btnTurnOff.alpha = when {
            !controlsEnabled -> 0.48f
            state.lightState == LightState.OFF -> 0.72f
            else -> 1f
        }

        // Connect / Disconnect button
        when (state.connectionStatus) {
            EspConnectionStatus.CONNECTED,
            EspConnectionStatus.CONNECTING_WIFI -> {
                binding.btnConnectToggle.setText(R.string.btn_disconnect)
                binding.btnConnectToggle.setTextColor(ContextCompat.getColor(this, R.color.fg_muted))
                binding.btnConnectToggle.iconTint =
                    ContextCompat.getColorStateList(this, R.color.fg_muted)
            }
            EspConnectionStatus.DISCONNECTED,
            EspConnectionStatus.SEARCHING -> {
                binding.btnConnectToggle.setText(R.string.btn_connect)
                binding.btnConnectToggle.setTextColor(ContextCompat.getColor(this, R.color.accent_on))
                binding.btnConnectToggle.iconTint =
                    ContextCompat.getColorStateList(this, R.color.accent_on)
            }
        }

        binding.btnWifiSettings.visibility =
            if (state.requiresManualWifiSettings || !state.isEspConnected) View.VISIBLE else View.GONE

        // Device info tiles
        binding.tvInfoSsid.text = state.config.ssid
        binding.tvInfoIp.text = if (state.config.port == 80) {
            state.config.cleanIp
        } else {
            "${state.config.cleanIp}:${state.config.port}"
        }
    }
}
