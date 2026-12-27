package com.esp32.lightcontrol

import android.app.Dialog
import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import com.esp32.lightcontrol.databinding.DialogSettingsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class SettingsDialogFragment : DialogFragment() {

    private var _binding: DialogSettingsBinding? = null
    private val binding get() = _binding!!

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val manager = (requireActivity().application as LightControlApp).espNetworkManager
        val current = manager.uiState.value.config

        _binding = DialogSettingsBinding.inflate(layoutInflater)
        populateFields(current)

        binding.btnResetDefaults.setOnClickListener {
            populateFields(EspConfig())
        }

        return MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_ESP32Dialog)
            .setTitle(R.string.settings_title)
            .setView(binding.root)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val updated = readConfigFromFields(current)
                manager.updateConfig(updated)
                Toast.makeText(requireContext(), R.string.settings_saved, Toast.LENGTH_SHORT).show()
            }
            .create()
    }

    private fun populateFields(config: EspConfig) {
        binding.etSsid.setText(config.ssid)
        binding.etPassword.setText(config.password)
        binding.etIpAddress.setText(config.ipAddress)
        binding.etPort.setText(config.port.toString())
        binding.etPollInterval.setText(config.pollIntervalSec.toString())
        binding.switchActiveLow.isChecked = config.activeLow
        binding.switchAutoConnect.isChecked = config.autoConnect
    }

    private fun readConfigFromFields(fallback: EspConfig): EspConfig {
        val ssid = binding.etSsid.text?.toString()?.trim().orEmpty()
            .ifBlank { fallback.ssid }
        val password = binding.etPassword.text?.toString().orEmpty()
        val ip = binding.etIpAddress.text?.toString()?.trim().orEmpty()
            .ifBlank { EspConfig.DEFAULT_IP }
        val port = binding.etPort.text?.toString()?.toIntOrNull()?.coerceIn(1, 65535)
            ?: EspConfig.DEFAULT_PORT
        val poll = binding.etPollInterval.text?.toString()?.toIntOrNull()?.coerceIn(2, 30)
            ?: EspConfig.DEFAULT_POLL_INTERVAL_SEC

        return EspConfig(
            ssid = ssid,
            password = password,
            ipAddress = ip,
            port = port,
            activeLow = binding.switchActiveLow.isChecked,
            autoConnect = binding.switchAutoConnect.isChecked,
            pollIntervalSec = poll
        )
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val TAG = "SettingsDialogFragment"
    }
}
