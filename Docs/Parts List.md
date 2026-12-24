# Parts List

Everything used in this cabinet. Prices are left out because they change.

## Main parts

| Part | Qty | Requirement | Used for |
|---|---|---|---|
| Andbon AD-80S dry cabinet (80 L, 5 V 2 A) | 1 | Peltier and power board still work | The cabinet being repaired |
| ESP32 DevKit V1, 30 pins | 1 | ESP32-WROOM-32, 4 MB flash | Controller |
| SHT31 sensor (GY-SHT31) | 1 | I2C. SHT30 and SHT35 also work | Humidity and temperature |
| OLED 2.42 inch, 128×64 | 1 | SSD1309 chip in **SPI** mode (7 pins) | Screen |
| 4-channel relay board, 5 V | 1 | Active LOW, with a VCC/JD-VCC jumper | Drying, fan, light |
| 5 V DC fan | 1 | Small fan | Moves the air inside |
| 12 V 5 A adapter | 1 | Honest label, cable stays cool | Power for the controller side |
| 12 V 2 A adapter | 1 | Honest label, cable stays cool | Power for the cabinet |
| 12 V to 5 V step-down | 2 | 3 A continuous | One for ESP32, relays and fan, one for the cabinet |

The LED light and the Peltier are the originals. The original 5 V 2 A adapter also works for the cabinet; this build replaces it with a 12 V 2 A adapter and a step-down.

## Supplies

| Item | Note |
|---|---|
| Jumper wires, female-female and male-female | Control and sensor |
| Red and black stranded wire, 18 to 22 AWG | 5 V and GND lines |
| Heat shrink or electrical tape | Every joint |
| Screw terminals or connectors | Splitting 5 V and GND |
| Small enclosure and standoffs | Keeps the boards off metal |

## Tools

Multimeter, soldering iron, small screwdriver, cutter and wire stripper, USB data cable, a phone with Android 10 or later, and a computer for the first firmware upload.

## Before you buy

- **OLED:** some 2.42 inch modules ship in I2C mode (4 pins). This firmware needs SPI.
- **Relay board:** choose a *low level trigger* type.
- **Step-down:** advertised amps are often peak values. Look for 3 A continuous.
- **Sensor:** do not substitute a DHT11 or DHT22. The firmware only supports SHT3x.
