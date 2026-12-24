// Decisions only, no hardware, so serial command 't' can check them on the board.
#pragma once
#include "Config.h"

constexpr uint32_t MINUTE = 60000UL;

struct Night {                              // screen off and no automatic light between two hours
  bool on = true;
  uint8_t from = 1, to = 5;
  bool covers(int h) const { return on && (from < to ? h >= from && h < to : from > to && (h >= from || h < to)); }
};

struct DryControl {
  bool cut = false;                         // true = drying command interrupted
  bool changed = false;                     // the first decision does not wait for the gap
  uint32_t tChange = 0;
  void update(float rh, bool valid, uint32_t now, const Settings &s) {
    bool want = cut;
    if (!valid) want = false;               // no reading: behave like the original cabinet
    else if (rh <= s.stopRh) want = true;
    else if (rh >= s.startRh) want = false;
    if (want == cut) return;
    if (valid && changed && now - tChange < 5 * MINUTE) return;
    cut = want; changed = true; tChange = now;
  }
};

struct FanControl {                         // on while drying, then 2 min every 30 min
  bool on = false, wasDrying = true;
  uint32_t tRest = 0;
  void update(bool drying, uint32_t now) {
    if (wasDrying && !drying) tRest = now;
    wasDrying = drying;
    on = drying || (now - tRest) % (30 * MINUTE) >= 28 * MINUTE;
  }
};

struct LightControl {
  bool on = false, byAuto = false, armed = false;
  uint32_t tOn = 0;
  uint32_t limit(const Settings &s) const { return (s.lightMin == 0 && byAuto ? 5 : s.lightMin) * MINUTE; }
  void press(bool want, uint32_t now) { on = want; byAuto = false; tOn = now; if (!want) armed = false; }
  void update(float rh, bool valid, uint32_t now, const Settings &s) {
    if (valid && rh <= s.lightRh - 1) {
      armed = true;
      if (on && byAuto) on = false;
    }
    if (valid && s.autoLight && armed && !on && rh > s.lightRh) { on = true; byAuto = true; armed = false; tOn = now; }
    if (on && limit(s) && now - tOn >= limit(s)) on = false;
  }
  uint32_t leftSec(uint32_t now, const Settings &s) const {
    return on && limit(s) ? (limit(s) - (now - tOn)) / 1000 : 0;
  }
};

struct Hold {                               // true once a condition has lasted long enough
  bool active = false, on = false;
  uint32_t t = 0;
  bool update(bool cond, uint32_t now, uint32_t ms) {
    if (!cond) return active = on = false;
    if (!on) { on = true; t = now; }
    return active = active || now - t >= ms;
  }
};
