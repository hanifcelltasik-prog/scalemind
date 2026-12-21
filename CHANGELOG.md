# Changelog — ScaleMind

Semua perubahan penting pada proyek **ScaleMind** (oleh **Samsara HomeLab**) dicatat di file ini.

Format mengikuti [Keep a Changelog](https://keepachangelog.com/id-ID/1.1.0/) dan penomoran versi mematuhi [Semantic Versioning 2.0.0](https://semver.org/).

## [1.0.0] - 2026-12-21
### Ditambahkan
- Identitas resmi aplikasi **ScaleMind** oleh **Samsara HomeLab** (`applicationId`: `com.samsarahomelab.scalemind`).
- Sumber kebenaran versi tunggal melalui `version.properties` dengan injeksi otomatis ke Gradle `BuildConfig` (`VERSION_NAME`, `VERSION_CODE`, `DEVELOPER_NAME`, `APP_BRAND_NAME`, `GIT_COMMIT`).
- Kartu **Tentang / About** pada **Settings → General** (EN/ID) yang menampilkan nama aplikasi, versi, commit build, `applicationId`, dan pengembang.
- Ikon peluncur Android adaptif (*Companion Node + Scale Graphic*) untuk API 23–35 lengkap dengan dukungan *Material You Monochrome* (API 33+) dan arsip aset brand di `docs/brand/`.
- Dokumentasi alur *branching* & *release tagging* di `VERSIONING.md`.
- Baseline penuh rilis pertama ScaleMind: 4-cluster workspace (*Assistant*, *Cockpit*, *Commerce*, *Library*), proactive scale intelligence, recipe runner, smart audio beep engine, offline AI trainer, serta dukungan EN/ID dan tema *Daylight Silver* / *Darkroom Carbon*.

### Diubah
- Label aplikasi `ScaleMind AI` diseragamkan menjadi `ScaleMind` di Android Launcher, topbar, ekspor struk/rekap/snapshot, mini AI dock, clipboard, dan README.

[1.0.0]: https://github.com/hanifcelltasik-prog/scalemind/releases/tag/v1.0.0
