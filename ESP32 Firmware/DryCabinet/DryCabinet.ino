/*
  Dry Cabinet - humidity controller for the Andbon AD-80S
  Board: "DOIT ESP32 DEVKIT V1". Library: U8g2.

  OLED 2.42" SSD1309 (SPI): VSS GND | VDD 3V3 | SCLK D18 | SDA D23 | RES D4 | DC D17 | CS D5
  SHT3X (I2C)             : VIN 3V3 | GND GND | SDA D21 | SCL D22
  4-relay board           : IN4 D26 | IN1 D25 | IN3 D33 | VCC 5V + yellow jumper on | GND GND (never tie relay VCC to 3V3)
    K4 COM+NC: +5 V (white) to KANG (red) on the power board plug J5. Original control board removed
    K1 COM+NO: 5 V fan        K3 COM+NO: cabinet light

  Serial 115200: i info, t logic check, d demo 60 s (relays untouched), s frame dump.
*/
#include <Preferences.h>
#include <SPI.h>
#include <esp_ota_ops.h>
#include <esp_task_wdt.h>
#include <soc/rtc_wdt.h>
#include "Shared.h"
#include "Reader.h"
#include "Screen.h"
#include "Net.h"

U8G2_SSD1309_128X64_NONAME0_F_4W_HW_SPI u8g2(U8G2_R0, /*cs*/ 5, /*dc*/ 17, /*reset*/ 4);
Screen screen(u8g2);
Reader reader;
Shared sh;
#ifdef SCREEN_DEBUG
uint8_t shot[1024];
#endif
QueueHandle_t recQueue;
Preferences prefs;

DryControl dry;
FanControl fan;
LightControl light;
uint8_t litSaved = 0;                      // light as stored: 0 off, 1 by the button, 2 by the door
Hold holdLow, holdHigh, holdLost;
uint32_t tDemo = 0, frames = 0, tFps = 0;
bool demoOn = false;
float fps = 0;

// A new firmware must run for 30 s and join the WiFi within 4 minutes, otherwise the cabinet returns to the previous one.
extern "C" bool verifyRollbackLater() { return true; }

void saveSettings(const Settings &s) { prefs.putBytes("cfg1", &s, sizeof s); }
void setNight(const Night &n) {
  { Lock l; if (!memcmp(&sh.night, &n, sizeof n)) return; sh.night = n; }
  prefs.putBool("nOn", n.on); prefs.putUChar("nFrom", n.from); prefs.putUChar("nTo", n.to);
}
void setDark(bool dark) { Lock l; sh.dark = dark; }

uint32_t tPeek = 0;                         // BOOT pressed at night: show the screen for a minute
bool isNight = false;

bool k1 = false, k3 = false, k4 = false;    // relays as driven; K4 on = drying interrupted

Hours hoursSaved;
void saveHours() {
  Hours h;
  { Lock l; h = sh.hours; }
  if (h.dry == hoursSaved.dry && h.fan == hoursSaved.fan) return;
  hoursSaved = h;
  prefs.putBytes("hm", &h, sizeof h);
}
// Counts what the relays really do. Stored every 6 minutes of running and before a restart, so a power cut loses little.
void hourMeter(uint32_t now) {
  static uint32_t last = now, dryMs = 0, fanMs = 0;
  uint32_t dt = now - last;
  last = now;
  if (!k4) dryMs += dt;
  if (k1) fanMs += dt;
  if (dryMs < 1000 && fanMs < 1000) return;
  Hours h;
  { Lock l; sh.hours.dry += dryMs / 1000; sh.hours.fan += fanMs / 1000; h = sh.hours; }
  dryMs %= 1000; fanMs %= 1000;
  if (h.dry - hoursSaved.dry >= 360 || h.fan - hoursSaved.fan >= 360) saveHours();
}

void relays(const int8_t *test) {
  k1 = test[1] >= 0 ? test[1] : fan.on;
  k3 = test[3] >= 0 ? test[3] : light.on;
  k4 = test[4] >= 0 ? test[4] : dry.cut;
  digitalWrite(PIN_FAN, k1 ? LOW : HIGH);
  digitalWrite(PIN_LIGHT, k3 ? LOW : HIGH);
  digitalWrite(PIN_DRY, k4 ? LOW : HIGH);
}

