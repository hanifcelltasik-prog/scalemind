# Skematik Hardware & Panduan Wiring — ScaleMind AI (`Scale-SamHL32D`)

> **Sumber Kebenaran Pinout:** [`firmware/main/include/board_pins.h`](../../firmware/main/include/board_pins.h) (`fw v1.3.0`, Dual-Core AMP)  
> **Generator Deterministik:** [`scripts/generate_hardware_docs.py`](../../scripts/generate_hardware_docs.py)  
> **BOM & Netlist CSV:** [`scalemind_bom_netlist.csv`](scalemind_bom_netlist.csv)

---

## 1. Skematik Elektronik Profesional (IEEE/IEC CAD, ISO A3)

- **Vektor (Siap Cetak A3/A4):** [`scalemind_schematic_pro.svg`](scalemind_schematic_pro.svg)
- **Pratinjau Resolusi Tinggi (PNG):** [`scalemind_schematic_pro.png`](scalemind_schematic_pro.png)

![Skematik Elektronik ScaleMind AI](scalemind_schematic_pro.png)

---

## 2. Diagram Wiring Hardware Realistis (Top-Down Pin-to-Pin)

- **Vektor SVG:** [`scalemind_wiring_realistic.svg`](scalemind_wiring_realistic.svg)
- **Pratinjau Resolusi Tinggi (PNG):** [`scalemind_wiring_realistic.png`](scalemind_wiring_realistic.png)

![Diagram Wiring Realistis ScaleMind AI](scalemind_wiring_realistic.png)

---

## 3. Tabel Pinout Keras (Wajib Cocok 100% dengan Firmware)

| Fungsi / Sinyal | Pin ESP32 DevKit V1 (30-Pin) | Komponen Tujuan | Konfigurasi & Catatan Teknis |
| :--- | :--- | :--- | :--- |
| **`HX711_DOUT`** | **`GPIO 26` (`D26`)** | Modul HX711 `DT` | Input `NEGEDGE` ISR (Core 1), *weak internal pull-up* aktif untuk deteksi kabel putus |
| **`HX711_SCK`** | **`GPIO 25` (`D25`)** | Modul HX711 `SCK` | Output *push-pull* (Core 1) |
| **`DS18B20_DQ`** | **`GPIO 16` (`RX2`)** | Probe DS18B20 (Kuning) | RMT 1-Wire *open-drain* (Core 0), **wajib `R1 4.7 kΩ` pull-up ke `3V3`** |
| **`LED_BT_STATUS`** | **`GPIO 2` (`D2`)** | `R2 330 Ω` → `D1` Biru → `GND` | Output *Active-HIGH*; terhubung pula ke LED biru *onboard* DevKit V1 |
| **`LED_TEMP_PROBE`** | **`GPIO 15` (`D15`)** | `R3 330 Ω` → `D2` Hijau → `GND` | Output *Active-HIGH*; **strapping pin MTDO** (jangan ditarik LOW kuat saat boot) |
| **`BTN_INTERACT`** | **`GPIO 27` (`D27`)** | `SW1` → `GND` + **`R4 10 kΩ` ke `3V3`** | *Active-LOW*, *internal pull-up* **DIMATIKAN** (`GPIO_PULLUP_DISABLE`). `R4` **WAJIB** |
| **`3V3`** | **`3V3`** | HX711 `VCC`, DS18B20 `VDD` (Merah), `R1`, `R4` | Tambahkan decoupling `C1 100 nF` + `C2 47 µF` dekat rail HX711 |
| **`GND`** | **`GND`** | HX711 `GND`, DS18B20 `GND` (Hitam), `SW1`, `D1`/`D2` | Terapkan *star-grounding* ke satu titik `GND` ESP32 |

### Koneksi Load Cell 4-Kabel (TAL220 / YZC-131) ke Modul HX711 Hijau

