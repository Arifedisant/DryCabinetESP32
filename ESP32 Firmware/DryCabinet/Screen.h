// Everything drawn on the 128x64 OLED.
#pragma once
#include <Arduino.h>
#include <U8g2lib.h>
#include <sys/time.h>
#include "Shared.h"

struct View {                               // one frame's input
  Status st;
  Settings cfg;
  bool demo = false, setup = false, dark = false;
  char apPass[9], code[7], updName[12];
  float codeLeft = 0;                       // 0..1
  int update = -1;
};

// Everything that follows the humidity, the same as on the web page and in the app.
struct Pt { float rh, v; };
const Pt WET[8] = {{30, .04f}, {36, .10f}, {41, .22f}, {45, .40f}, {50, .55f}, {60, .78f}, {70, .95f}, {80, 1}};    // wet part of the digits
const Pt RATE[8] = {{30, .15f}, {36, .22f}, {41, .40f}, {45, 1.1f}, {50, 2.4f}, {60, 6}, {70, 10}, {80, 14}};      // drops per second
const Pt SPIN[8] = {{30, .20f}, {36, .30f}, {41, .45f}, {45, .85f}, {50, 1.2f}, {60, 2}, {70, 2.7f}, {80, 3}};     // fan turns per second

class Screen {
 public:
  explicit Screen(U8G2 &u) : g(u) {}

  void begin() {
    g.setBusClock(8000000);
    g.begin();
    g.setContrast(255);
    g.setFontMode(1);
    tWake = millis();
  }

  void draw(const View &v) {
    uint32_t now = millis();
    float dt = min(0.1f, (now - tLast) / 1000.0f);
    tLast = now;
    sec += dt; if (sec > 3600) sec -= 3600;

    if (v.st.ok) {
      float goal = constrain(roundf(v.st.rh * 10) / 10, 0.0f, 99.9f);
      if (!hasRh) { shown = goal; hasRh = true; }
      shown += (goal - shown) * (1 - expf(-dt * 3.5f));
      if (fabsf(goal - shown) < 0.004f) shown = goal;
    } else hasRh = false;
    work += ((v.st.drying ? 1.0f : 0.0f) - work) * (1 - expf(-dt * 2.0f));
    spin += ((v.st.fan ? TWO_PI * by(SPIN, shown) : 0.0f) - spin) * (1 - expf(-dt * 1.1f));
    gap = dt;
    angle = fmodf(angle + spin * dt, TWO_PI);

    if (v.st.drying != lastDry || v.st.light != lastLight || v.code[0] || v.update >= 0) tWake = now;
    lastDry = v.st.drying; lastLight = v.st.light;
    brightness(now, v);
    bool sleep = v.dark && !v.code[0] && v.update < 0;   // still wakes for pairing and updates
    if (sleep != asleep) { asleep = sleep; g.setPowerSave(sleep); }
    int i = (now / 60000UL) % 6;            // drift up to 2 px per minute against burn-in
    static const uint8_t X[] = {0, 1, 2, 2, 1, 0}, Y[] = {0, 0, 0, 1, 1, 1};
    ox = X[i]; oy = Y[i];

    Page want = choose(v);
    if (want != cur) { prev = cur; cur = want; tMove = now; }

    float p = (now - tMove) / 450.0f;
    if (p < 1) {
      static uint8_t a[1024];
      page(prev, v); memcpy(a, g.getBufferPtr(), 1024);
      page(cur, v); slide(a, g.getBufferPtr(), ease(p) * 128);
    } else page(cur, v);
    g.sendBuffer();
  }

  const uint8_t *frame() { return g.getBufferPtr(); }

  void dump() {                             // frame to serial, for checking from a computer
    Serial.print("FRAME ");
    for (int i = 0; i < 1024; i++) Serial.printf("%02X", g.getBufferPtr()[i]);
    Serial.println();
  }

