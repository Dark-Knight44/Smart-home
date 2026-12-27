# ESP32 Lights — Android Controller

A professional embedded web interface + Android app for controlling ESP32 relays
without touching your mobile data connection.

---

## Overview

**ESP32 Lights** consists of two parts that work together:

1. **Firmware** — Runs on an ESP32 development board, creating a Wi‑Fi Access Point
   and serving a beautiful web interface for relay control.

2. **Android App** — A native Kotlin + Material 3 application that connects to the
   ESP32's Access Point **while keeping your mobile data active**. No more turning
   internet off to control your lights.

The system uses a clever dual‑network strategy: Android stays on your home Wi‑Fi /
cellular, but every HTTP request to the ESP32 is routed directly over the ESP32's
own Access Point. This means you keep your internet connection on at all times.

---

## Why This Exists

Traditional ESP32 web controllers require you to turn **off** mobile data because
the ESP32 creates an Access Point with no internet access. Android then routes all
browser traffic over cellular, breaking the connection.

This project solves that with per‑request Wi‑Fi network binding (`Network.openConnection`
in Kotlin) so each command goes directly to the ESP32 over Wi‑Fi, while mobile data
continues working for everything else.

---

## Features

| Feature | Description |
|---|---|
| **📡 Access Point mode** | ESP32 creates `ESP32_AP` with password `@khil67!` |
| **🌐 Mobile data stays ON** | Per‑request Wi‑Fi binding keeps cellular internet active |
| **📱 One‑tap connect (Android 10+)** | `WifiNetworkSpecifier` without internet capability |
| **🏠 Home screen widget** | Toggle lights ON/OFF from your widget |
| **⚙️ Active‑low relay config** | Switch in Settings in case your relay module inverts logic |
| **🌓 Light/dark themes** | CSS adapts to your system preference |
| **♿ Accessibility** | Focus-visible states, ARIA labels, reduced‑motion support |

---

## Hardware

- **Microcontroller**: ESP32 (any board with LittleFS support)
- **Relay**: Connected to GPIO 32 (HIGH = ON for most modules; active‑low detectable in Settings)
- **Power**: USB or external 5V supply

---

## Software

### Firmware (PlatformIO)

- Built with PlatformIO + Arduino framework
- LittleFS stores `/index.html`, `/styles.css`, `/app.js`
- Wi‑Fi AP mode, HTTP server on port 80
- Endpoints: `/on`, `/off`, `/state`

### Android App

- Minimum SDK: API 21 (Android 5.0) — `WifiNetworkSpecifier` requires API 29 (Android 10+)
- Language: Kotlin + Material 3
- Package: `com.esp32.lightcontrol`
- Key modules:
  - `EspNetworkManager` — Dual‑network detection and `WifiNetworkSpecifier` handling
  - `EspHttpClient` — HTTP client bound to specific Wi‑Fi network
  - `MainActivity` — Dashboard with dual status pills (ESP32 + Internet)
  - `LightWidgetProvider` — Home screen ON/OFF widget
  - `SettingsDialogFragment` — Configure SSID, password, IP, port, poll interval, active‑low

---

## Quick Start

### For the ESP32 Firmware

```bash
; Clone or open in PlatformIO
cd Lights
pio run && pio run -t upload
```

After upload, the ESP32 will:

1. Create hotspot `ESP32_AP` with password `@khil67!`
2. Print its IP address (e.g., `192.168.4.1`) to serial monitor
3. Serve web interface at `http://192.168.4.1`

### For the Android App

1. Open the `app/` folder in **Android Studio** (Koala / Ladybug or newer)
2. Let Android Studio sync Gradle (downloads Gradle 8.11.1 and AndroidX)
3. Connect your Android phone with USB debugging enabled
4. Press **Run** or build an APK:
   - `Build → Build Bundle(s) / APK(s) → Build APK(s)`
   - Output: `app/build/outputs/apk/debug/app-debug.apk`
5. Install the APK on your phone

### First Use

1. Keep your phone's **Mobile Data ON**
2. Open **ESP32 Lights**
3. If already connected to `ESP32_AP`, it connects automatically
4. Otherwise tap **Connect to ESP32** and approve Android's Wi‑Fi prompt
5. Both status pills at the top will turn green (**ESP32 Ready** and **Internet: Mobile Data**)
6. Tap the bulb ring or **Turn ON / Turn OFF**

---

## Project Structure

```
Lights/                  ← PlatformIO project
├── src/main.cpp        ← ESP32 firmware (Arduino)
├── platformio.ini      ← Build configuration
├── data/               ← LittleFS web files
│   ├── index.html
│   ├── styles.css
│   └── app.js
├── include/            ← Project README (header docs)
├── lib/              ← Libraries
├── test/             ← Unit test placeholders
├── app/              ← Android Studio project
│   ├── app/src/main/java/com/esp32/lightcontrol/
│   │   ├── MainActivity.kt
│   │   ├── EspNetworkManager.kt
│   │   ├── EspHttpClient.kt
│   │   ├── EspConfig.kt
│   │   ├── SettingsDialogFragment.kt
│   │   ├── LightWidgetProvider.kt
│   │   ├── LightControlApp.kt
│   │   └── EspNetworkManager.kt
│   └── ...
└── README.md           ← This file
```

---

## Building & Installation

### ESP32 Firmware

```bash
cd Lights
pio run           ; compile
pio run -t upload ; compile + upload to ESP32
```

Open the **Serial Monitor** at 115200 baud — you'll see "LittleFS mounted successfully"
and the IP address printed (e.g., `192.168.4.1`).

### Android App

```bash
; From the project root
cd app
; Open in Android Studio, sync Gradle, then:
Build → Build APK(s) → Build APK(s)
; Install app-debug.apk on your phone
```

---

## Usage

1. **Mobile data must be ON** — the app needs cellular internet to stay active while
   Wi‑Fi traffic goes to the ESP32.
2. Open the app. If your phone is already connected to `ESP32_AP`, it connects
   automatically with zero prompts.
3. Otherwise tap **Connect to ESP32** and approve the Android Wi‑Fi prompt.
4. Both status pills turn green when ready.
5. Tap **Turn ON** or **Turn OFF** to control the relay.
6. If your relay behaves inverted (turns ON when pin is LOW), go to **Settings** and
   enable **Active‑Low Relay Module**.
7. Use the **Home screen widget** to toggle lights without opening the app.
8. Use **Settings** to change SSID, password, IP, port, poll interval, or reset
   defaults.

---

## Configuration

The Android app stores persistent settings in `SharedPreferences` matching the ESP32
firmware defaults:

| Setting | Default | What it does |
|---|---|---|
| **SSID** | `ESP32_AP` | Access point name |
| **Password** | `@khil67!` | Access point password |
| **IP Address** | `192.168.4.1` | ESP32 AP IP |
| **Port** | `80` | HTTP port |
| **Active‑Low Relay** | `false` | Set if your relay inverts logic (ON = LOW) |
| **Auto‑Connect** | `true` | Auto‑connect to ESP32 AP on launch |
| **Poll Interval** | `3s` | How often the app checks the relay state |

To reset all settings to defaults, open **Settings** in the app and tap **Reset
defaults**.

---

## License

This project is open source. See the `LICENSE` file (or add one) for details.

---

## Acknowledgments

- Inspired by the need to control ESP32 devices without sacrificing mobile internet
- CSS uses a professional dark‑mode palette with system‑theme support
- Android `WifiNetworkSpecifier` technique for internet‑preserving AP connections