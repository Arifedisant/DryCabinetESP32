# Dry Cabinet ESP32

Memperbaiki lemari kering kamera **Andbon AD-80S** yang mengeringkan terus, memakai ESP32, layar OLED, dan aplikasi Android.

*A repair and upgrade for an over-drying camera dry cabinet: ESP32 controller, OLED screen, Android app. Documentation is in Indonesian; the screen and app are in English.*

Papan kontrol bawaannya rusak: disetel 42%, kelembapannya turun sampai 36%. Alat ini memutus perintah pengeringnya di 42% dan menyambungkannya lagi di 45%.

## Fitur

- Layar OLED: kelembapan, suhu, jam, animasi embun, status kipas dan lampu
- Aplikasi Android: grafik 24 jam sampai 30 hari, setelan, tes relay, peringatan
- Lampu menyala sendiri saat pintu dibuka, layar mati saat jam malam
- Update program lewat WiFi, kembali ke versi lama kalau versi baru gagal
- Bekerja di WiFi rumah saja, tanpa server luar
- Kalau ESP32 mati, lemari kembali bekerja seperti bawaannya

## Isi

| Folder | Isi |
|---|---|
| [Dokumen/Bahan.md](Dokumen/Bahan.md) | Daftar komponen dan alat |
| [Dokumen/Shop Manual.md](Dokumen/Shop%20Manual.md) | Buku servis: pemasangan, pengujian, mencari gangguan |
| [Wiring 1](Dokumen/Wiring%201%20Kontrol.png) dan [Wiring 2](Dokumen/Wiring%202%20Daya%20dan%20Relay.png) | Wiring diagram (PNG dan SVG) |
| [Program ESP32/DryCabinet](Program%20ESP32/DryCabinet) | Program ESP32 (Arduino) |
| [Aplikasi Android](Aplikasi%20Android) | Kode aplikasi (Kotlin, Jetpack Compose) |
| [APK](APK) | Aplikasi siap pasang |

Mulai dari [Shop Manual](Dokumen/Shop%20Manual.md).

![Wiring daya dan relay](Dokumen/Wiring%202%20Daya%20dan%20Relay.png)

## Status

Masih dalam masa percobaan. Lemari **belum terbukti** bertahan di 42 sampai 45%, jadi pakai dengan pengawasan. Risiko pada kamera dan listrik ditanggung pemakai.

## Membangun sendiri

- **ESP32:** Arduino IDE, paket esp32 2.0.17, library U8g2, papan *DOIT ESP32 DEVKIT V1*
- **Android:** JDK 17 dan Android SDK 36, lalu `gradlew :app:assembleRelease` di folder `Aplikasi Android`
