// WiFi, clock, history files, phone API and firmware update. Runs on core 0 so the screen stays smooth.
#pragma once
#include <WiFi.h>
#include <WebServer.h>
#include <DNSServer.h>
#include <ESPmDNS.h>
#include <Preferences.h>
#include <LittleFS.h>
#include <Update.h>
#include "Shared.h"
#include "Page.h"

extern Preferences prefs;
void saveSettings(const Settings &s);
void saveHours();
void setDark(bool dark);
void setNight(const Night &n);

namespace net {

constexpr char AP_NAME[] = "DryCabinet-Setup";
constexpr int MAX_KEYS = 10;
const IPAddress AP_IP(192, 168, 4, 1);

// Browsers open spare connections without asking anything. Those must not hold up the real requests.
struct Server : WebServer {
  using WebServer::WebServer;
  void serve() {
    handleClient();
    if (_currentStatus == HC_WAIT_READ && millis() - _statusChange > 250 && !_currentClient.available() && _server.hasClient()) {
      _currentClient = WiFiClient();
      _currentStatus = HC_NONE;
    }
  }
};
Server web(80);
DNSServer dns;
String ssid, pass, keys[MAX_KEYS], scanHtml, scanJson = "[";
int nextKey = 0, tries = 0;
uint32_t tTry = 0, tLost = 0, tUp = 0, tBlock = 0, tRestart = 0;
int tryState = 0;                           // 1 trying, 2 failed
bool wasUp = false, tryNow = false, scanning = false, wipeWifi = false;

// ---------- history: one small file per day, 31 days kept ----------
String dayFile(uint32_t day) { return "/h" + String(day); }

// Running time so far, from the share of drying in every record. The fan also runs 2 of every 30 minutes at rest.
Hours hoursFromHistory() {
  static Rec buf[60];
  uint32_t dry = 0, rest = 0;
  File root = LittleFS.open("/");
  while (File e = root.openNextFile()) {
    if (e.name()[0] != 'h') continue;
    for (int n; (n = e.read((uint8_t *)buf, sizeof buf) / (int)sizeof(Rec)) > 0;)
      for (int i = 0; i < n; i++) { uint32_t d = SLOT_SEC * min<uint32_t>(buf[i].run, 100) / 100; dry += d; rest += SLOT_SEC - d; }
  }
  Hours h; h.dry = dry; h.fan = dry + rest / 15;
  return h;
}

void storeRec(const Rec &r) {
  static uint32_t lastDay = 0;
  uint32_t day = r.t / 86400;
  File f = LittleFS.open(dayFile(day), "a");
  if (f) { f.write((const uint8_t *)&r, sizeof r); f.close(); }
  if (day == lastDay) return;
  lastDay = day;
  std::vector<String> old;
  File root = LittleFS.open("/");
  while (File e = root.openNextFile()) {
    String n = e.name();
    if (n.startsWith("h") && (uint32_t)n.substring(1).toInt() + 31 < day) old.push_back("/" + n);
  }
  for (auto &n : old) LittleFS.remove(n);
}

// Records made before the clock was known wait here (24 h worth).
std::vector<Rec> waiting;
void history() {
  Rec r;
  while (xQueueReceive(recQueue, &r, 0)) {
    if (waiting.size() >= SLOTS) waiting.erase(waiting.begin());
    waiting.push_back(r);
  }
  if (!timeValid()) return;
  uint32_t boot = time(nullptr) - millis() / 1000;
  for (Rec w : waiting) { w.t += boot; storeRec(w); }
  waiting.clear();
}

// ---------- access ----------
// Only the home network, the setup hotspot and the away router may talk to the cabinet. Everyone else gets nothing, not even a pairing code.
bool welcome() {
  uint32_t ip = web.client().remoteIP(), own = WiFi.localIP(), mask = WiFi.subnetMask();
  return web.client().localIP() == AP_IP || (ip & mask) == (own & mask) || ip == (uint32_t)IPAddress(AWAY_ROUTER);
}
struct Stranger : RequestHandler {           // registered first, so it is asked before every page
  bool canHandle(HTTPMethod, String) override { return !welcome(); }
  bool handle(WebServer &s, HTTPMethod, String) override { s.send(403, "text/plain", "Not allowed"); return true; }
};

bool fromSetup() { return web.client().localIP() == AP_IP; }
bool allowed() {
  String k = web.header("X-Key");
  if (k.length() != 32) return false;
  for (auto &s : keys) if (s == k) return true;
  return false;
}
void json(int code, const char *body) {
  web.sendHeader("Cache-Control", "no-store");
  web.send(code, "application/json", body);
}
bool guard() {
  if (allowed()) return true;
  json(401, "{\"error\":\"pair\"}");
  return false;
}

void hello() {
  char b[160];
  snprintf(b, sizeof b, "{\"app\":\"drycabinet\",\"id\":\"%06X\",\"fw\":%d,\"fwName\":\"%s\",\"paired\":%s}",
           (unsigned)(ESP.getEfuseMac() >> 24) & 0xFFFFFF, FW_CODE, FW_NAME, allowed() ? "true" : "false");
  json(200, b);
}

void pairStart() {
  uint32_t now = millis();
  if (tBlock && now - tBlock < 30000) { json(429, "{\"error\":\"wait\"}"); return; }
  tBlock = 0;
  Lock l;
  if (!sh.code[0]) {
    snprintf(sh.code, sizeof sh.code, "%06u", (unsigned)(esp_random() % 1000000));
    tries = 0;
    Serial.printf("CODE %s\n", sh.code);      // USB cable = physical access, same as reading the screen
  }
  sh.codeEnd = now + 120000;
  json(200, "{\"ok\":true}");
}

void pairFinish() {
  String c = web.arg("code");
  {
    Lock l;
    if (!sh.code[0]) { json(410, "{\"error\":\"expired\"}"); return; }
    if (c != sh.code) {
      if (++tries >= 5) { sh.code[0] = 0; tBlock = millis() | 1; }
      json(403, "{\"error\":\"code\"}");
      return;
    }
    sh.code[0] = 0;
  }
  char k[33];
  for (int i = 0; i < 4; i++) snprintf(k + i * 8, 9, "%08x", (unsigned)esp_random());
  int at = 0;
  while (at < MAX_KEYS && keys[at].length()) at++;
  if (at == MAX_KEYS) {                     // full: replace in turn
    at = nextKey;
    nextKey = (nextKey + 1) % MAX_KEYS;
    prefs.putInt("nk", nextKey);
  }
  keys[at] = k;
  prefs.putString(("k" + String(at)).c_str(), k);
  char b[64]; snprintf(b, sizeof b, "{\"key\":\"%s\"}", k);
  json(200, b);
}

const char *tf(bool v) { return v ? "true" : "false"; }

void state() {
  if (!guard()) return;
  Status s; Settings c; Hours h;
  { Lock l; s = sh.st; c = sh.cfg; h = sh.hours; }
  char rh[12] = "null", t[12] = "null", b[640];
  if (s.ok) { snprintf(rh, sizeof rh, "%.1f", s.rh); snprintf(t, sizeof t, "%.1f", s.temp); }
  snprintf(b, sizeof b,
           "{\"rh\":%s,\"temp\":%s,\"drying\":%s,\"fan\":%s,\"light\":%s,\"lightLeft\":%u,"
           "\"low\":%s,\"high\":%s,\"lost\":%s,\"stop\":%.1f,\"start\":%.1f,\"time\":%u,\"up\":%u,\"rssi\":%d,"
           "\"k1\":%s,\"k3\":%s,\"k4\":%s,\"testLeft\":%u,\"isNight\":%s,\"dryRun\":%u,\"fanRun\":%u,"
           "\"fw\":%d,\"fwName\":\"%s\"}",
           rh, t, tf(s.drying), tf(s.fan), tf(s.light), (unsigned)s.lightLeft, tf(s.low), tf(s.high), tf(s.lost),
           c.stopRh, c.startRh, timeValid() ? (unsigned)time(nullptr) : 0, (unsigned)(millis() / 1000), WiFi.RSSI(),
           tf(s.k1), tf(s.k3), tf(s.k4), (unsigned)s.testLeft, tf(s.night), (unsigned)h.dry, (unsigned)h.fan,
           FW_CODE, FW_NAME);
  json(200, b);
}

// Puts the hour meter back after the ESP32 was replaced: dry=seconds&fan=seconds. It can only be raised.
void hoursPost() {
  if (!guard()) return;
  uint32_t d = strtoul(web.arg("dry").c_str(), nullptr, 10), f = strtoul(web.arg("fan").c_str(), nullptr, 10);
  if (d > 2000000000UL || f > 2000000000UL) { json(400, "{\"error\":\"hours\"}"); return; }
  { Lock l; sh.hours.dry = max(sh.hours.dry, d); sh.hours.fan = max(sh.hours.fan, f); }
  saveHours();
  state();
}

void sendSettings() {
  Settings c;
  bool dark;
  Night n;
  { Lock l; c = sh.cfg; dark = sh.dark; n = sh.night; }
  char b[420];
  snprintf(b, sizeof b,
           "{\"stop\":%.1f,\"start\":%.1f,\"autoLight\":%s,\"lightRh\":%.1f,\"lightMin\":%u,\"alertLow\":%.1f,"
           "\"alertHigh\":%.1f,\"bright\":%u,\"autoDim\":%s,\"pages\":%u,\"dark\":%s,"
           "\"night\":%s,\"nightFrom\":%u,\"nightTo\":%u}",
           c.stopRh, c.startRh, tf(c.autoLight), c.lightRh, c.lightMin, c.alertLow, c.alertHigh, c.bright,
           tf(c.autoDim), c.pages, tf(dark), tf(n.on), n.from, n.to);
  json(200, b);
}

void settingsPost() {
  if (!guard()) return;
  Settings c;
  { Lock l; c = sh.cfg; }
  auto num = [](const char *n, float old) { return web.hasArg(n) ? web.arg(n).toFloat() : old; };
  c.stopRh = num("stop", c.stopRh);
  c.startRh = num("start", c.startRh);
  c.autoLight = num("autoLight", c.autoLight) > 0;
  c.lightRh = num("lightRh", c.lightRh);
  c.lightMin = constrain(num("lightMin", c.lightMin), 0.0f, 120.0f);
  c.alertLow = num("alertLow", c.alertLow);
  c.alertHigh = num("alertHigh", c.alertHigh);
  c.bright = constrain(num("bright", c.bright), 10.0f, 100.0f);
  c.autoDim = num("autoDim", c.autoDim) > 0;
  c.pages = constrain(num("pages", c.pages), 0.0f, 3.0f);
  c.sanitize();
  { Lock l; sh.cfg = c; sh.cfgChanged = true; }
  saveSettings(c);
  if (web.hasArg("dark")) setDark(web.arg("dark") == "1");
  if (web.hasArg("nightFrom")) {
    Night n;
    n.on = web.arg("night") == "1";
    n.from = constrain(web.arg("nightFrom").toInt(), 0L, 23L);
    n.to = constrain(web.arg("nightTo").toInt(), 0L, 23L);
    setNight(n);
  }
  sendSettings();
}

void lightPost() {
  if (!guard()) return;
  { Lock l; sh.lightCmd = web.arg("on") == "1"; sh.test[3] = -1; }   // the button wins over a running test
  for (int i = 0; i < 20; i++) { delay(10); Lock l; if (sh.lightCmd < 0) break; }   // answer with the real relay state
  state();
}

// Forces one relay for a check. Everything returns to automatic after 2 minutes without a new command.
void testPost() {
  if (!guard()) return;
  int k = web.arg("k").toInt();
  if (k != 0 && k != 1 && k != 3 && k != 4) { json(400, "{\"error\":\"relay\"}"); return; }
  {
    Lock l;
    if (k == 0) for (auto &x : sh.test) x = -1;
    else sh.test[k] = web.arg("on") == "1";
    sh.testEnd = millis() + 120000;
  }
  delay(80);
  state();
}

void historyGet() {
  if (!guard()) return;
  uint32_t from = strtoul(web.arg("from").c_str(), nullptr, 10), now = time(nullptr);
  web.setContentLength(CONTENT_LENGTH_UNKNOWN);
  web.send(200, "application/octet-stream", "");
  if (timeValid()) {
    static Rec buf[60];
    for (uint32_t d = max(from / 86400, now / 86400 - 31); d <= now / 86400; d++) {
      File f = LittleFS.open(dayFile(d), "r");
      while (f) {
        int n = f.read((uint8_t *)buf, sizeof buf) / (int)sizeof(Rec), k = 0;
        if (n <= 0) break;
        for (int i = 0; i < n; i++) if (buf[i].t >= from) buf[k++] = buf[i];
        if (k) web.sendContent((const char *)buf, k * sizeof(Rec));
      }
    }
  }
  web.sendContent("");
}

// Puts records from a backup back, one UTC day per call: day=20814&recs=time,humidity x10,temperature x10,run;...
// Records that are already here stay as they are, nothing is ever removed.
void historyPost() {
  if (!guard()) return;
  uint32_t day = strtoul(web.arg("day").c_str(), nullptr, 10), now = time(nullptr);
  if (!timeValid() || day > now / 86400 || day + 31 < now / 86400) { json(400, "{\"error\":\"day\"}"); return; }
  std::vector<Rec> all;
  if (LittleFS.exists(dayFile(day))) {
    File f = LittleFS.open(dayFile(day), "r");
    Rec r;
    while (f && f.read((uint8_t *)&r, sizeof r) == sizeof r) all.push_back(r);
  }
  const String recs = web.arg("recs");
  int added = 0;
  for (const char *p = recs.c_str(); *p;) {
    unsigned long t; int rh, temp, run, n = 0;
    if (sscanf(p, "%lu,%d,%d,%d;%n", &t, &rh, &temp, &run, &n) != 4 || !n || t / 86400 != day || t > now
        || rh < 0 || rh > 1000 || temp < -400 || temp > 1250 || run < 0 || run > 100 || all.size() >= 400) {
      json(400, "{\"error\":\"record\"}"); return;
    }
    p += n;
    bool have = false;
    for (auto &a : all) have |= a.t == t;
    if (have) continue;
    all.push_back({(uint32_t)t, (int16_t)rh, (int16_t)temp, (uint8_t)run, {0, 0, 0}});
    added++;
  }
  if (added) {
    std::sort(all.begin(), all.end(), [](const Rec &a, const Rec &b) { return a.t < b.t; });
    File f = LittleFS.open("/new", "w");                       // the old file stays until the new one is complete
    size_t want = all.size() * sizeof(Rec), got = f ? f.write((const uint8_t *)all.data(), want) : 0;
    f.close();
    if (got != want || !LittleFS.rename("/new", dayFile(day))) { LittleFS.remove("/new"); json(500, "{\"error\":\"storage\"}"); return; }
  }
  json(200, ("{\"added\":" + String(added) + "}").c_str());
}

// ---------- firmware update ----------
struct {
  bool ok = false, mark = false;
  size_t size = 0, got = 0;
  char tail[sizeof FW_MARK] = "";
  const char *err = "bad file";
} up;

void progress(int p) { Lock l; sh.update = p; }

void updateRaw() {
  HTTPRaw &r = web.raw();
  if (r.status == RAW_START) {
    up = {};
    up.size = web.header("X-Size").toInt();
    String md5 = web.header("X-MD5");
    if (!allowed()) { up.err = "pair"; return; }
    if (up.size < 100000 || md5.length() != 32) return;
    up.ok = Update.begin(up.size, U_FLASH) && Update.setMD5(md5.c_str());
    if (up.ok) {
      String n = web.header("X-Name");
      Lock l;
      size_t k = 0;
      for (char c : n) if (k < sizeof sh.updName - 1 && (isalnum((uint8_t)c) || c == '.' || c == '-')) sh.updName[k++] = c;
      sh.updName[k] = 0;
    }
    if (up.ok) progress(0); else up.err = "no space";
  } else if (r.status == RAW_WRITE && up.ok && r.currentSize) {
    size_t n = min((size_t)r.currentSize, up.size - up.got);
    // Look for our own marker, also across chunk borders.
    if (!up.mark) {
      static uint8_t w[HTTP_RAW_BUFLEN + sizeof FW_MARK];
      const size_t m = sizeof(FW_MARK) - 1;
      size_t keep = strnlen(up.tail, m);
      memcpy(w, up.tail, keep); memcpy(w + keep, r.buf, n);
      up.mark = memmem(w, keep + n, FW_MARK, m) != nullptr;
      size_t k = min(m - 1, keep + n);
      memset(up.tail, 0, sizeof up.tail);
      for (size_t i = 0; i < k; i++) { char c = w[keep + n - k + i]; up.tail[i] = c ? c : 1; }
    }
    if (Update.write(r.buf, n) != n) { up.ok = false; up.err = "write failed"; Update.abort(); progress(-1); return; }
    up.got += n;
    progress(up.got * 100 / up.size);
  } else if (r.status == RAW_END && up.ok) {
    if (up.got != up.size) { up.ok = false; up.err = "incomplete"; }
    else if (!up.mark) { up.ok = false; up.err = "not dry cabinet firmware"; }
    else if (!Update.end()) { up.ok = false; up.err = "damaged file"; }
    if (!up.ok) { Update.abort(); progress(-1); }
  } else if (r.status == RAW_ABORTED) {
    if (up.ok) Update.abort();
    up.ok = false;
    progress(-1);
  }
}
void updateDone() {
  if (!guard()) return;
  if (up.ok) { json(200, "{\"ok\":true}"); tRestart = millis() | 1; return; }
  char b[64]; snprintf(b, sizeof b, "{\"error\":\"%s\"}", up.err);
  json(400, b);
}

// ---------- WiFi setup page ----------
String esc(const String &s) {
  String o;
  for (char c : s) switch (c) {
    case '&': o += "&amp;"; break; case '<': o += "&lt;"; break; case '>': o += "&gt;"; break;
    case '"': o += "&quot;"; break; case '\'': o += "&#39;"; break; default: o += c;
  }
  return o;
}
void portalPage(const String &body) {
  web.send(200, "text/html; charset=utf-8",
    "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'><title>Dry Cabinet</title><style>"
    "body{font:17px system-ui;background:#0b1420;color:#e8f1fa;margin:0;padding:28px 20px;max-width:440px;margin:auto}"
    "h1{font-size:26px;margin:0 0 6px}p{color:#9db3c8}label{display:block;margin:18px 0 6px}"
    "select,input,button{width:100%;box-sizing:border-box;font:inherit;padding:14px;border-radius:12px;border:1px solid #2a3f55;background:#132234;color:inherit}"
    "button{background:#2f9bff;border:0;color:#fff;font-weight:600;margin-top:22px}a{color:#6db8ff}</style><h1>Dry Cabinet</h1>" + body);
}
String quoted(const String &s) {
  String o = "\"";
  for (char c : s) {
    if (c == '"' || c == '\\') o += '\\';
    if ((uint8_t)c >= 32) o += c;
  }
  return o + "\"";
}
// The phone page for iPhone and any other browser. It uses the same API and pairing as the Android app.
void appPage() {
  web.sendHeader("Content-Encoding", "gzip");
  web.sendHeader("Cache-Control", "no-cache");
  web.sendHeader("X-Content-Type-Options", "nosniff");
  web.sendHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; "
                 "img-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
  web.send_P(200, "text/html; charset=utf-8", (const char *)PAGE_GZ, sizeof PAGE_GZ);
}
void appIcon() {
  web.sendHeader("Cache-Control", "max-age=604800");
  web.send_P(200, "image/png", (const char *)ICON_PNG, sizeof ICON_PNG);
}
void portal() {
  if (!fromSetup()) { appPage(); return; }
  portalPage("<p>Choose your home WiFi (2.4 GHz).</p><form method=post action=/wifi><label>WiFi</label><select name=ssid>" + scanHtml +
             "</select><label>Hidden network name (optional)</label><input name=other maxlength=32 autocapitalize=off>"
             "<label>Password</label><input name=pass type=password maxlength=63><button>Connect</button></form><p><a href=/scan>Scan again</a></p>");
}
void portalWifi() {
  if (!fromSetup()) { web.send(404, "text/plain", "Not found"); return; }
  String s = web.arg("other").length() ? web.arg("other") : web.arg("ssid");
  if (!s.length()) { portal(); return; }
  ssid = s; pass = web.arg("pass");
  prefs.putString("ssid", ssid); prefs.putString("pass", pass);
  tryNow = true; tryState = 1;
  portalPage("<p>Connecting to <b>" + esc(s) + "</b>.</p><p>When it works, DryCabinet-Setup disappears. Go back to your home WiFi and open the Dry Cabinet app, or http://drycabinet.local on an iPhone.</p>"
             "<p>Still see DryCabinet-Setup after a minute? The password may be wrong: <a href=/>try again</a>.</p>");
}
// Same setup, used by the phone app.
void setupGet() {
  if (!fromSetup()) { web.send(404, "text/plain", "Not found"); return; }
  json(200, ("{\"scanning\":" + String(tf(scanning)) + ",\"joined\":" + tf(wasUp) + ",\"failed\":" + tf(tryState == 2) +
             ",\"list\":" + scanJson + "]}").c_str());
}
void setupPost() {
  if (!fromSetup()) { web.send(404, "text/plain", "Not found"); return; }
  if (web.arg("scan") == "1") { if (!scanning) { WiFi.scanNetworks(true); scanning = true; } json(200, "{\"ok\":true}"); return; }
  if (!web.arg("ssid").length()) { json(400, "{\"error\":\"name\"}"); return; }
  ssid = web.arg("ssid"); pass = web.arg("pass");
  prefs.putString("ssid", ssid); prefs.putString("pass", pass);
  tryNow = true; tryState = 1;
  json(200, "{\"ok\":true}");
}
void takeScan() {
  int n = WiFi.scanComplete();
  if (n < 0) return;
  scanHtml = ""; scanJson = "[";
  for (int i = 0; i < n; i++) {
    String s = WiFi.SSID(i);
    if (!s.length()) continue;
    String o = "<option value=\"" + esc(s) + "\">" + esc(s) + "</option>";
    if (scanHtml.indexOf(o) >= 0) continue;
    scanHtml += o;
    scanJson += (scanJson.length() > 1 ? "," : "") + quoted(s);
  }
  WiFi.scanDelete();
  scanning = false;
}

void apOn() {
  char p[9]; snprintf(p, sizeof p, "%08u", (unsigned)(esp_random() % 100000000));
  WiFi.mode(WIFI_AP_STA);
  WiFi.softAPConfig(AP_IP, AP_IP, IPAddress(255, 255, 255, 0));
  WiFi.softAP(AP_NAME, p);
  dns.start(53, "*", AP_IP);
  WiFi.scanNetworks(true); scanning = true;
  Lock l; strcpy(sh.apPass, p); sh.ap = true; sh.setup = !ssid.length();
}
void apOff() {
  dns.stop();
  WiFi.softAPdisconnect(true);
  WiFi.mode(WIFI_STA);
  Lock l; sh.ap = sh.setup = false;
}

void connection() {
  uint32_t now = millis();
  bool ok = WiFi.status() == WL_CONNECTED;
  if (ok != wasUp) {
    wasUp = ok;
    { Lock l; sh.wifi = ok; }
    if (ok) {
      tUp = now;
      configTime(TZ_OFFSET, 0, "pool.ntp.org", "time.google.com");
      MDNS.end();
      if (MDNS.begin("drycabinet")) MDNS.addService("drycabinet", "tcp", 80);
      Serial.printf("WIFI %s\n", WiFi.localIP().toString().c_str());
    } else tLost = now;
  }
  if (ok) { if (sh.ap && now - tUp > 6000) apOff(); return; }
  if (scanning) { takeScan(); if (scanning) return; }
  bool have = ssid.length();
  if (!sh.ap && (!have || now - tLost > 5 * MINUTE)) { apOn(); return; }
  if (have && (tryNow || (now - tTry > 20000 && (!sh.ap || WiFi.softAPgetStationNum() == 0)))) {
    tryNow = false; tTry = now;
    WiFi.disconnect();
#ifdef WIFI_FAIL_TEST                        // bench builds only: no WiFi for 8 minutes, to check the return to the old version
    WiFi.begin(ssid.c_str(), now < 8 * MINUTE ? "not-the-password" : pass.c_str());
#else
    WiFi.begin(ssid.c_str(), pass.c_str());
#endif
  }
  if (tryState == 1 && !tryNow && now - tTry > 15000) tryState = 2;
}

void forgetWifi() {
  ssid = pass = "";
  prefs.remove("ssid"); prefs.remove("pass");
  WiFi.disconnect();
}

void task(void *) {
  WiFi.persistent(false);
  WiFi.setAutoReconnect(false);
  WiFi.setHostname("drycabinet");
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(false);
  ssid = prefs.getString("ssid", ""); pass = prefs.getString("pass", "");
  for (int i = 0; i < MAX_KEYS; i++) keys[i] = prefs.getString(("k" + String(i)).c_str(), "");
  nextKey = prefs.getInt("nk", 0) % MAX_KEYS;
  tryNow = true;

  static const char *H[] = {"X-Key", "X-MD5", "X-Size", "X-Name"};
  web.collectHeaders(H, 4);
  web.addHandler(new Stranger);
  web.on("/api/hello", HTTP_GET, hello);
  web.on("/api/pair/start", HTTP_POST, pairStart);
  web.on("/api/pair/finish", HTTP_POST, pairFinish);
  web.on("/api/state", HTTP_GET, state);
  web.on("/api/settings", HTTP_GET, [] { if (guard()) sendSettings(); });
  web.on("/api/settings", HTTP_POST, settingsPost);
  web.on("/api/light", HTTP_POST, lightPost);
  web.on("/api/test", HTTP_POST, testPost);
  web.on("/api/history", HTTP_GET, historyGet);
  web.on("/api/history", HTTP_POST, historyPost);
  web.on("/api/hours", HTTP_POST, hoursPost);
  web.on("/api/update", HTTP_POST, updateDone, updateRaw);
  web.on("/api/wifi/forget", HTTP_POST, [] { if (guard()) { json(200, "{\"ok\":true}"); wipeWifi = true; } });
  web.on("/api/setup", HTTP_GET, setupGet);
  web.on("/api/setup", HTTP_POST, setupPost);
#ifdef SCREEN_DEBUG                          // bench builds only: look at the screen from a computer
  web.on("/debug/screen", HTTP_GET, [] {
    if (web.hasArg("u")) { Lock l; sh.update = web.arg("u").toInt(); strcpy(sh.updName, "1.0.5"); }
    Lock l;
    web.setContentLength(1024);
    web.send(200, "application/octet-stream", "");
    web.client().write(shot, 1024);
  });
#endif
  web.on("/", HTTP_GET, portal);
  web.on("/apple-touch-icon.png", HTTP_GET, appIcon);
  web.on("/wifi", HTTP_POST, portalWifi);
  web.on("/scan", HTTP_GET, [] {
    if (fromSetup()) { WiFi.scanNetworks(true); scanning = true; }
    web.sendHeader("Refresh", "5; url=/");
    portalPage("<p>Scanning...</p>");
  });
  web.onNotFound([] {
    if (!fromSetup()) { web.send(404, "text/plain", "Not found"); return; }
    web.sendHeader("Location", "http://192.168.4.1/");        // makes the phone open the setup page by itself
    web.send(302, "text/plain", "");
  });
  web.begin();

  for (;;) {
    web.serve();
    if (sh.ap) dns.processNextRequest();
    connection();
    history();
    {
      Lock l;
      if (sh.code[0] && (int32_t)(millis() - sh.codeEnd) > 0) sh.code[0] = 0;
    }
    if (wipeWifi) { wipeWifi = false; delay(300); forgetWifi(); tLost = millis() - 6 * MINUTE; }
    if (tRestart && millis() - tRestart > 1200) { saveHours(); ESP.restart(); }
    sh.netAlive = true;
    delay(2);
  }
}

}  // namespace net
