// State shared by the control loop (core 1) and the network task (core 0).
#pragma once
#include <Arduino.h>
#include "Control.h"

struct Rec { uint32_t t; int16_t rh10, temp10; uint8_t run; uint8_t pad[3]; };   // 12 bytes on flash and on the wire
static_assert(sizeof(Rec) == 12, "Rec");

struct Hours { uint32_t dry = 0, fan = 0; };   // hour meter: total running time in seconds, never goes back

constexpr int SLOTS = 120;                  // 120 x 12 min = 24 h
constexpr uint32_t SLOT_SEC = 720;

struct Status {
  float rh = NAN, temp = NAN;
  bool ok = false, drying = true, fan = false, light = false;
  bool low = false, high = false, lost = false;
  uint32_t lightLeft = 0;
  bool k1 = false, k3 = false, k4 = false;   // relay outputs as sent
  bool night = false;                       // inside the night hours now
  uint32_t testLeft = 0;                    // seconds, 0 = no test
};

struct Shared {
  SemaphoreHandle_t mx = xSemaphoreCreateMutex();
  Settings cfg;
  Status st;
  bool dark = false;                        // screen switched off by hand; never stored, so power-up always starts lit
  Hours hours;
  Night night;                              // stored apart from cfg
  bool cfgChanged = false;                  // web -> loop
  int8_t lightCmd = -1;                     // web -> loop: 0 off, 1 on
  int8_t test[5] = {-1, -1, -1, -1, -1};    // web -> loop: forced relay K1..K4, -1 = automatic
  uint32_t testEnd = 0;
  // net -> screen
  bool ap = false, wifi = false;
  bool setup = false;                       // no WiFi saved yet: the screen shows how to connect
  char apPass[9] = "";
  char code[7] = "";
  uint32_t codeEnd = 0;
  char updName[12] = "";                    // version being received
  int update = -1;                          // percent, -1 = none
  volatile bool netAlive = false;
};
#ifdef SCREEN_DEBUG
extern uint8_t shot[1024];
#endif
extern Shared sh;
extern QueueHandle_t recQueue;              // loop -> net: {uptime seconds in t, values}

struct Lock {
  Lock() { xSemaphoreTake(sh.mx, portMAX_DELAY); }
  ~Lock() { xSemaphoreGive(sh.mx); }
};

inline bool timeValid() { return time(nullptr) > 1700000000; }