 private:
  enum Page { MAIN, FAULT, SETUP, PAIR, UPDATE };
  U8G2 &g;
  Page cur = MAIN, prev = MAIN;
  uint32_t tMove = 0, tLast = 0, tWake = 0;
  float sec = 0, gap = 0, shown = 0, work = 1, spin = 0, angle = 0;
  bool hasRh = false, lastDry = true, lastLight = false;
  int ox = 0, oy = 0, level = -1;
  bool asleep = false;

  static float by(const Pt (&t)[8], float v) {
    if (v <= t[0].rh) return t[0].v;
    for (int i = 1; i < 8; i++) if (v <= t[i].rh) return t[i - 1].v + (t[i].v - t[i - 1].v) * (v - t[i - 1].rh) / (t[i].rh - t[i - 1].rh);
    return t[7].v;
  }
  enum Kind : uint8_t { TEAR, BEAD, LONG, FAT, TWIN, SPRAY, BIT };       // BIT = splash
  struct Hang { bool on = false; Kind kind = TEAR; float wait = 0.5f, age = 0, dur = 1; } hang[4];
  struct Drop { bool on = false; Kind kind = TEAR; float x = 0, y = 0, vx = 0, v = 0; } drops[28];
  static float rnd(float a, float b) { return a + (b - a) * (esp_random() >> 8) / 16777216.0f; }
  void add(Kind k, float x, float y, float vx, float v) {
    for (Drop &d : drops) if (!d.on) { d.on = true; d.kind = k; d.x = x; d.y = y; d.vx = vx; d.v = v; return; }
  }

  static float ease(float p) { p = constrain(p, 0.0f, 1.0f); return p * p * (3 - 2 * p); }
  void center(const char *s, int y) { g.drawStr((128 - g.getStrWidth(s)) / 2 + ox - 1, y + oy, s); }

  // One fixed page. Another one appears only while something needs attention.
  Page choose(const View &v) {
    if (v.update >= 0) return UPDATE;
    if (v.code[0]) return PAIR;
    if (v.setup) return SETUP;
    return v.st.ok ? MAIN : FAULT;
  }

  void brightness(uint32_t now, const View &v) {
    int full = v.cfg.bright * 255 / 100;
    int want = v.cfg.autoDim && !v.demo && now - tWake > 600000UL ? min(30, full) : full;
    if (level < 0) level = 255;
    if (level == want) return;
    level += level < want ? min(5, want - level) : -min(3, level - want);
    setLevel(level);
  }

  // Contrast alone barely changes an OLED, so the drive time and voltage follow the level too.
  void setLevel(int l) {
    g.setContrast(l * l / 255);
    g.sendF("ca", 0xD9, ((1 + 14 * l / 255) << 4) | 1);
    g.sendF("ca", 0xDB, l > 170 ? 0x3C : l > 85 ? 0x34 : 0x00);
  }

  static void slide(const uint8_t *a, uint8_t *b, int s) {
    uint8_t row[128];
    for (int h = 0; h < 8; h++) {
      for (int x = 0; x < 128; x++) row[x] = x + s < 128 ? a[h * 128 + x + s] : b[h * 128 + x + s - 128];
      memcpy(b + h * 128, row, 128);
    }
  }

  void page(Page p, const View &v) {
    g.clearBuffer();
    g.setDrawColor(1);
    switch (p) {
      case MAIN: mainPage(v); break;
      case FAULT: faultPage(); break;
      case SETUP: setupPage(v); break;
      case PAIR: pairPage(v); break;
      case UPDATE: updatePage(v); break;
    }
  }

