# Bahan

Semua komponen yang dipakai pada lemari ini. Harga tidak dicantumkan karena berubah-ubah.

## Komponen utama

| Barang | Jumlah | Syarat | Dipakai untuk |
|---|---|---|---|
| Lemari kering Andbon AD-80S (80 L, 5 V 2 A) | 1 | Peltier dan papan dayanya masih bekerja | Lemari yang diperbaiki |
| ESP32 DevKit V1, 30 pin | 1 | ESP32-WROOM-32, flash 4 MB | Pengendali |
| Sensor SHT31 (GY-SHT31) | 1 | I2C. SHT30 dan SHT35 juga bisa | Kelembapan dan suhu |
| Layar OLED 2,42 inci 128×64 | 1 | Chip SSD1309, mode **SPI** (7 pin) | Layar |
| Papan relay 4 kanal 5 V | 1 | Aktif saat LOW, ada jumper VCC dan JD-VCC | Pengering, kipas, lampu |
| Kipas DC 5 V | 1 | Kipas kecil | Meratakan udara di dalam |
| Adaptor 12 V 5 A | 1 | Label asli, kabel tidak panas | Sumber daya alat |
| Step down 12 V ke 5 V | 1 | Kuat 3 A terus-menerus | Daya ESP32, relay, dan kipas |

Lampu LED dan Peltier memakai bawaan lemari. Adaptor 5 V 2 A bawaan tetap dipakai untuk lemarinya.

## Pendukung

| Barang | Keterangan |
|---|---|
| Kabel jumper female-female dan male-female | Kontrol dan sensor |
| Kabel serabut merah dan hitam, 18 sampai 22 AWG | Jalur 5 V dan GND |
| Selongsong bakar atau isolasi listrik | Semua sambungan kabel |
| Terminal sekrup atau konektor | Membagi 5 V dan GND |
| Kotak kecil dan spacer | Papan tidak menempel ke logam |

## Alat

Multimeter, solder, obeng kecil, tang potong dan kupas, kabel USB data, HP Android 10 ke atas, dan komputer untuk pemasangan program pertama.

## Yang perlu dicek saat membeli

- **OLED:** beberapa modul 2,42 inci dijual dalam mode I2C (4 pin). Program ini memerlukan mode SPI.
- **Relay:** pilih yang aktif saat LOW (*low level trigger*).
- **Step down:** angka ampere di iklan sering angka puncak. Cari yang kuat 3 A terus-menerus.
- **Sensor:** jangan diganti DHT11 atau DHT22. Programnya khusus SHT3x.
