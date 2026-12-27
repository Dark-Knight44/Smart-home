package com.esp32.lightcontrol

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.Inet4Address
import java.util.Collections

data class EspUiState(
    val config: EspConfig = EspConfig(),
    val connectionStatus: EspConnectionStatus = EspConnectionStatus.DISCONNECTED,
    val lightState: LightState = LightState.UNKNOWN,
    val rawEspResponse: String? = null,
    val internetType: InternetType = InternetType.NONE,
    val connectedViaSpecifier: Boolean = false,
    val isBusySending: Boolean = false,
    val lastUpdatedAtMs: Long = 0L,
    val statusMessage: String = "Ready to connect",
    val errorMessage: String? = null,
    val requiresManualWifiSettings: Boolean = false
) {
    val isEspConnected: Boolean
        get() = connectionStatus == EspConnectionStatus.CONNECTED

    val hasInternet: Boolean
        get() = internetType != InternetType.NONE
}

/**
 * Dual-network manager that lets the phone stay connected to mobile data (internet)
 * while routing only ESP32 HTTP traffic directly over the ESP32_AP Wi-Fi network.
 *
 * Strategy 1 (passive, no prompt): Detects any already-connected Wi-Fi network—even when
 * Android marks it "no internet" and keeps cellular as the default route—and verifies
 * reachability by calling GET http://<ip>/state directly over that [Network].
 *
 * Strategy 2 (active, Android 10+): Requests a dedicated peer-to-peer Wi-Fi connection to
 * ESP32_AP via [WifiNetworkSpecifier] without disconnecting cellular internet.
 */
class EspNetworkManager(private val appContext: Context) {

    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requestMutex = Mutex()

    private val discoveredWifiNetworks: MutableSet<Network> =
        Collections.synchronizedSet(linkedSetOf())

    @Volatile
    private var passiveEspNetwork: Network? = null

    @Volatile
    private var specifierNetwork: Network? = null

    private var specifierCallback: ConnectivityManager.NetworkCallback? = null
    private var passiveCallbacksRegistered = false
    private var pollJob: Job? = null
    private var connectAttemptJob: Job? = null
    private var uiSubscribers = 0

    private val _uiState = MutableStateFlow(EspUiState(config = EspConfig.load(appContext)))
    val uiState: StateFlow<EspUiState> = _uiState.asStateFlow()