  // ---- shared parts ----
  void drop(float x, float y, int r) {
    g.drawDisc(x, y, r);
    g.drawTriangle(x - r, y - 1, x + r + 1, y - 1, x, y - r * 2.4f);
  }
  void fanIcon(int cx, int cy) {
    for (int k = 0; k < 3; k++) {
      float a = angle + k * TWO_PI / 3;
      for (float r = 1.5f; r <= 4.3f; r += 0.7f)
        for (float w = 0; w <= 0.75f; w += 0.25f)
          g.drawPixel(roundf(cx + r * cosf(a + w)), roundf(cy + r * sinf(a + w)));
    }
    g.drawPixel(cx, cy);
  }
  void lightIcon(int cx, int cy) {
    g.drawDisc(cx, cy - 1, 3);
    g.drawBox(cx - 1, cy + 3, 3, 2);
    if (fmodf(sec, 1.6f) < 1.1f) {
      g.drawPixel(cx - 5, cy - 1); g.drawPixel(cx + 5, cy - 1);
      g.drawPixel(cx - 4, cy - 4); g.drawPixel(cx + 4, cy - 4);
    }
  }
  // Rolls from digit a to digit b, f = 0..1.
  void roll(int x, int base, int h, int a, int b, float f) {
    int up = roundf(f * (h + 3));
    if (up < h + 3) g.drawGlyph(x, base - up, '0' + a);
    if (up) g.drawGlyph(x, base - up + h + 3, '0' + b);
  }
  void meter(int x, int base, int h, float pos) {
    int d = (int)floorf(pos);
    roll(x, base, h, d % 10, (d + 1) % 10, pos - d);
  }

  // ---- pages ----
  void bigRh(int x, int base) {
    float v = shown * 10;
    float tenth = fmodf(v, 10);
    float unit = fmodf(floorf(v / 10) + max(0.0f, tenth - 9), 10);
    float ten = floorf(v / 100) + max(0.0f, unit - 9);
    g.setFont(u8g2_font_logisoso32_tn);
    int w = g.getStrWidth("0") + 1;
    g.setClipWindow(0, base - 33, 128, base + 1);
    meter(x, base, 32, ten);
    meter(x + w, base, 32, unit);
    g.setMaxClipWindow();
    wet(x, w, base, 32, 0); wet(x + w, w, base, 32, 1);
    int k = x + 2 * w + 1;
    g.drawBox(k, base - 3, 3, 3);
    g.setFont(u8g2_font_logisoso16_tn);
    g.setClipWindow(0, base - 17, 128, base + 1);
    meter(k + 5, base, 16, tenth);
    g.setMaxClipWindow();
    g.setFont(u8g2_font_helvB10_tf);
    g.drawStr(k + 3, base - 21, "%");
  }

  void mainPage(const View &v) {
    g.setFont(u8g2_font_5x8_tf);
    g.drawStr(ox, 7 + oy, v.st.drying ? "Dehumidifying" : "Normal");
    char s[12];
    if (v.demo) strcpy(s, "DEMO");
    else snprintf(s, sizeof s, "%.1f\xb0""C", v.st.temp);
    g.drawStr(126 - g.getStrWidth(s) + ox, 7 + oy, s);
    if (v.st.fan) fanIcon(73 + ox, 4 + oy);
    if (v.st.light) lightIcon(87 + ox, 4 + oy);
    bigRh(ox, 44 + oy);
    bool clk = (v.cfg.pages & 2) && timeValid();
    if (clk) { clock(126 + ox, 22 + oy); water(72 + ox, 25 + oy, 20); }
    else water(72 + ox, 12 + oy, 33);
    scale(v.cfg, 51 + oy);
    g.setFont(u8g2_font_4x6_tf);
    if (clk) {
      char d[20]; time_t t = time(nullptr); tm n; localtime_r(&t, &n);
      strftime(d, sizeof d, "%a %d %b %Y", &n);
      g.drawStr(ox, 62 + oy, d);
    }
    owner();
  }

  void owner() {
    g.setFont(u8g2_font_4x6_tf);
    g.drawStr(126 - g.getStrWidth(OWNER) + ox, 62 + oy, OWNER);
  }

