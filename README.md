# Dry Cabinet ESP32

Repairs an **Andbon AD-80S** camera dry cabinet that never stops drying, using an ESP32, an OLED screen, an Android app and a web app for iPhone.

The original control board is faulty: set to 42%, the cabinet dropped to 36%. The ESP32 replaces that board: it stops drying at 42% and starts again at 45%.

## Features

- OLED screen: humidity, temperature, clock, water drop animation, fan and light status
- Android app: graphs from 24 hours to 30 days, settings, relay test, alerts
- Web app for iPhone and computers, served by the ESP32 itself: open `http://drycabinet.local` and add it to the Home Screen
- The light turns on when the door is opened, the screen turns off during quiet hours
- Firmware updates over WiFi, with automatic rollback if a new version fails
- Works on the home WiFi only, with no outside server
- If the ESP32 loses power, the cabinet dries nonstop until the ESP32 is back or the cabinet is unplugged

## Contents

| Location | Content |
|---|---|
| [Docs/Parts List.md](Docs/Parts%20List.md) | Parts and tools |
| [Docs/Shop Manual.md](Docs/Shop%20Manual.md) | Service manual: installation, testing, troubleshooting |
| [Wiring 1](Docs/Wiring%201%20Control.png) and [Wiring 2](Docs/Wiring%202%20Power%20and%20Relays.png) | Wiring diagrams (PNG and SVG) |
| [ESP32 Firmware/DryCabinet](ESP32%20Firmware/DryCabinet) | ESP32 firmware (Arduino), with the iPhone page in `web` |
| [Android App](Android%20App) | App source (Kotlin, Jetpack Compose) |
| [APK](APK) | Ready-to-install app |

Start with the [Shop Manual](Docs/Shop%20Manual.md).

![Power and relay wiring](Docs/Wiring%202%20Power%20and%20Relays.png)

## Status

Built and running on a real Andbon AD-80S. The sensor, screen, relays, app and WiFi updates have been tested on it.

## Building

- **ESP32:** Arduino IDE, esp32 board package 2.0.17, U8g2 library, board *DOIT ESP32 DEVKIT V1*
- **Android:** JDK 17 and Android SDK 36, then `gradlew :app:assembleRelease` in `Android App`