| Warna Kabel | Fungsi | Pad HX711 |
| :--- | :--- | :--- |
| **Merah** | Excitation (+) | **`E+`** |
| **Hitam** | Excitation (−) | **`E-`** |
| **Putih** | Channel A Signal (−) | **`A-`** |
| **Hijau** | Channel A Signal (+) | **`A+`** |
| — | Channel B | **`B-` / `B+` (NC / tidak dipakai)** |

---

## 4. Modifikasi Wajib Modul HX711 PCB Hijau Pasaran Indonesia (10 SPS → 80 SPS)

Modul HX711 **PCB Hijau** standar yang umum dijual di Indonesia memiliki **Pin 15 (`RATE`)** pada IC SOP-16 yang secara pabrik terhubung ke **GND** (`10 SPS`).

1. Cari titik **Pin 15 (`RATE`)** pada IC `HX711` SOP-16 (sisi kanan, pin ke-2 dari atas / sebelah Pin 16 `DVDD`).
2. **Angkat hati-hati** kaki Pin 15 dari pad PCB atau potong jalur tembaga tipis yang menuju ke GND.
3. **Jumper** Pin 15 (`RATE`) ke **Pin 16 (`DVDD`)** atau rail `VCC` (3.3V).
4. Setelah boot, kirim perintah `{"cmd":"CAL_STATUS"}\r\n` untuk memastikan field `"sps":80` terdeteksi otomatis oleh firmware Core 1.

---

## 5. Opsi Catu Daya HX711 (`3V3` Aman vs `5V` Alternatif)

- **Mode Utama (Direkomendasikan): `VCC = 3V3`**  
  Sinyal `DT` langsung berada pada level logika 3.3V sehingga aman dihubungkan ke `GPIO 26` tanpa komponen tambahan.
- **Mode Alternatif: `VCC = 5V` (`VIN`)**  
  Memberikan tegangan eksitasi jembatan load cell lebih besar, tetapi **WAJIB** memasang *voltage divider* pada jalur `DT → GPIO 26`:
  - `R5 = 1 kΩ` (seri dari `HX711 DT` ke `GPIO 26`)
  - `R6 = 2 kΩ` (dari `GPIO 26` ke `GND`)
  - Tegangan ke ESP32: `Vout = 5V × (2k / (1k + 2k)) = 3.33V` (aman).

---

## 6. Bill of Materials (BOM) Ringkas — Pasaran Indonesia

| Ref | Komponen | Qty | Keterangan |
| :--- | :--- | :---: | :--- |
| `U1` | ESP32 DevKit V1 (ESP-WROOM-32, 30-Pin, 4 MB Flash) | 1 | Dual-Core AMP, BT Classic SPP + BLE |
| `U2` | Modul HX711 PCB Hijau (SOP-16) | 1 | Modifikasi Pin 15 `RATE` ke `VCC` (80 SPS) |
| `J1` | Load Cell Bar TAL220 / YZC-131 (1 / 5 / 10 kg) | 1 | 4-kabel (Merah/Hitam/Putih/Hijau) |
| `J2` | Probe Suhu DS18B20 Waterproof Stainless | 1 | Opsional (RMT 1-Wire) |
| `SW1` | Tactile Push Button 6×6 mm | 1 | SHORT=PTT, DOUBLE=TARE, LONG=PAIR |
| `D1` / `D2` | LED 5 mm Biru & Hijau | 2 | Indikator BT & Probe Suhu |
| `R1` | Resistor `4.7 kΩ` 1/4W 1% | 1 | Pull-up eksternal DS18B20 `DQ` |
| `R2`, `R3` | Resistor `330 Ω` 1/4W 1% | 2 | Pembatas arus LED `D1` & `D2` |
| `R4` | Resistor `10 kΩ` 1/4W 1% | 1 | **WAJIB** pull-up eksternal tombol `GPIO 27` |
| `R5`, `R6` | Resistor `1 kΩ` & `2 kΩ` 1/4W | 2 | Opsional (hanya jika suplai HX711 `5V`) |
| `C1` | Kapasitor Keramik `100 nF` (`104`) | 1 | Decoupling rail `3V3` dekat HX711 |
| `C2` | Kapasitor Elektrolit `47 µF / 16 V` | 1 | Peredam ripple RF BT pada rail `3V3` |
| `C3` | Kapasitor Keramik `100 nF` | 1 | Opsional *hardware debounce* paralel `SW1` |

