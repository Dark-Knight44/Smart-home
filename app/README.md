# ESP32 Lights — Android Controller App

Native Android app (Kotlin + Material 3) built to control your existing ESP32 relay firmware **without changing any ESP32 code** and **without turning your internet (mobile data) off**.

## Why the browser needed you to turn internet off
Your ESP32 runs a Wi-Fi Access Point (`ESP32_AP`, IP `192.168.4.1`) with no internet access. When mobile data is ON, Android keeps mobile data as the default route, so browsers send requests for `http://192.168.4.1` over mobile data instead of Wi-Fi.

## How this app solves it
1. **Per-request Wi-Fi network binding** (`Network.openConnection(url)`): Every `/state`, `/on`, and `/off` request is routed **directly** through the `ESP32_AP` Wi-Fi network while mobile data stays ON for all other apps.
2. **Automatic detection (no prompt)** if your phone is already connected to `ESP32_AP` in Wi-Fi settings.
3. **One-tap connect (Android 10+)** using `WifiNetworkSpecifier` with `NET_CAPABILITY_INTERNET` removed, so Android connects to `ESP32_AP` without dropping cellular internet.
4. **No typing `192.168.4.1` again**: Pre-configured with your firmware defaults from `src/main.cpp`:
   - SSID: `ESP32_AP`
   - Password: `@khil67!`
   - IP: `192.168.4.1` (HTTP port `80`)
   - Endpoints: `/state`, `/on`, `/off`
5. **Active-Low Relay toggle** in Settings (matches the note in `src/main.cpp` line 54).
6. **Home Screen Widget** to toggle lights ON/OFF directly from your home screen.

> **Hardware note:** Most Android phones have a single Wi-Fi radio, so simultaneous **ESP32 Wi-Fi + Mobile Data (4G/5G)** works out of the box. Connecting to two Wi-Fi networks at the same time (home router Wi-Fi + `ESP32_AP`) is only possible on phones that support dual-STA hardware unless the ESP32 itself joins your router.

## Project Structure
- `app/src/main/java/com/esp32/lightcontrol/EspConfig.kt` — Persistent settings (`SharedPreferences`) and active-low mapping.
- `app/src/main/java/com/esp32/lightcontrol/EspHttpClient.kt` — `HttpURLConnection` bound strictly to the ESP32 Wi-Fi `Network` with `Connection: close`.
- `app/src/main/java/com/esp32/lightcontrol/EspNetworkManager.kt` — Dual-network detection, `WifiNetworkSpecifier` connection, live internet status, and serialized polling.
- `app/src/main/java/com/esp32/lightcontrol/LightControlApp.kt` — Process-scoped manager so switching apps briefly doesn't drop the connection.
- `app/src/main/java/com/esp32/lightcontrol/MainActivity.kt` — Dark Material 3 control dashboard with dual status pills (`ESP32` + `Internet`).
- `app/src/main/java/com/esp32/lightcontrol/SettingsDialogFragment.kt` — Edit SSID, password, IP, port, poll interval, active-low relay, auto-detect.
- `app/src/main/java/com/esp32/lightcontrol/LightWidgetProvider.kt` — Home screen ON/OFF widget.

## How to Build & Install
1. Open the **`antigravity`** folder in **Android Studio** (Koala / Ladybug or newer).
2. Let Android Studio sync Gradle (it will download Gradle 8.11.1 and AndroidX dependencies).
3. Connect your Android phone with USB debugging enabled and press **Run**, or build an APK via:
   - **Build → Build Bundle(s) / APK(s) → Build APK(s)**
   - Output: `app/build/outputs/apk/debug/app-debug.apk`
4. Copy and install the APK on your phone.

## Usage
1. Keep your phone's **Mobile Data ON**.
2. Open **ESP32 Lights**.
3. If already connected to `ESP32_AP`, the app connects automatically with zero prompts. Otherwise tap **Connect to ESP32** and approve Android's Wi-Fi prompt.
4. Both status pills at the top will show green (**ESP32 Ready** and **Internet: Mobile Data**).
5. Tap the bulb ring or **Turn ON / Turn OFF**. If your relay behaves inverted (turns ON when pin is LOW), open **Settings** and enable **Active-Low Relay Module**.