  // 12-hour clock ending at x. Digits roll when the minute changes, colon blinks every second.
  void clock(int x, int base) {
    timeval tv; gettimeofday(&tv, nullptr);
    time_t t = tv.tv_sec, t0 = t - 1;
    tm n, o; localtime_r(&t, &n); localtime_r(&t0, &o);
    float f = ease(tv.tv_usec / 1e6f / 0.5f);
    auto h12 = [](int h) { return h % 12 ? h % 12 : 12; };
    int ho = h12(o.tm_hour), hn = h12(n.tm_hour);
    const char *ap = n.tm_hour < 12 ? "AM" : "PM";
    g.setFont(u8g2_font_5x8_tf);
    x -= g.getStrWidth(ap);
    g.drawStr(x, base, ap);
    g.setFont(u8g2_font_helvB10_tn);
    int w = g.getStrWidth("0");
    x -= 4 * w + 11;
    auto digit = [&](int px, int a, int b) { roll(px, base, 11, a, b, a == b ? 0 : f); };
    g.setClipWindow(0, base - 12, 128, base + 1);
    if (hn >= 10) digit(x, ho >= 10 ? ho / 10 : hn / 10, hn / 10);
    digit(x + w + 2, ho % 10, hn % 10);
    digit(x + 2 * w + 7, o.tm_min / 10, n.tm_min / 10);
    digit(x + 3 * w + 9, o.tm_min % 10, n.tm_min % 10);
    g.setMaxClipWindow();
    if (tv.tv_usec < 550000) { g.drawBox(x + 2 * w + 3, base - 8, 2, 2); g.drawBox(x + 2 * w + 3, base - 3, 2, 2); }
  }

  // One falling drop. Its place is relative to the water picture, so it survives the shift against burn-in.
  void drawDrop(const Drop &d, int x, int y) {
    int cx = roundf(x + d.x), cy = roundf(y + d.y);
    switch (d.kind) {
      case TEAR: drop(cx, cy, 2); break;
      case BEAD: g.drawBox(cx - 1, cy - 1, 2, 2); break;
      case LONG: g.drawVLine(cx, cy - 6, 5); g.drawBox(cx - 1, cy - 2, 3, 3); break;
      case FAT: { int w = (int)(sec * 14) & 1; g.drawBox(cx - 2 - w, cy - 1 - !w, 5 + 2 * w, 3 + 2 * !w); g.drawBox(cx - 1 - w, cy - 2 - !w, 3 + 2 * w, 5 + 2 * !w); break; }
      case TWIN: g.drawDisc(cx, cy, 1); g.drawPixel(cx, cy - 3); g.drawPixel(cx, cy - 5); g.drawPixel(cx, cy - 6); break;
      default: g.drawPixel(cx, cy);
    }
  }