void logicCheck() {
  int bad = 0;
  auto ck = [&](bool ok, const char *what) { bad += !ok; Serial.printf("%s  %s\n", ok ? "PASS" : "FAIL", what); };
  Settings s;
  const uint32_t T = 0xFFFFFFFFUL - 10 * MINUTE;   // also crosses the 49-day counter wrap
  DryControl d;
  auto at = [&](float rh, bool ok, uint32_t m) { d.update(rh, ok, T + m * MINUTE, s); return d.cut; };
  ck(!at(60, true, 0), "60%: drying");
  ck(!at(42.1, true, 1), "42.1%: still drying");
  ck(at(42.0, true, 2), "42.0%: stop");
  ck(at(44.9, true, 20), "44.9%: stays stopped");
  ck(!at(45.0, true, 21), "45.0%: drying again");
  ck(!at(41, true, 23), "41% after 2 min: waits for the gap");
  ck(at(41, true, 26), "41% after 5 min: stop");
  ck(!at(41, false, 27), "no reading: back to drying at once");
  FanControl f;
  f.update(true, T); ck(f.on, "fan on while drying");
  f.update(false, T + MINUTE); ck(!f.on, "fan off when normal");
  f.update(false, T + 30 * MINUTE); ck(f.on, "fan circulates at minute 29");
  f.update(false, T + 31 * MINUTE + 1); ck(!f.on, "fan off again after 2 min");
  LightControl l;
  l.update(70, true, T, s); ck(!l.on, "light stays off on a humid first start");
  l.update(45, true, T + MINUTE, s); l.update(47.2, true, T + 2 * MINUTE, s); ck(l.on, "light on above 47%");
  l.update(50, true, T + 12 * MINUTE, s); ck(!l.on, "light off after the time limit");
  l.update(50, true, T + 13 * MINUTE, s); ck(!l.on, "light does not come back by itself");
  l.press(true, T + 14 * MINUTE); l.update(50, true, T + 15 * MINUTE, s); ck(l.on, "button turns light on");
  Settings w; w.stopRh = 59; w.startRh = 10; w.lightRh = NAN; w.sanitize();
  ck(w.stopRh == 57 && w.startRh == 60 && w.lightRh == 61, "bad settings are corrected");
  Serial.printf("CHECK DONE, failed %d\n", bad);
}

// Restart through the RTC watchdog so a computer holding BOOT low over USB can flash without the button.
void deepRestart() {
  Serial.flush();
  rtc_wdt_protect_off(); rtc_wdt_disable();
  rtc_wdt_set_stage(RTC_WDT_STAGE0, RTC_WDT_STAGE_ACTION_RESET_RTC);
  rtc_wdt_set_time(RTC_WDT_STAGE0, 50);
  rtc_wdt_enable(); rtc_wdt_protect_on();
  for (;;) {}
}

void serialCommands(uint32_t now) {
  while (Serial.available()) switch (Serial.read()) {
    case 'i':
      Serial.printf("INFO fw=%s rh=%.1f temp=%.1f reading=%d dry=%d fan=%d light=%d fps=%.0f wifi=%d ap=%d time=%ld heap=%u min=%u up=%lu\n",
                    FW_NAME, reader.rh, reader.temp, reader.valid(now), !k4, k1, k3, fps,
                    sh.wifi, sh.ap, timeValid() ? (long)time(nullptr) : 0L, ESP.getFreeHeap(), ESP.getMinFreeHeap(), (unsigned long)(now / 1000));
      break;
    case 't': logicCheck(); break;
    case 'd': demoOn = true; tDemo = now; break;
    case 's': screen.dump(); break;
    case 'B': deepRestart(); break;
  }
}

