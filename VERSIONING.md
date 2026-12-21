# Kebijakan Version Control & Rilis — ScaleMind

Dokumen ini mendefinisikan standar **version control**, strategi **branching**, **Conventional Commits**, serta prosedur **rilis SemVer 2.0.0** untuk **ScaleMind** oleh **Samsara HomeLab**.

---

## 1. Identitas & Sumber Kebenaran Versi

- **Nama Aplikasi:** `ScaleMind`
- **Developer:** `Samsara HomeLab`
- **Android `applicationId`:** `com.samsarahomelab.scalemind`
- **Sumber Kebenaran Versi:** [`version.properties`](version.properties)

```properties
VERSION_MAJOR=1
VERSION_MINOR=0
VERSION_PATCH=0
VERSION_CODE=1
```

Gradle (`android/app/build.gradle.kts`) membaca langsung `version.properties` dan hash commit `git rev-parse --short HEAD` ke `BuildConfig` sehingga aplikasi, UI **Settings → General → About**, dan artefak APK/AAB selalu sinkron.

> **Catatan:** Jangan mengubah `versionName` atau `versionCode` secara langsung di `build.gradle.kts`. Selalu ubah melalui `version.properties`.

---

## 2. Semantic Versioning (`MAJOR.MINOR.PATCH`)

| Komponen | Kapan Dinaikkan | Contoh |
|---|---|---|
| `MAJOR` | Perubahan besar tidak kompatibel mundur (migrasi schema DB breaking, protokol baru breaking, perubahan besar `applicationId`). | `1.0.0` → `2.0.0` |
| `MINOR` | Fitur baru yang kompatibel mundur (layar baru, mode AI baru, kemampuan proaktif baru). | `1.0.0` → `1.1.0` |
| `PATCH` | Perbaikan bug, penyempurnaan UI/teks, atau peningkatan performa kecil. | `1.0.0` → `1.0.1` |
| `VERSION_CODE` | **Wajib naik +1** setiap rilis APK/AAB baru (monoton naik untuk pembaruan Android). | `1` → `2` → `3` |

---

## 3. Strategi Branching

```text
main ────────────●────────────────────●──────────●─── (Selalu stabil, siap rilis, bertag vX.Y.Z)
                  \                  /          /
feat/<nama>        ●───●────────────/          /      (Fitur baru dari main)
fix/<nama>          \              /          /       (Perbaikan bug non-darurat)
release/vX.Y.Z       ●────────────●          /        (Persiapan rilis: bump versi, QA, changelog)
hotfix/vX.Y.Z                     ●─────────●         (Perbaikan darurat dari tag rilis di main)
```

| Branch | Tujuan | Sumber | Merge ke |
|---|---|---|---|
| `main` | Branch rilis utama yang selalu lolos verifikasi & tes. Setiap rilis diberi *annotated tag* `vX.Y.Z`. | — | — |
| `feat/<slug>` | Pengembangan fitur baru (contoh: `feat/export-csv`). | `main` | `main` (via PR / fast-forward) |
| `fix/<slug>` | Perbaikan bug atau regresi (contoh: `fix/ble-reconnect`). | `main` | `main` |
| `release/vX.Y.Z` | Pembekuan fitur, pembaruan `version.properties` & `CHANGELOG.md`, QA akhir. | `main` | `main` (+ tag `vX.Y.Z`) |
| `hotfix/vX.Y.Z` | Perbaikan kritis langsung dari versi produksi. | tag di `main` | `main` (+ tag `vX.Y.Z`) |

---

## 4. Konvensi Commit (Conventional Commits)

Format: `<type>(<scope>): <ringkasan singkat>`

- `feat`: fitur baru
- `fix`: perbaikan bug
- `docs`: perubahan dokumentasi
- `style`: format kode / aset visual tanpa ubah logika
- `refactor`: perubahan struktur kode tanpa ubah perilaku
- `test`: penambahan atau pembaruan unit test
- `chore`: pembaruan konfigurasi build, dependency, versioning, atau CI
- `release`: commit penanda rilis (`release: v1.0.0`)

Contoh:
- `feat(commerce): add smart vessel deduction badge`
- `fix(scale-link): guard checksum framing on split packets`
- `chore(release): prepare ScaleMind v1.1.0`

---

## 5. Checklist Membuat Rilis Baru

1. Buat branch rilis: `git checkout -b release/vX.Y.Z`
2. Naikkan versi di `version.properties` (`VERSION_MAJOR/MINOR/PATCH` dan `VERSION_CODE + 1`).
3. Pindahkan perubahan relevan ke bagian `[X.Y.Z]` di `CHANGELOG.md`.
4. Jalankan verifikasi wajib:
   ```powershell
   python scripts/validate_telemetry.py
   python scripts/verify_metrology_math.py
   cd android
   gradle :core:scale-link:testDebugUnitTest :core:ai:testDebugUnitTest :app:assembleDebug
   ```
5. Merge ke `main` dan buat *annotated tag*:
   ```powershell
   git tag -a vX.Y.Z -m "ScaleMind vX.Y.Z — Samsara HomeLab"
   ```
6. Push branch & tag saat siap dipublikasikan:
   ```powershell
   git push origin main --tags
   ```