  // More humid air: more and bigger drops, and a higher water level.
  void water(int x, int y, int H) {
    const int W = 54;
    const bool big = H > 25;
    const int fin = big ? 5 : 3, grow = fin + 3;
    g.drawBox(x, y, W, 2);
    for (int i = 0; i <= 6; i++) g.drawVLine(x + 2 + i * 8, y + 2, fin);
    const float top = H - (big ? 4 : 2) - (big ? 8 : 2) * constrain((shown - 30) / 30, 0.0f, 1.0f), pull = big ? 95 : 45;
    static const uint8_t PX[4] = {10, 34, 22, 46};
    const float mean = 4 / (0.45f * by(RATE, shown));       // four places, a smaller picture than in the app
    for (int i = 0; i < 4; i++) {
      Hang &h = hang[i];
      if (h.on) {
        h.age += gap;
        int r = h.kind == SPRAY ? 0 : roundf(min(1.0f, h.age / h.dur) * (h.kind == BEAD || h.kind == TWIN ? 1 : 2));
        if (r > 0) g.drawDisc(x + PX[i], y + grow, r);
        if (h.age >= h.dur) {
          h.on = false; h.wait = -logf(rnd(0.001f, 1)) * max(0.05f, mean - h.dur);
          if (h.kind == SPRAY) for (int k = 0; k < 3; k++) add(SPRAY, PX[i] + rnd(-3, 3), grow + rnd(-1, 2), rnd(-4, 4), rnd(0, 8));
          else add(h.kind, PX[i], grow + 1, 0, 2);
        }
      } else if (work > 0.5f && (h.wait = min(h.wait, mean * 2.5f) - gap) <= 0) {
        float q = constrain((shown - 40) / 30, 0.0f, 1.0f), p = rnd(0, 1);
        h.on = true; h.age = 0; h.dur = constrain(mean * 0.55f, 0.25f, 1.6f);
        h.kind = p < 0.40f - 0.28f * q ? BEAD : p < 0.70f - 0.28f * q ? TEAR : p < 0.78f - 0.14f * q ? LONG : p < 0.84f + 0.02f * q ? FAT : p < 0.93f ? TWIN : SPRAY;
      }
    }
    for (Drop &d : drops) if (d.on) {
      d.v += pull * gap; d.y += d.v * gap; d.x += d.vx * gap;
      if (d.y < top || d.v < 0) { drawDrop(d, x, y); continue; }
      d.on = false;
      if (d.kind >= SPRAY) continue;
      int n = d.kind == FAT ? 5 : d.kind == BEAD ? 2 : 3;
      for (int k = 0; k < n; k++) { float s = 2.0f * k / (n - 1) - 1; add(BIT, d.x + 2 * s, top - 1, s * (d.kind == FAT ? 15 : 9), -sqrtf(2 * pull * (big ? 5 : 2)) * (d.kind == FAT ? 1.2f : 0.9f) * (1 - 0.3f * fabsf(s))); }
    }
    float amp = (big ? 0.5f : 0.3f) + (big ? 1.1f : 0.7f) * work;
    for (int i = 0; i < W; i++) {
      int a = roundf(y + top + amp * 0.6f * (sinf(i * 0.32f + sec * 3) + sinf(i * 0.17f - sec * 2.1f)));
      g.drawVLine(x + i, a, y + H - a);
    }
    if (work < 0.4f) {
      static const uint8_t *F[3] = {u8g2_font_4x6_tf, u8g2_font_5x8_tf, u8g2_font_6x10_tf};
      for (int i = 0; i < 3; i++) {
        float f = fmodf(sec / 3.6f + i / 3.0f, 1.0f);
        g.setFont(big ? F[min(2, (int)(f * 3))] : F[0]);
        g.drawStr(x + 20 + f * 14 + 2 * sinf(f * 9), y + top - 2 - f * (big ? 10 : 3), "z");
      }
    }
  }

  // The wet part of a large digit (the small ones have too few pixels for it): a dark wavy water line, with small bubbles that rise below it.
  void wet(int x, int w, int base, int h, int n) {
    static const int8_t LEAN[4] = {-2, 2, 0, 1};
    float part = by(WET, shown), edge = base - h * part + LEAN[n & 3] * h / 32.0f;
    if (part > 0.97f) edge = base - h - 2;
    g.setDrawColor(0);
    for (int i = 0; i < w; i++) g.drawPixel(x + i, roundf(edge + (h > 20 ? 1.3f : 0.8f) * sinf(i * 0.55f + sec * 2.2f + n * 1.7f)));
    for (int i = 0; i < (h > 20 ? 5 : 2); i++) {
      float f = fmodf(sec * (0.16f + 0.03f * i) + i * 0.37f + n * 0.21f, 1.0f);
      int by = base - 2 - f * h, bx = x + (i * 7 + n * 5 + 2) % w;
      if (by > edge + 3) g.drawPixel(bx, by);
    }
    g.setDrawColor(1);
  }

