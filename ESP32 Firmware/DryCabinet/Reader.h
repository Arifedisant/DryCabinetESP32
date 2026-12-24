// SHT30/SHT31/SHT35 over I2C, no extra library, never blocks the animation.
#pragma once
#include <Arduino.h>
#include <Wire.h>

class Reader {
 public:
  float rh = NAN, temp = NAN;

  void begin(int sda, int scl) {
    _sda = sda; _scl = scl;
    Wire.begin(sda, scl, 100000);
    Wire.setTimeOut(20);
  }

  bool valid(uint32_t now) const { return _ever && now - _tGood < 10000; }

  // Call often. true = new reading.
  bool poll(uint32_t now) {
    if (!_waiting) {
      if (now - _tAsk < 2000) return false;
      _tAsk = now;
      if (_addr == 0 && !find()) return false;
      if (!command(0x2400)) { fail(); return false; }
      _waiting = true;
      return false;
    }
    if (now - _tAsk < 20) return false;
    _waiting = false;
    uint8_t b[6];
    if (Wire.requestFrom(_addr, (uint8_t)6) != 6) { fail(); return false; }
    for (auto &x : b) x = Wire.read();
    if (crc(b) != b[2] || crc(b + 3) != b[5]) { fail(); return false; }
    float t = -45.0f + 175.0f * ((b[0] << 8) | b[1]) / 65535.0f;
    float h = 100.0f * ((b[3] << 8) | b[4]) / 65535.0f;
    if (t < -20 || t > 80) { fail(); return false; }
    // Light smoothing; restart from the raw value after a gap.
    bool keep = valid(now);
    rh = keep ? rh + (h - rh) * 0.3f : h;
    temp = keep ? temp + (t - temp) * 0.3f : t;
    _ever = true; _tGood = now; _fails = 0;
    return true;
  }

 private:
  int _sda = 21, _scl = 22;
  uint8_t _addr = 0, _fails = 0;
  bool _waiting = false, _ever = false;
  uint32_t _tAsk = 0, _tGood = 0;

  bool command(uint16_t p) {
    Wire.beginTransmission(_addr);
    Wire.write(p >> 8); Wire.write(p & 0xFF);
    return Wire.endTransmission() == 0;
  }
  bool find() {
    for (uint8_t a : {0x44, 0x45}) {
      Wire.beginTransmission(a);
      if (Wire.endTransmission() == 0) { _addr = a; return true; }
    }
    return false;
  }
  void fail() {
    if (++_fails < 3) return;
    _fails = 0; _addr = 0;               // look for the chip again on a fresh bus
    Wire.end();
    Wire.begin(_sda, _scl, 100000);
    Wire.setTimeOut(20);
  }
  static uint8_t crc(const uint8_t *d) {
    uint8_t c = 0xFF;
    for (int i = 0; i < 2; i++) {
      c ^= d[i];
      for (int k = 0; k < 8; k++) c = (c & 0x80) ? (c << 1) ^ 0x31 : c << 1;
    }
    return c;
  }
};
