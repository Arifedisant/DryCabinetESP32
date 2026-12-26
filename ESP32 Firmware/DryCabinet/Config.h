// Pins, firmware version and user settings.
#pragma once
#include <stdint.h>
#include <math.h>

#define FW_CODE 122                         // raise both for every release
#define FW_NAME "1.0.22"
#define FW_MARK "DRYCABINET-FW1"            // must be inside any .bin accepted by the updater
#define OWNER "Arif Edi Sant"               // bottom right corner of the screen
#define FW_STR2(x) #x
#define FW_STR(x) FW_STR2(x)
#define FW_TAG FW_MARK "|" FW_STR(FW_CODE) "|" FW_NAME "|"   // the phone app reads the version from this

constexpr int PIN_DRY = 26, PIN_FAN = 25, PIN_LIGHT = 33;   // relay inputs IN4, IN1, IN3 (active low)
constexpr int PIN_SDA = 21, PIN_SCL = 22;
constexpr int PIN_BOOT = 0;                 // hold 5 s: forget WiFi and paired phones
constexpr long TZ_OFFSET = 7 * 3600;        // WIB
constexpr uint8_t AWAY_ROUTER[4] = {192, 168, 88, 1};   // visitors from away arrive through this router; other networks are refused

struct Settings {
  float stopRh = 42, startRh = 45;          // stop drying at, start drying at
  bool autoLight = true;                    // light when humidity jumps (door opened)
  float lightRh = 47;
  uint16_t lightMin = 5;                    // auto off, 0 = never for the manual button
  float alertLow = 35, alertHigh = 60;
  uint8_t bright = 100;                     // screen brightness, percent
  bool autoDim = true;
  uint8_t pages = 2;                        // bit 1: clock on the main page (bit 0 was the graph page)

  static float lim(float v, float a, float b, float dflt) { if (!isfinite(v)) v = dflt; return v < a ? a : v > b ? b : v; }
  void sanitize() {
    stopRh = lim(stopRh, 35, 57, 42);
    startRh = lim(startRh, stopRh + 3, 60, 45);
    lightRh = lim(lightRh, startRh + 1, 80, 47);
    if (lightMin > 120) lightMin = 120;
    alertLow = lim(alertLow, 20, stopRh - 2, 35);
    alertHigh = lim(alertHigh, startRh + 3, 85, 60);
    if (bright < 10) bright = 10;
    if (bright > 100) bright = 100;
    pages &= 2;
  }
};
