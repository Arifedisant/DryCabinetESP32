# Shop Manual: Dry Cabinet ESP32

Service manual for the **Andbon AD-80S** dry cabinet with its control board replaced by an ESP32.
Applies to firmware 1.0.25 and Android app 1.4.10.

Contents: [Status](#1-status) · [Specifications](#2-specifications) · [How it works](#3-how-it-works) · [Safety](#4-safety) · [Installation](#5-installation) · [Firmware](#6-installing-the-firmware) · [WiFi and phone](#7-connecting-wifi-and-a-phone) · [Operation](#8-operation) · [Testing](#9-testing) · [Troubleshooting](#10-troubleshooting) · [Reference readings](#11-reference-readings) · [Maintenance](#12-maintenance)

## 1. Status

Built, tested and fully working on a real Andbon AD-80S.

## 2. Specifications

| Item | Value |
|---|---|
| Cabinet | Andbon AD-80S, 80 litres, 5 V 2 A, 8 W |
| Drying method | A Peltier cools the fins, moisture condenses and drips off |
| Controller | ESP32 DevKit V1 |
| Sensor | SHT31, read every 2 seconds |
| Stops drying at | 42% (adjustable, 35 to 57%) |
| Starts drying again at | 45% (at least 3% above the stop limit, 60% at most) |
| Gap between changes | at least 5 minutes |
| Fan | on while drying, then 2 minutes every 30 minutes |
| Automatic light | on above 47%, off at 46% or after 5 minutes |
| Quiet hours | 1 AM to 5 AM: screen off, no automatic light |
| History | one point every 12 minutes, kept for about 31 days |
| Hour meter | total running time of the dehumidifier and the fan, kept through power cuts and updates |
| Network | 2.4 GHz home WiFi, no outside server. From away through ZeroTier |

## 3. How it works

The original fault is on the cabinet's control board. Its command line to the Peltier (**KANG**, the red wire) is stuck at 5 V, so the cabinet keeps drying after it reaches the target. The power board and the Peltier are still good.

The ESP32 replaces that board, which is removed. The power board runs the Peltier whenever KANG gets 5 V. Relay **K4** connects KANG to the +5 V of the same plug (J5) through its normally closed contact:

| Condition | K4 | Cabinet |
|---|---|---|
| Humidity rises to 45% | off, COM connected to NC | drying |
| Humidity falls to 42% | on, COM disconnected from NC | stopped |
| No sensor reading for more than 10 seconds | off | dries nonstop |
| ESP32 has no power | off | dries nonstop |

The automatic light is ready only after humidity has fallen to 46% once, so it does not turn on by itself during the first run.

## 4. Safety

1. Unplug every adapter before touching a wire.
2. **12 V must never reach the cabinet, ESP32, relays or fan.** They all run on 5 V.
3. Set each step-down to 5.0 to 5.1 V **before** connecting anything to it.
4. Never connect computer USB and the 5 V step-down at the same time.
5. The OLED and sensor use **3V3**. The relay board's VCC uses **5 V**.
6. Water drips from the Peltier fins. Keep boards and joints out of its path.

## 5. Installation

Drawings: [Sheet 1, control wiring](Wiring%201%20Control.png) and [Sheet 2, power and relays](Wiring%202%20Power%20and%20Relays.png).

![Sheet 1](Wiring%201%20Control.png)

![Sheet 2](Wiring%202%20Power%20and%20Relays.png)

### 5.1 Power
1. Connect the 12 V adapter to the step-down input.
2. Measure the output, set it to 5.0 to 5.1 V, then unplug the adapter.
3. Feed 5 V to ESP32 `VIN`, relay `VCC` and K1 `COM`. Join all GND on this side.
4. The cabinet has its own supply: 12 V 2 A adapter, second step-down set to 5.0 to 5.1 V, then J2 on the power board. Check the polarity before plugging it in.

### 5.2 OLED screen

| OLED | VSS | VDD | SCLK | SDA | RES | DC | CS |
|---|---|---|---|---|---|---|---|
| ESP32 | GND | 3V3 | D18 | D23 | D4 | D17 (TX2) | D5 |

### 5.3 SHT31 sensor

| Sensor | VIN | GND | SDA / RH | SCL / T | AD, AL |
|---|---|---|---|---|---|
| ESP32 | 3V3 | GND | D21 | D22 | not connected |

Mount it near the middle of the cabinet, away from the Peltier fins and out of the fan's direct airflow.

### 5.4 Relays

| Relay | Pin | Function | Contacts used |
|---|---|---|---|
| K1 | IN1 to D25 | Fan | COM and NO |
| K2 | IN2 | not used | - |
| K3 | IN3 to D33 | Light | COM and NO |
| K4 | IN4 to D26 | Drying | COM and **NC** |

Leave the yellow jumper between `VCC` and `JD-VCC` **in place** and feed `VCC` with 5 V.

### 5.5 Drying wire (K4)
1. Unplug the cabinet supply.
2. Find the 3-wire plug (J5) between the control board and the power board: red is KANG (command), white is +5 V, black is GND.
3. Remove the original control board. Keep the plug and its wires on the power board side.
4. Connect **white (+5 V)** to K4 `COM` and **red (KANG)** to K4 `NC`.
5. Leave **black (GND)** unconnected and insulate its end. It must not touch white or red.
6. With the power off, a multimeter must **beep** (continuity) between white and red. If it does not, one of them is on NO.

### 5.6 Fan (K1)
5 V to `COM`, `NO` to the red fan wire, black fan wire to GND.

### 5.7 Light (K3)
K3 switches the light by itself, the original switch is not used. Light plus goes to K3 `COM`, and K3 `NO` goes to the plus wire of the LED. The LED minus stays connected to the light GND.
**Connecting the light's plus and minus to K3 causes a short circuit when the relay turns on.**

## 6. Installing the firmware

The first upload uses USB. After that, the app does it.

1. Install Arduino IDE, the **esp32 by Espressif 2.0.17** board package and the **U8g2** library.
2. Open `ESP32 Firmware/DryCabinet/DryCabinet.ino`.
3. Change `OWNER` in `Config.h`. That name appears in the bottom right corner of the screen.
4. Select the **DOIT ESP32 DEVKIT V1** board and upload. If it does not connect, hold `BOOT` as the upload starts.
5. Install the app from the `APK` folder, or build it from `Android App`.

The iPhone page is `ESP32 Firmware/DryCabinet/web/index.html`. After changing it, run `web/build.sh`, which packs it into `Page.h`.

For later updates: raise `FW_CODE` and `FW_NAME`, build, copy the resulting `.bin` to `Android App/app/src/main/assets/firmware.bin`, then build and install the app. The update button appears under **Settings > Firmware**. A new version that does not run for 30 seconds, or cannot join the WiFi within 4 minutes, is rolled back to the previous one.

## 7. Connecting WiFi and a phone

1. With no saved WiFi, the screen shows **WiFi setup** and an 8-digit password.
2. Open the app near the cabinet and enter that password.
3. Choose the home WiFi (2.4 GHz) and enter its password.
4. Enter the 6 digits shown on the cabinet screen. The code is valid for 2 minutes.

**iPhone, iPad or any browser** (firmware 1.0.13 or newer, cabinet already on the home WiFi):

1. Connect the iPhone to the same home WiFi and open `http://drycabinet.local` in Safari.
2. Tap Share, then **Add to Home Screen**. On newer iPhones, Share is inside the "..." menu.
3. Open **Dry Cabinet** from its new icon and tap **Show the code on the cabinet**.
4. Enter the 6 digits shown on the cabinet screen.

Pair inside the Home Screen app, not in Safari: the two keep separate storage. The page cannot send notifications while it is closed. New firmware is installed from the Android app or the MCP server.

On a computer, open the same address in Chrome or Edge and pair it the same way.

One cabinet accepts up to 10 phones or computers. An eleventh replaces the oldest one.
New router or WiFi password: hold `BOOT` for 5 seconds. The WiFi and all phones are forgotten, then start again from step 1.

**From away, through ZeroTier**

The home router (or another device that is always on) must be a member of your ZeroTier network. This build uses a MikroTik with ZeroTier in front of the home router.

1. Reserve the cabinet's address in the home router.
2. MikroTik: forward one port, for example 8044, arriving on the ZeroTier interface to the home router. Masquerade it toward the LAN.
3. Home router: forward port 8044 to port 80 of the cabinet.
4. Set `AWAY_ROUTER` in `Config.h` to the LAN address of the MikroTik. The cabinet answers only its own WiFi and this address.
5. Android: add `cabinet.away=<ZeroTier address>:8044` to `Android App/local.properties` and build the app. It then picks the home or the ZeroTier address by itself. The app in `APK` has no away address.
6. iPhone or computer: turn on ZeroTier, open `http://<ZeroTier address>:8044` and pair once while standing at the cabinet.

**Claude, through the MCP server**: see [MCP Server](../MCP%20Server/README.md).

## 8. Operation

| App page | Content |
|---|---|
| Now | Humidity, temperature, fan, light button, cabinet screen switch, hour meter |
| History | Graph for 24 hours, 7 days or 30 days |
| Test | Switches each relay by hand, returns to automatic after 2 minutes |
| Settings | Humidity limits, light, alerts, brightness, quiet hours, firmware |

- Press `BOOT` briefly: screen off or on. During quiet hours: screen on for 1 minute.
- After a power cut or an update, all settings return and the light goes back to on or off as it was. Its timer starts again from the full time.
- After a power cut, the screen always starts switched on, except during quiet hours.
- The phone checks for alerts about every 15 minutes, at home, or away while ZeroTier is on.

## 9. Testing

Open the **Test** page and compare:

| Command | Expected result |
|---|---|
| Fan On | K1 clicks, the fan spins |
| Light On | K3 clicks, the light turns on |
| Dehumidifier Off | K4 clicks, the fins slowly lose their chill |
| Dehumidifier On | K4 clicks, the fins turn cold within a few minutes |

Press **Back to automatic** when done.

To check the logic without any load, open a serial monitor at 115200 and send `t`. Every line must say `PASS`. Send `i` for the current state.

## 10. Troubleshooting

| Symptom | Most likely cause | Action |
|---|---|---|
| OLED dark, ESP32 powered | VDD is not on 3V3, or wires are swapped | Compare all 7 wires with 5.2. |
| OLED dark only from 1 AM to 5 AM | Quiet hours | Normal. Change it under Settings > Night |
| Relay indicator lights, but no click | Relay VCC gets only 3.3 V | Move VCC to 5 V and leave the jumper on |
| Cabinet keeps drying below 42% | White and red are joined outside K4, or K4 does not click | Repeat 5.5, then test K4 on the Test page |
| Cabinet never dries | Red is on NO, or white is not on COM | Move red to NC and check white, as in 5.5 |
| Fins do not get cold | No 5 V on KANG (red) while drying, or a faulty Peltier | Measure as in section 11 |
| "No reading" | Sensor wire loose or swapped | Check 5.3. VIN must be on 3V3 |
| Light does not turn on by itself | Humidity has never fallen to 46% | Normal during the first run |
| Humidity does not fall | Door not sealed, or the fins are not cold | Check the door gasket, then the fins |
| "Not connected" in the app | Phone on another WiFi, ZeroTier off while away, or no power at the cabinet | Use the home WiFi or turn on ZeroTier, and check the power |
| Firmware upload fails | ESP32 did not enter download mode | Hold `BOOT` as the upload starts |

## 11. Reference readings

Measured on this build.

| Test point | Reading |
|---|---|
| Original cabinet adapter | 5.26 V |
| Peltier wires (J4), Peltier connected | 4.11 V |
| Peltier wires (J4), Peltier disconnected | 9.11 V |
| KANG on the original control board with the fault, target already reached | stays at 5 V |
| KANG disconnected | Peltier off |

## 12. Maintenance

- **Weekly:** empty the water tray and make sure the drip path is clear.
- **Monthly:** clean dust from the fan and fins, check the door gasket.
- **Every 6 months:** tighten the terminals, feel the adapter and step-down (warm is normal, hot is not), measure both step-down outputs, compare the sensor with another hygrometer.