---

## 7. Checklist Pengujian Sebelum Menyalakan Daya

1. **Uji Kontinuitas Multimeter (Daya OFF)**: Pastikan tidak ada *short circuit* antara `3V3` dan `GND`.
2. **Cek Polaritas `R4` (`10 kΩ`) & `R1` (`4.7 kΩ`)**: Kedua resistor wajib terhubung ke `3V3`, bukan ke `GND`.
3. **Cek Jalur `HX711 DT`**: Jika menggunakan `5V`, pastikan `R5 (1 kΩ)` + `R6 (2 kΩ)` sudah terpasang sebelum kabel dihubungkan ke `GPIO 26`.
4. **Cek Load Cell**: Pastikan tidak ada kabel yang terkelupas atau menyentuh rangka aluminium.
5. **Regenerasi Dokumentasi** (bila ada revisi di masa depan):
   ```powershell
   python scripts/generate_hardware_docs.py
   python scripts/generate_kicad_project.py
   ```

---

## 8. Proyek Native KiCad 9.0 (Terverifikasi ERC 0 Error)

- **Project File:** [`kicad/ScaleMindAI.kicad_pro`](kicad/ScaleMindAI.kicad_pro)
- **Skematik Native (KiCad 9.0.6, self-contained `lib_symbols`):** [`kicad/ScaleMindAI.kicad_sch`](kicad/ScaleMindAI.kicad_sch)
- **Ekspor Resmi KiCad:** [`kicad/ScaleMindAI.pdf`](kicad/ScaleMindAI.pdf) · [`kicad/ScaleMindAI.svg`](kicad/ScaleMindAI.svg) · [`kicad/ScaleMindAI_bom.csv`](kicad/ScaleMindAI_bom.csv)
- **Skrip Generator:** [`scripts/generate_kicad_project.py`](../../scripts/generate_kicad_project.py)
- **Hasil ERC `kicad-cli 9.0.6`:** **`0 errors`**, `30 warnings` (hanya `lib_symbol_mismatch` / `lib_symbol_issues` karena simbol ditanam *self-contained* agar langsung terbuka di KiCad 9 mana pun tanpa missing library).

### PCB 2-Layer (80 × 60 mm, FR-4, DRC 0 Error / 0 Unconnected)
- **Layout Native KiCad:** [`kicad/ScaleMindAI.kicad_pcb`](kicad/ScaleMindAI.kicad_pcb)
- **Laporan DRC:** [`kicad/ScaleMindAI_drc.json`](kicad/ScaleMindAI_drc.json) (`0 errors`, `0 unconnected`, `21 warnings` *lib_footprint_mismatch/issues*)
- **Ekspor PDF Layout:** [`kicad/ScaleMindAI_pcb.pdf`](kicad/ScaleMindAI_pcb.pdf)
- **Model 3D STEP:** [`kicad/ScaleMindAI.step`](kicad/ScaleMindAI.step)
- **Gerbers + Excellon Drill (Siap Cetak Fab):** [`kicad/gerbers/`](kicad/gerbers/) (`GTL`, `GBL`, `GTS`, `GBS`, `GTP`, `GBP`, `GTO`, `GBO`, `GM1`, `DRL`, `gbrjob`)
- **Skrip Generator PCB:** [`scripts/generate_kicad_pcb.py`](../../scripts/generate_kicad_pcb.py)