void demoStatus(uint32_t now, Status &s) {
  static float rh = 47;
  static bool drying = true;
  static uint32_t last = 0;
  float dt = min(0.1f, (now - last) / 1000.0f);
  last = now;
  rh += (drying ? -0.7f : 0.7f) * dt;
  if (rh < 41.5f) drying = false;
  if (rh > 45.5f) drying = true;
  s = Status();
  s.rh = rh; s.temp = 26; s.ok = true; s.drying = s.fan = drying; s.light = rh > 44;
}

void bootButton(uint32_t now) {
  static uint32_t t = 0;
  static bool down = false;                 // only a press really seen here counts, never power-up or a slow loop
  if (digitalRead(PIN_BOOT)) {
    if (down && now - t > 60 && now - t < 1500) {   // short press: screen on or off
      if (isNight) tPeek = tPeek ? 0 : now | 1; else setDark(!sh.dark);
    }
    down = false;
    return;
  }
  if (!down) { down = true; t = now; }
  if (now - t < 5000) return;
  prefs.remove("ssid"); prefs.remove("pass");
  for (int i = 0; i < net::MAX_KEYS; i++) prefs.remove(("k" + String(i)).c_str());
  saveHours();
  ESP.restart();
}

void setup() {
  for (int p : {PIN_DRY, PIN_FAN, PIN_LIGHT}) { digitalWrite(p, HIGH); pinMode(p, OUTPUT); digitalWrite(p, HIGH); }
  pinMode(PIN_BOOT, INPUT_PULLUP);
  Serial.begin(115200);
  prefs.begin("dry", false);
  Settings c;
  if (prefs.getBytesLength("cfg1") == sizeof c) prefs.getBytes("cfg1", &c, sizeof c);
  c.sanitize();
  sh.cfg = c;
  if (prefs.isKey("dark")) prefs.remove("dark");   // left by older versions
  sh.night.on = prefs.getBool("nOn", true); sh.night.from = prefs.getUChar("nFrom", 1); sh.night.to = prefs.getUChar("nTo", 5);
  litSaved = prefs.getUChar("lit", 0);      // back to how it was before the power cut or update
  if (litSaved) { light.press(true, millis()); light.byAuto = litSaved == 2; }
  recQueue = xQueueCreate(16, sizeof(Rec));
  reader.begin(PIN_SDA, PIN_SCL);
  screen.begin();
  if (!LittleFS.begin(true)) Serial.println("history storage unavailable");
  if (prefs.getBytesLength("hm") == sizeof sh.hours) prefs.getBytes("hm", &sh.hours, sizeof sh.hours);
  else sh.hours = net::hoursFromHistory();   // first start with an hour meter
  hoursSaved = sh.hours;
  xTaskCreatePinnedToCore(net::task, "net", 10240, nullptr, 1, nullptr, 0);
  esp_task_wdt_init(10, true);
  esp_task_wdt_add(NULL);
  Serial.println("Dry Cabinet ready, " FW_TAG);
}

