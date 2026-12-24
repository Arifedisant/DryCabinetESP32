# Shop Manual: Dry Cabinet ESP32

Buku servis untuk lemari kering **Andbon AD-80S** yang pengendalinya dibantu ESP32.
Berlaku untuk firmware 1.0.12 dan aplikasi Android 1.3.0.

Daftar isi: [Status](#1-status) · [Spesifikasi](#2-spesifikasi) · [Cara kerja](#3-cara-kerja) · [Keselamatan](#4-keselamatan) · [Pemasangan](#5-pemasangan) · [Program](#6-memasang-program) · [WiFi dan HP](#7-menyambungkan-wifi-dan-hp) · [Pemakaian](#8-pemakaian) · [Pengujian](#9-pengujian) · [Gangguan](#10-mencari-gangguan) · [Nilai ukur](#11-nilai-ukur-acuan) · [Perawatan](#12-perawatan)

## 1. Status

Alat masih dalam masa percobaan. Sensor, layar, aplikasi, dan update lewat WiFi sudah berjalan.
**Belum terbukti:** lemari turun dan bertahan di 42 sampai 45%. Jangan tinggalkan kamera di dalam sebelum angkanya stabil beberapa hari.

## 2. Spesifikasi

| Bagian | Nilai |
|---|---|
| Lemari | Andbon AD-80S, 80 liter, 5 V 2 A, 8 W |
| Cara mengeringkan | Peltier mendinginkan sirip, uap air mengembun lalu menetes |
| Pengendali | ESP32 DevKit V1 |
| Sensor | SHT31, dibaca tiap 2 detik |
| Berhenti mengeringkan | 42% (bisa diatur 35 sampai 57%) |
| Mulai mengeringkan lagi | 45% (minimal 3% di atas batas berhenti, paling tinggi 60%) |
| Jeda antar pergantian | minimal 5 menit |
| Kipas | menyala selama mengeringkan, lalu 2 menit tiap 30 menit |
| Lampu otomatis | menyala di atas 47%, mati di 46% atau setelah 5 menit |
| Jam malam | 01.00 sampai 05.00: layar mati, lampu otomatis libur |
| Riwayat | satu titik tiap 12 menit, disimpan sekitar 31 hari |
| Jaringan | WiFi rumah 2,4 GHz, tanpa server luar |

## 3. Cara kerja

Kerusakan aslinya ada di papan kontrol lemari. Jalur perintah ke Peltier (**KANG**, kabel merah) macet di 5 V, jadi lemari mengeringkan terus walaupun target sudah tercapai. Papan daya dan Peltiernya masih bagus.

ESP32 tidak mengganti papan itu. Relay **K4** hanya memutus kabel perintahnya:

| Keadaan | K4 | Lemari |
|---|---|---|
| Kelembapan naik ke 45% | mati, COM tersambung ke NC | mengeringkan |
| Kelembapan turun ke 42% | menyala, COM lepas dari NC | berhenti |
| Sensor tidak terbaca lebih dari 10 detik | mati | mengeringkan seperti bawaannya |
| ESP32 mati | mati | mengeringkan seperti bawaannya |

Target bawaan lemari harus disetel **35%**. Kalau lebih tinggi, papan aslinya bisa berhenti lebih dulu.

Lampu otomatis baru siap setelah kelembapan pernah turun ke 46%. Karena itu lampu tidak menyala sendiri pada pemakaian pertama.

## 4. Keselamatan

1. Cabut semua adaptor sebelum menyentuh kabel.
2. **12 V tidak boleh masuk ke lemari, ESP32, relay, atau kipas.** Semuanya bekerja di 5 V.
3. Setel step down ke 5,0 sampai 5,1 V **sebelum** disambungkan ke alat.
4. Jangan pasang USB laptop dan 5 V step down bersamaan.
5. OLED dan sensor memakai **3V3**. VCC relay memakai **5 V**.
6. Air menetes dari sirip Peltier. Jauhkan papan dan sambungan kabel dari jalur airnya.

## 5. Pemasangan

Gambar: [Lembar 1, kabel kontrol](Wiring%201%20Kontrol.png) dan [Lembar 2, daya dan relay](Wiring%202%20Daya%20dan%20Relay.png).

![Lembar 1](Wiring%201%20Kontrol.png)

![Lembar 2](Wiring%202%20Daya%20dan%20Relay.png)

### 5.1 Daya
1. Sambungkan adaptor 12 V ke masukan step down.
2. Ukur keluarannya, setel ke 5,0 sampai 5,1 V, lalu cabut adaptor.
3. Bagi 5 V ke ESP32 `VIN`, relay `VCC`, dan `COM` K1. Satukan semua GND.

### 5.2 Layar OLED

| OLED | VSS | VDD | SCLK | SDA | RES | DC | CS |
|---|---|---|---|---|---|---|---|
| ESP32 | GND | 3V3 | D18 | D23 | D4 | D17 (TX2) | D5 |

### 5.3 Sensor SHT31

| Sensor | VIN | GND | SDA / RH | SCL / T | AD, AL |
|---|---|---|---|---|---|
| ESP32 | 3V3 | GND | D21 | D22 | kosong |

Letakkan di tengah lemari, jauh dari sirip Peltier dan tidak tertiup kipas langsung.

### 5.4 Relay

| Relay | Pin | Fungsi | Kontak yang dipakai |
|---|---|---|---|
| K1 | IN1 ke D25 | Kipas | COM dan NO |
| K2 | IN2 | kosong | - |
| K3 | IN3 ke D33 | Lampu | COM dan NO |
| K4 | IN4 ke D26 | Pengering | COM dan **NC** |

Jumper kuning antara `VCC` dan `JD-VCC` **tetap dipasang**, dan `VCC` diberi 5 V.

### 5.5 Kabel pengering (K4)
1. Cabut adaptor lemari.
2. Cari soket 3 kabel (J5) antara papan kontrol dan papan daya: merah, putih, hitam.
3. Potong **hanya kabel merah**. Kabel putih adalah +5 V dan hitam adalah GND.
4. Sambungkan kedua ujung merah ke `COM` dan `NC` K4.
5. Dengan listrik mati, kedua kabel itu harus **bunyi** saat diuji sambungannya dengan multimeter. Kalau tidak, salah satunya terpasang di NO.

### 5.6 Kipas (K1)
5 V ke `COM`, `NO` ke kabel merah kipas, kabel hitam kipas ke GND.

### 5.7 Lampu (K3)
K3 dipasang **sejajar** dengan saklar asli lampu. Ukur dulu: kedua kabel K3 harus berasal dari jalur saklar yang sama.
**Plus dan minus lampu yang dipasang di K3 akan korsleting saat relay menyala.**

## 6. Memasang program

Pertama kali lewat USB, setelah itu cukup lewat aplikasi.

1. Pasang Arduino IDE, paket papan **esp32 by Espressif 2.0.17**, dan library **U8g2**.
2. Buka `Program ESP32/DryCabinet/DryCabinet.ino`.
3. Ganti nama `OWNER` di `Config.h`. Nama itu tampil di pojok kanan bawah layar.
4. Pilih papan **DOIT ESP32 DEVKIT V1**, lalu Upload. Kalau gagal tersambung, tahan tombol `BOOT` saat proses dimulai.
5. Pasang aplikasi dari folder `APK`, atau bangun sendiri dari `Aplikasi Android`.

Update berikutnya: naikkan `FW_CODE` dan `FW_NAME`, bangun programnya, salin hasil `.bin` ke `Aplikasi Android/app/src/main/assets/firmware.bin`, lalu pasang aplikasi baru. Tombol update muncul di **Settings > Firmware**. Versi baru yang tidak bertahan 30 detik otomatis kembali ke versi lama.

## 7. Menyambungkan WiFi dan HP

1. Kalau belum ada WiFi tersimpan, layar menampilkan **WiFi setup** beserta kata sandi 8 angka.
2. Buka aplikasi di dekat lemari dan masukkan kata sandi itu.
3. Pilih WiFi rumah (2,4 GHz) dan isi sandinya.
4. Masukkan 6 angka yang muncul di layar lemari. Kodenya berlaku 2 menit.

Satu lemari bisa dipakai paling banyak 5 HP. HP keenam menggantikan yang paling lama.
Ganti router atau sandi WiFi: tahan `BOOT` 5 detik. WiFi dan semua HP dilupakan, lalu ulangi dari langkah 1.

## 8. Pemakaian

| Di aplikasi | Isi |
|---|---|
| Now | Kelembapan, suhu, kipas, tombol lampu, saklar layar lemari |
| History | Grafik 24 jam, 7 hari, 30 hari |
| Test | Menyalakan relay satu per satu, kembali otomatis setelah 2 menit |
| Settings | Batas kelembapan, lampu, peringatan, kecerahan, jam malam, firmware |

- Tekan `BOOT` sebentar: layar mati atau nyala. Saat jam malam: layar menyala 1 menit.
- Setelah listrik menyala, layar selalu mulai dalam keadaan nyala.
- Peringatan di HP diperiksa sekitar tiap 15 menit, hanya saat HP ada di WiFi rumah.

## 9. Pengujian

Buka halaman **Test**, lalu cocokkan:

| Perintah | Yang harus terjadi |
|---|---|
| Fan On | K1 ceklek, kipas berputar |
| Light On | K3 ceklek, lampu menyala |
| Dehumidifier Off | K4 ceklek, sirip pelan-pelan tidak dingin lagi |
| Dehumidifier On | K4 ceklek, sirip dingin setelah beberapa menit |

Tekan **Back to automatic** setelah selesai.

Pemeriksaan logika tanpa beban: buka Serial Monitor 115200, kirim `t`. Semua baris harus `PASS`. Kirim `i` untuk melihat keadaan alat.

## 10. Mencari gangguan

| Gejala | Penyebab yang paling mungkin | Tindakan |
|---|---|---|
| OLED gelap, ESP32 menyala | VDD tidak di 3V3, atau kabel tertukar | Cocokkan 7 kabel dengan 5.2. Kabel 3V3 pernah salah masuk ke D23 |
| OLED gelap hanya pukul 01.00 sampai 05.00 | Jam malam | Normal. Atur di Settings > Night |
| Lampu indikator relay menyala, tidak ada bunyi ceklek | VCC relay hanya mendapat 3,3 V | Pindahkan VCC ke 5 V, jumper tetap terpasang |
| Lemari terus mengeringkan di bawah 42% | Kabel yang dipotong bukan KANG, atau K4 tidak ceklek | Ulangi 5.5, lalu tes K4 di halaman Test |
| Lemari tidak pernah mengeringkan | K4 di NO, atau target bawaan lemari terlalu tinggi | K4 ke NC, target bawaan 35% |
| Sirip tidak dingin | Tidak ada 5 V di KANG, atau Peltier rusak | Ukur sesuai bagian 11 |
| "No reading" | Kabel sensor lepas atau tertukar | Cek 5.3. VIN harus 3V3 |
| Lampu tidak menyala sendiri | Kelembapan belum pernah turun ke 46% | Normal pada pemakaian pertama |
| Kelembapan tidak turun | Pintu tidak rapat, atau siripnya tidak dingin | Periksa karet pintu, lalu sirip |
| "Not connected" di aplikasi | HP di WiFi lain, atau lemari mati | Pastikan WiFi sama dan alat berdaya |
| Program gagal di-upload | ESP32 tidak masuk mode unduh | Tahan `BOOT` saat upload dimulai |

## 11. Nilai ukur acuan

Hasil ukur pada satu unit. Pakai sebagai pembanding, bukan standar pabrik.

| Titik ukur | Hasil |
|---|---|
| Adaptor bawaan lemari | 5,26 V |
| Kabel Peltier (J4), Peltier terpasang | 4,11 V |
| Kabel Peltier (J4), Peltier dilepas | 9,11 V (penyebabnya belum diketahui) |
| KANG saat rusak, target sudah tercapai | tetap 5 V |
| KANG diputus | Peltier mati |

## 12. Perawatan

- **Tiap minggu:** buang air di penampung, pastikan jalur tetesnya tidak tersumbat.
- **Tiap bulan:** bersihkan debu di kipas dan sirip, cek karet pintu.
- **Tiap 6 bulan:** kencangkan terminal, raba adaptor dan step down (hangat wajar, panas tidak), bandingkan sensor dengan higrometer lain.
