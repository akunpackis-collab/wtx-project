# WTX Tools Game

Gaming utility dan game booster Android (Kotlin, Jetpack Compose, min SDK 29). Semua logika berjalan lokal; tidak ada API AI dan tidak ada akun.

## Status: BELUM DIBUILD DAN BELUM DIUJI

Kode ditulis tanpa Android SDK dan tanpa akses jaringan, jadi **belum pernah dikompilasi atau dijalankan**. Versi dependensi (AGP 8.5.2, Kotlin 2.0.20, Compose BOM 2024.09.00, Shizuku 13.1.5) belum diverifikasi terhadap repositori. Lihat "Yang harus diuji" di bawah.

## Struktur

| Paket | Isi |
|---|---|
| `core` | `Privileged` (Root via `su`, Shizuku via refleksi), `ActivityLog` |
| `device` | `DeviceScanner` (capability scanner), `GpuReader`, `UsageAccess` |
| `games` | `GameDetector` (game terpasang, game foreground) |
| `monitor` | `MetricsSampler` (CPU, GPU, RAM, suhu, baterai, ping/jitter/loss, FPS) |
| `optimizer` | `Optimizer` + `Tweak` (snapshot, apply, verifikasi, rollback), `BackgroundManager` |
| `agent` | `AgentService` (Preparation/Gaming mode), `BootReceiver` |
| `overlay` | `OverlayController` (floating handle + sidebar) |
| `tools` | `ToolStore` (unduh + verifikasi SHA-256), `BackupManager` |

## Cara kerja optimasi

1. Agent mendeteksi game di foreground (Usage Access).
2. Sampel kondisi perangkat. Tweak hanya diterapkan bila ada alasan berbasis data (`reasonToApply`).
3. Nilai awal disimpan ke disk **sebelum** perubahan, sehingga bisa dipulihkan setelah crash/reboot.
4. Setelah 15 detik, suhu diperiksa; di atas 43 °C semua perubahan dibatalkan.
5. Saat game ditutup, semua perubahan dikembalikan dan log sesi dihapus.

Tanpa Root/Shizuku tidak ada optimasi sistem yang dijalankan; monitor tetap bekerja sebatas yang diizinkan Android.

## Format indeks Tool Store

```json
{ "tools": [ {
  "id": "crosshair-basic", "name": "Crosshair", "version": 1,
  "description": "Crosshair overlay", "minSdk": 29, "games": [],
  "url": "https://example.com/tools/crosshair-basic.json",
  "sha256": "<sha256 file modul>", "size": 512
} ] }
```

Modul adalah data JSON, bukan kode. Hash dihitung dengan `sha256sum berkas.json`.

## Yang belum ada

- Gradle wrapper (jalankan `gradle wrapper` sekali dengan jaringan).
- Eksekusi modul tools (crosshair, screen filter, touch indicator, timer): store dan penyimpanan sudah ada, **renderer overlay per tipe tool belum dibuat**.
- Katalog tools nyata dan hosting indeks.
- Penandatanganan indeks (Ed25519 butuh API 33+; di API 29 perlu library tambahan).
- Riset repo GitHub open-source (lisensi/aktivitas) belum dilakukan.
- Benchmark sebelum/sesudah: baru metrik sebelum/sesudah di `OptimizationResult`, belum ada UI benchmark.
- Screenshot analysis, update database game, penjelasan izin per-fitur yang lebih rinci.
- Tes unit dan tes instrumentasi.

## Yang harus diuji di perangkat

- Kompilasi dan build debug.
- `Privileged.runShizuku` (refleksi ke `Shizuku.newProcess`, private di API 13).
- Pembacaan FPS via `dumpsys SurfaceFlinger --latency` (format dan nama layer beda per perangkat).
- Pembacaan CPU `/proc/stat` (diblokir SELinux di banyak perangkat) dan GPU sysfs.
- Key `peak_refresh_rate`/`min_refresh_rate` (berlaku di sebagian OEM saja) dan `cmd power set-fixed-performance-mode-enabled`.
- Foreground service dari `BootReceiver` (Android 12+ membatasi).
- Overlay: touch, geser, pindah sisi, sidebar.
- `QUERY_ALL_PACKAGES` dapat ditolak kebijakan Google Play bila dipublikasikan di sana.