  static int sx(float rh) { return 4 + roundf(constrain((rh - 30) / 30, 0.0f, 1.0f) * 118); }
  void scale(const Settings &c, int y) {
    int a = sx(c.stopRh), b = sx(c.startRh), m = sx(shown);
    g.drawHLine(4, y, 119);
    g.drawBox(a, y - 1, b - a + 1, 3);
    g.drawVLine(4, y - 1, 3); g.drawVLine(122, y - 1, 3);
    for (int i = 0; i < 3; i++) g.drawHLine(m - 2 + i, y - 5 + i, 5 - 2 * i);
  }

  void faultPage() {
    if (fmodf(sec, 1.2f) < 0.8f) {
      g.drawTriangle(64, 1, 51, 22, 78, 22);
      g.setDrawColor(0); g.drawBox(63, 8, 3, 7); g.drawBox(63, 17, 3, 3); g.setDrawColor(1);
    }
    g.setFont(u8g2_font_6x10_tf); center("No reading", 37);
    g.setFont(u8g2_font_5x8_tf); center("Check connection", 47); center("Dehumidifying", 59);
  }

  void setupPage(const View &v) {
    char s[32];
    g.setFont(u8g2_font_helvB08_tf); center("WiFi setup", 10);
    g.drawHLine(24, 14 + oy, 80);
    g.setFont(u8g2_font_5x8_tf);
    center("Open the Dry Cabinet app", 27);
    snprintf(s, sizeof s, "Password %s", v.apPass); center(s, 40);
    center("and enter this password", 53);
    int k = (int)(sec * 2) % 4;
    for (int i = 0; i < 3; i++) if (i < k) g.drawCircle(8 + ox, 9 + oy, 2 + i * 3, U8G2_DRAW_UPPER_RIGHT);
  }

  void pairPage(const View &v) {
    g.setFont(u8g2_font_helvB08_tf); center("Pairing code", 10);
    g.setFont(u8g2_font_logisoso24_tn); center(v.code, 45);
    g.drawFrame(14, 54, 100, 5);
    g.drawBox(14, 54, 100 * constrain(v.codeLeft, 0.0f, 1.0f), 5);
  }

  void updatePage(const View &v) {
    bool done = v.update >= 100;
    char s[40];
    snprintf(s, sizeof s, "%s%.*s", done ? "Restarting" : "Updating", (int)(sec * 2.5f) % 4, "...");
    g.setFont(u8g2_font_helvB08_tf);
    g.drawStr(38 + ox, 9 + oy, s);
    // Arrow dropping into a tray while the file arrives.
    int ax = 18 + ox, ay = 4 + oy + (done ? 6 : (int)(fmodf(sec * 1.3f, 1.0f) * 9));
    g.setClipWindow(0, oy, 128, 21 + oy);
    g.drawBox(ax - 1, ay - 4, 3, 7);
    g.drawTriangle(ax - 5, ay + 3, ax + 6, ay + 3, ax, ay + 9);
    g.setMaxClipWindow();
    g.drawHLine(ax - 10, 25 + oy, 21); g.drawVLine(ax - 10, 20 + oy, 5); g.drawVLine(ax + 10, 20 + oy, 5);
    snprintf(s, sizeof s, "%d%%", min(v.update, 100));
    g.setFont(u8g2_font_helvB14_tf);
    g.drawStr(38 + ox, 27 + oy, s);
    g.drawRFrame(4, 31 + oy, 120, 9, 4);
    int w = 116 * min(v.update, 100) / 100;
    for (int i = 0; i < w; i++) if ((i - (int)(sec * 24) + 2400000) % 8 < 6) g.drawVLine(6 + i, 33 + oy, 5);
    if (v.updName[0]) snprintf(s, sizeof s, "v" FW_NAME " > v%s", v.updName);
    else snprintf(s, sizeof s, "From v" FW_NAME);
    g.setFont(u8g2_font_5x8_tf); center(s, 51);
    g.setFont(u8g2_font_4x6_tf); g.drawStr(ox, 62 + oy, "Do not unplug");
    owner();
  }
};