    private val passiveWifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            discoveredWifiNetworks.add(network)
            if (passiveEspNetwork == null && specifierNetwork == null) {
                scope.launch {
                    probeExistingWifiNetworks(showSearchingState = false)
                }
            }
        }

        override fun onLost(network: Network) {
            discoveredWifiNetworks.remove(network)
            if (passiveEspNetwork == network) {
                passiveEspNetwork = null
                if (specifierNetwork == null) {
                    updateDisconnected("Disconnected from ESP32 Wi-Fi")
                }
            }
        }
    }

    private val internetCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshInternetStatus()
        override fun onLost(network: Network) = refreshInternetStatus()
        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) = refreshInternetStatus()
    }

    init {
        seedExistingWifiNetworks()
        registerPassiveCallbacks()
        refreshInternetStatus()
    }

    fun onUiStarted() {
        uiSubscribers += 1
        refreshInternetStatus()
        startPolling()
        scope.launch {
            val found = probeExistingWifiNetworks(showSearchingState = activeEspNetwork() == null)
            if (!found && uiState.value.config.autoConnect && specifierNetwork == null) {
                // Only auto-check silently on launch; explicit WifiNetworkSpecifier prompt
                // is triggered when the user taps Connect or if they haven't connected yet.
                _uiState.update {
                    if (it.connectionStatus == EspConnectionStatus.SEARCHING) {
                        it.copy(
                            connectionStatus = EspConnectionStatus.DISCONNECTED,
                            statusMessage = "Tap Connect to join ${it.config.ssid} (keeps internet ON)"
                        )
                    } else it
                }
            }
        }
    }

    fun onUiStopped() {
        uiSubscribers = (uiSubscribers - 1).coerceAtLeast(0)
        if (uiSubscribers == 0) {
            stopPolling()
        }
    }

    fun updateConfig(newConfig: EspConfig) {
        val oldConfig = _uiState.value.config
        EspConfig.save(appContext, newConfig)
        _uiState.update { it.copy(config = newConfig, errorMessage = null) }

        val credentialsChanged = oldConfig.ssid != newConfig.ssid ||
            oldConfig.password != newConfig.password
        val endpointChanged = oldConfig.ipAddress != newConfig.ipAddress ||
            oldConfig.port != newConfig.port

        if (credentialsChanged && specifierCallback != null) {
            disconnectFromEsp()
        } else if (endpointChanged) {
            passiveEspNetwork = null
            scope.launch {
                val network = activeEspNetwork()
                if (network != null) {
                    refreshStateInternal(network)
                } else {
                    probeExistingWifiNetworks(showSearchingState = true)
                }
            }
        } else if (oldConfig.activeLow != newConfig.activeLow) {
            // Re-interpret last raw response immediately without waiting for next poll.
            _uiState.update { current ->
                val raw = current.rawEspResponse
                current.copy(
                    lightState = if (raw != null) newConfig.rawResponseToLightState(raw) else current.lightState
                )
            }
            LightWidgetProvider.notifyStateChanged(appContext)
        }

        if (uiSubscribers > 0) {
            startPolling()
        }
    }

    /**
     * Tries already-connected Wi-Fi networks first (zero popup).
     * If ESP32 is still unreachable on Android 10+, requests a dedicated
     * [WifiNetworkSpecifier] link that keeps cellular internet active.
     */
    fun connectToEsp() {
        connectAttemptJob?.cancel()
        connectAttemptJob = scope.launch {
            _uiState.update {
                it.copy(
                    connectionStatus = EspConnectionStatus.SEARCHING,
                    errorMessage = null,
                    requiresManualWifiSettings = false,
                    statusMessage = "Looking for ${it.config.ssid}..."
                )
            }

            if (probeExistingWifiNetworks(showSearchingState = false)) {
                return@launch
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                requestEspWifiWithSpecifier(_uiState.value.config)
            } else {
                _uiState.update {
                    it.copy(
                        connectionStatus = EspConnectionStatus.DISCONNECTED,
                        requiresManualWifiSettings = true,
                        statusMessage = "Connect to ${_uiState.value.config.ssid} in Wi-Fi settings",
                        errorMessage = "Android 9 and lower require connecting to ${it.config.ssid} once in Wi-Fi settings. Mobile data will stay active."
                    )
                }
            }
        }
    }

    fun disconnectFromEsp() {
        connectAttemptJob?.cancel()
        releaseSpecifierCallback()
        specifierNetwork = null
        passiveEspNetwork = null
        updateDisconnected("Disconnected from ESP32")
    }

    fun refreshNow() {
        refreshInternetStatus()
        scope.launch {
            val network = activeEspNetwork()
            if (network != null) {
                val ok = refreshStateInternal(network)
                if (!ok) {
                    probeExistingWifiNetworks(showSearchingState = false)
                }
            } else {
                probeExistingWifiNetworks(showSearchingState = true)
            }
        }
    }

    fun setLight(turnOn: Boolean, onComplete: ((Boolean, String) -> Unit)? = null) {
        scope.launch {
            val network = ensureReachableNetwork()
            if (network == null) {
                val msg = "Not connected to ${_uiState.value.config.ssid}. Tap Connect first."
                _uiState.update { it.copy(errorMessage = msg) }
                onComplete?.invoke(false, msg)
                return@launch
            }

            val config = _uiState.value.config
            val endpoint = config.toEndpoint(turnOn)
            val label = if (turnOn) "ON" else "OFF"

            _uiState.update { it.copy(isBusySending = true, errorMessage = null) }

            val result = requestMutex.withLock {
                EspHttpClient.get(network, "${config.baseUrl}$endpoint")
            }

            when (result) {
                is EspHttpClient.HttpResult.Success -> {
                    val newState = config.rawResponseToLightState(result.body)
                    _uiState.update {
                        it.copy(
                            isBusySending = false,
                            connectionStatus = EspConnectionStatus.CONNECTED,
                            lightState = if (newState != LightState.UNKNOWN) newState else if (turnOn) LightState.ON else LightState.OFF,
                            rawEspResponse = result.body,
                            lastUpdatedAtMs = System.currentTimeMillis(),
                            statusMessage = "Light turned $label",
                            errorMessage = null
                        )
                    }
                    LightWidgetProvider.notifyStateChanged(appContext)
                    onComplete?.invoke(true, "Light turned $label")
                }

                is EspHttpClient.HttpResult.Failure -> {
                    val msg = "Failed to turn $label: ${result.message}"
                    _uiState.update {
                        it.copy(
                            isBusySending = false,
                            errorMessage = msg,
                            statusMessage = "Command failed"
                        )
                    }
                    // Verify whether the ESP32 dropped off.
                    refreshStateInternal(network)
                    onComplete?.invoke(false, msg)
                }
            }
        }
    }

    fun toggleLight(onComplete: ((Boolean, String) -> Unit)? = null) {
        val current = _uiState.value.lightState
        val targetOn = when (current) {
            LightState.ON -> false
            LightState.OFF -> true
            LightState.UNKNOWN -> true
        }
        setLight(targetOn, onComplete)
    }

    /**
     * Synchronous helper for [LightWidgetProvider] running inside goAsync().
     */
    fun performWidgetActionBlocking(action: WidgetAction): Pair<Boolean, String> {
        val config = _uiState.value.config
        val network = activeEspNetwork() ?: findReachableExistingNetworkSync(config)
        if (network == null) {
            updateDisconnected("Open app to connect to ${config.ssid}")
            return false to "Open app to connect"
        }

        val endpoint = when (action) {
            WidgetAction.TURN_ON -> config.toEndpoint(true)
            WidgetAction.TURN_OFF -> config.toEndpoint(false)
            WidgetAction.REFRESH -> "/state"
        }

        val result = EspHttpClient.get(network, "${config.baseUrl}$endpoint")
        return when (result) {
            is EspHttpClient.HttpResult.Success -> {
                val parsed = config.rawResponseToLightState(result.body)
                passiveEspNetwork = passiveEspNetwork ?: network
                _uiState.update {
                    it.copy(
                        connectionStatus = EspConnectionStatus.CONNECTED,
                        lightState = parsed,
                        rawEspResponse = result.body,
                        lastUpdatedAtMs = System.currentTimeMillis(),
                        statusMessage = "Connected to ${config.ssid}",
                        errorMessage = null
                    )
                }
                true to when (parsed) {
                    LightState.ON -> "Light is ON"
                    LightState.OFF -> "Light is OFF"
                    LightState.UNKNOWN -> "Updated"
                }
            }

            is EspHttpClient.HttpResult.Failure -> {
                false to "ESP32 unreachable"
            }
        }
    }

    enum class WidgetAction {
        TURN_ON,
        TURN_OFF,
        REFRESH
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun activeEspNetwork(): Network? = specifierNetwork ?: passiveEspNetwork

    private suspend fun ensureReachableNetwork(): Network? {
        activeEspNetwork()?.let { return it }
        return if (probeExistingWifiNetworks(showSearchingState = false)) {
            activeEspNetwork()
        } else {
            null
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                val intervalMs = _uiState.value.config.pollIntervalSec.coerceIn(2, 30) * 1000L
                val network = activeEspNetwork()
                if (network != null && !_uiState.value.isBusySending) {
                    refreshStateInternal(network)
                }
                delay(intervalMs)
            }
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private suspend fun probeExistingWifiNetworks(showSearchingState: Boolean): Boolean {
        val config = _uiState.value.config
        if (showSearchingState) {
            _uiState.update {
                it.copy(
                    connectionStatus = EspConnectionStatus.SEARCHING,
                    statusMessage = "Checking Wi-Fi for ${config.cleanIp}..."
                )
            }
        }

        val candidates = sortedWifiCandidates(config)
        for (network in candidates) {
            val result = requestMutex.withLock {
                EspHttpClient.get(
                    network = network,
                    urlString = "${config.baseUrl}/state",
                    connectTimeoutMs = 1500,
                    readTimeoutMs = 1500
                )
            }
            if (result is EspHttpClient.HttpResult.Success) {
                val state = config.rawResponseToLightState(result.body)
                if (state != LightState.UNKNOWN) {
                    passiveEspNetwork = network
                    _uiState.update {
                        it.copy(
                            connectionStatus = EspConnectionStatus.CONNECTED,
                            lightState = state,
                            rawEspResponse = result.body,
                            connectedViaSpecifier = (specifierNetwork == network),
                            lastUpdatedAtMs = System.currentTimeMillis(),
                            statusMessage = "Connected to ${config.ssid}",
                            errorMessage = null
                        )
                    }
                    LightWidgetProvider.notifyStateChanged(appContext)
                    return true
                }
            }
        }

        if (showSearchingState && specifierNetwork == null) {
            updateDisconnected("Not connected to ${config.ssid}")
        }
        return false
    }

    private fun findReachableExistingNetworkSync(config: EspConfig): Network? {
        seedExistingWifiNetworks()
        val candidates = sortedWifiCandidates(config)
        for (network in candidates) {
            val result = EspHttpClient.get(
                network = network,
                urlString = "${config.baseUrl}/state",
                connectTimeoutMs = 1500,
                readTimeoutMs = 1500
            )
            if (result is EspHttpClient.HttpResult.Success) {
                val state = config.rawResponseToLightState(result.body)
                if (state != LightState.UNKNOWN) {
                    return network
                }
            }
        }
        return null
    }

    private suspend fun refreshStateInternal(network: Network): Boolean {
        val config = _uiState.value.config
        val result = requestMutex.withLock {
            EspHttpClient.get(network, "${config.baseUrl}/state")
        }

        return when (result) {
            is EspHttpClient.HttpResult.Success -> {
                val parsed = config.rawResponseToLightState(result.body)
                val previous = _uiState.value
                _uiState.update {
                    it.copy(
                        connectionStatus = EspConnectionStatus.CONNECTED,
                        lightState = parsed,
                        rawEspResponse = result.body,
                        connectedViaSpecifier = (specifierNetwork == network),
                        lastUpdatedAtMs = System.currentTimeMillis(),
                        statusMessage = "Connected to ${config.ssid}",
                        errorMessage = null
                    )
                }
                if (previous.lightState != parsed || previous.connectionStatus != EspConnectionStatus.CONNECTED) {
                    LightWidgetProvider.notifyStateChanged(appContext)
                }
                true
            }

            is EspHttpClient.HttpResult.Failure -> {
                if (passiveEspNetwork == network) {
                    passiveEspNetwork = null
                }
                if (specifierNetwork == null) {
                    updateDisconnected("Lost connection to ${config.ssid}")
                }
                false
            }
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun requestEspWifiWithSpecifier(config: EspConfig) {
        releaseSpecifierCallback()

        val specifierBuilder = WifiNetworkSpecifier.Builder()
            .setSsid(config.ssid)

        if (config.password.isNotEmpty()) {
            specifierBuilder.setWpa2Passphrase(config.password)
        }

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            // Crucial: tells Android this Wi-Fi has no internet, so mobile data stays active!
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifierBuilder.build())
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                specifierNetwork = network
                discoveredWifiNetworks.add(network)
                _uiState.update {
                    it.copy(
                        connectionStatus = EspConnectionStatus.CONNECTING_WIFI,
                        connectedViaSpecifier = true,
                        statusMessage = "Joined ${config.ssid}. Reaching ${config.cleanIp}...",
                        errorMessage = null
                    )
                }
                scope.launch {
                    // Android may invoke onAvailable slightly before DHCP settles.
                    val backoffMs = listOf(350L, 650L, 1000L, 1500L)
                    var reached = false
                    for (delayMs in backoffMs) {
                        delay(delayMs)
                        if (refreshStateInternal(network)) {
                            reached = true
                            break
                        }
                    }
                    if (!reached && specifierNetwork == network) {
                        _uiState.update {
                            it.copy(
                                connectionStatus = EspConnectionStatus.CONNECTING_WIFI,
                                statusMessage = "Joined ${config.ssid}, waiting for ${config.cleanIp}",
                                errorMessage = "Wi-Fi connected, but http://${config.cleanIp}/state did not reply yet. Check IP in Settings."
                            )
                        }
                    }
                }
            }

            override fun onUnavailable() {
                specifierCallback = null
                specifierNetwork = null
                _uiState.update {
                    it.copy(
                        connectionStatus = EspConnectionStatus.DISCONNECTED,
                        connectedViaSpecifier = false,
                        statusMessage = "Connection cancelled or unavailable",
                        errorMessage = "Could not connect to ${config.ssid}. Make sure the ESP32 is powered on and tap Connect again."
                    )
                }
                LightWidgetProvider.notifyStateChanged(appContext)
            }

            override fun onLost(network: Network) {
                discoveredWifiNetworks.remove(network)
                if (specifierNetwork == network) {
                    specifierNetwork = null
                    updateDisconnected("Lost connection to ${config.ssid}")
                }
            }
        }

        specifierCallback = callback
        _uiState.update {
            it.copy(
                connectionStatus = EspConnectionStatus.CONNECTING_WIFI,
                statusMessage = "Approve ${config.ssid} connection prompt...",
                errorMessage = null
            )
        }

        try {
            connectivityManager.requestNetwork(request, callback)
        } catch (e: Exception) {
            specifierCallback = null
            _uiState.update {
                it.copy(
                    connectionStatus = EspConnectionStatus.DISCONNECTED,
                    statusMessage = "Could not start Wi-Fi request",
                    errorMessage = e.localizedMessage ?: "Failed to request ESP32 Wi-Fi"
                )
            }
        }
    }

    private fun releaseSpecifierCallback() {
        val cb = specifierCallback ?: return
        specifierCallback = null
        runCatching {
            connectivityManager.unregisterNetworkCallback(cb)
        }
    }

    private fun registerPassiveCallbacks() {
        if (passiveCallbacksRegistered) return
        passiveCallbacksRegistered = true

        val wifiRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            // Do NOT require NET_CAPABILITY_INTERNET so ESP32_AP is discovered even offline.
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val internetRequest = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()

        runCatching { connectivityManager.registerNetworkCallback(wifiRequest, passiveWifiCallback) }
        runCatching { connectivityManager.registerNetworkCallback(internetRequest, internetCallback) }
    }

    @Suppress("DEPRECATION")
    private fun seedExistingWifiNetworks() {
        runCatching {
            connectivityManager.allNetworks.forEach { network ->
                val caps = connectivityManager.getNetworkCapabilities(network)
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                    discoveredWifiNetworks.add(network)
                }
            }
        }
    }

    private fun sortedWifiCandidates(config: EspConfig): List<Network> {
        seedExistingWifiNetworks()
        val snapshot = synchronized(discoveredWifiNetworks) {
            discoveredWifiNetworks.toList()
        }
        val targetPrefix = subnetPrefix(config.cleanIp)
        return snapshot.distinct().sortedByDescending { network ->
            var score = 0
            if (network == specifierNetwork) score += 100
            if (network == passiveEspNetwork) score += 50
            val linkProps = runCatching { connectivityManager.getLinkProperties(network) }.getOrNull()
            if (linkProps != null && targetPrefix != null) {
                val matchesAddress = linkProps.linkAddresses.any { linkAddr ->
                    val addr = linkAddr.address
                    addr is Inet4Address && addr.hostAddress?.startsWith(targetPrefix) == true
                }
                val matchesRoute = linkProps.routes.any { route ->
                    route.gateway is Inet4Address &&
                        route.gateway?.hostAddress?.startsWith(targetPrefix) == true
                }
                if (matchesAddress || matchesRoute) score += 25
            }
            score
        }
    }

    private fun subnetPrefix(ip: String): String? {
        val parts = ip.split('.')
        return if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
            "${parts[0]}.${parts[1]}.${parts[2]}."
        } else null
    }

    private fun refreshInternetStatus() {
        val activeNetwork = connectivityManager.activeNetwork
        val caps = activeNetwork?.let { connectivityManager.getNetworkCapabilities(it) }
        val validated = caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

        val internetType = when {
            !validated -> checkFallbackCellularInternet()
            caps!!.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> InternetType.MOBILE_DATA
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> InternetType.WIFI
            else -> InternetType.OTHER
        }

        _uiState.update { it.copy(internetType = internetType) }
    }

    @Suppress("DEPRECATION")
    private fun checkFallbackCellularInternet(): InternetType {
        return runCatching {
            val hasValidatedCellular = connectivityManager.allNetworks.any { network ->
                val caps = connectivityManager.getNetworkCapabilities(network) ?: return@any false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
            if (hasValidatedCellular) InternetType.MOBILE_DATA else InternetType.NONE
        }.getOrDefault(InternetType.NONE)
    }

    private fun updateDisconnected(message: String) {
        _uiState.update {
            it.copy(
                connectionStatus = EspConnectionStatus.DISCONNECTED,
                lightState = LightState.UNKNOWN,
                connectedViaSpecifier = false,
                isBusySending = false,
                statusMessage = message
            )
        }
        LightWidgetProvider.notifyStateChanged(appContext)
    }
}