void loop() {
  esp_task_wdt_reset();
  uint32_t now = millis();
  serialCommands(now);
  bootButton(now);

  static bool proven = false;
  static Hold linked;
  if (!proven) {
    bool there;
    { Lock l; there = sh.netAlive && (sh.wifi || sh.setup); }      // setup = no WiFi saved, so there is nothing to join
    if (linked.update(there, now, 10000) && now > 30000) { proven = true; esp_ota_mark_app_valid_cancel_rollback(); }
    else if (now > 4 * MINUTE) {
      proven = true;                        // one attempt; an already accepted version simply keeps running
      const esp_partition_t *me = esp_ota_get_running_partition();
      esp_ota_img_states_t st;
      if (esp_ota_get_state_partition(me, &st) == ESP_OK && st == ESP_OTA_IMG_PENDING_VERIFY
          && esp_ota_mark_app_invalid_rollback_and_reboot() != ESP_OK) esp_ota_mark_app_valid_cancel_rollback();
    }
  }

  Settings cfg;
  int8_t cmd, test[5];
  uint32_t testLeft = 0;
  {
    Lock l;
    bool any = false;
    for (int8_t x : sh.test) any |= x >= 0;
    if (any && (int32_t)(now - sh.testEnd) >= 0) { for (auto &x : sh.test) x = -1; any = false; }
    if (any) testLeft = (sh.testEnd - now) / 1000 + 1;
    memcpy(test, sh.test, sizeof test);
    cfg = sh.cfg;
    if (sh.cfgChanged) { sh.cfgChanged = false; dry.changed = false; }   // new limits act right away
    cmd = sh.lightCmd;
  }

  reader.poll(now);
  bool ok = reader.valid(now);
  float rh = reader.rh;
  dry.update(rh, ok, now, cfg);
  fan.update(!dry.cut, now);
  if (cmd >= 0) light.press(cmd, now);
  if (timeValid()) {
    time_t t = time(nullptr); tm n; localtime_r(&t, &n);
    Lock l;
    isNight = sh.night.covers(n.tm_hour);
  } else isNight = false;
  if (!isNight || (tPeek && now - tPeek > MINUTE)) tPeek = 0;
  Settings lc = cfg;
  if (isNight) {                            // the button still works, only the automatic light rests
    lc.autoLight = false;
    if (light.byAuto) light.on = false;
    if (ok && rh > cfg.lightRh) light.armed = false;
  }
  light.update(rh, ok, now, lc);
  uint8_t lit = !light.on ? 0 : light.byAuto ? 2 : 1;
  if (lit != litSaved) { litSaved = lit; prefs.putUChar("lit", lit); }
  hourMeter(now);                           // the time since the last pass belongs to the relays as they were
  relays(test);

  Status st;
  st.rh = rh; st.temp = reader.temp; st.ok = ok;
  st.drying = !k4; st.fan = k1; st.light = k3;
  st.k1 = k1; st.k3 = k3; st.k4 = k4; st.testLeft = testLeft; st.night = isNight;
  st.lightLeft = light.leftSec(now, cfg);
  st.low = holdLow.update(ok && rh < cfg.alertLow, now, 10 * MINUTE);
  st.high = holdHigh.update(ok && rh > cfg.alertHigh, now, 30 * MINUTE);
  st.lost = holdLost.update(!ok, now, MINUTE);

  // One stored record every 12 minutes, averaged.
  static uint32_t tSlot = 0, tSec = 0, n = 0, dryN = 0, allN = 0;
  static float sumRh = 0, sumT = 0;
  if (now - tSec >= 1000) { tSec = now; allN++; dryN += st.drying; if (ok) { n++; sumRh += rh; sumT += st.temp; } }
  if (now - tSlot >= SLOT_SEC * 1000) {
    tSlot = now;
    if (n) {
      Rec r = {now / 1000, (int16_t)lroundf(sumRh / n * 10), (int16_t)lroundf(sumT / n * 10), (uint8_t)(dryN * 100 / allN), {0, 0, 0}};
      xQueueSend(recQueue, &r, 0);
    }
    n = dryN = allN = 0; sumRh = sumT = 0;
  }

  View v;
  v.cfg = cfg;
  {
    Lock l;
    sh.st = st;
    if (cmd >= 0 && sh.lightCmd == cmd) sh.lightCmd = -1;
    v.dark = isNight ? !tPeek : sh.dark; v.setup = sh.setup; strcpy(v.apPass, sh.apPass); strcpy(v.code, sh.code);
    v.codeLeft = (int32_t)(sh.codeEnd - now) / 120000.0f;
    v.update = sh.update; strcpy(v.updName, sh.updName);
  }
  if (demoOn && now - tDemo > 60000) demoOn = false;
  v.demo = demoOn;
  v.st = st;
  if (demoOn) demoStatus(now, v.st);
  screen.draw(v);
#ifdef SCREEN_DEBUG
  if (!v.code[0] && !v.setup) { Lock l; memcpy(shot, screen.frame(), 1024); }
#endif

  frames++;
  if (now - tFps >= 1000) { fps = frames * 1000.0f / (now - tFps); frames = 0; tFps = now; }
  uint32_t used = millis() - now;
  delay(used < 15 ? 16 - used : 1);
}
