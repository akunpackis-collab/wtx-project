# WTX Tools Game

Game booster otomatis untuk Android 10+ (Kotlin + inti Rust). Tanpa akun, tanpa AI/cloud; semua keputusan memakai aturan lokal.

## Cara pakai
1. Buka aplikasi. Izin yang kurang diminta satu per satu (overlay, usage access, notifikasi, abaikan penghematan baterai).
2. Setelah lengkap, layar menutup sendiri dan layanan berjalan di latar belakang (mulai otomatis setelah reboot).
3. Buka game: panel melayang muncul di tepi layar (geser naik/turun, seret ke sisi lain untuk pindah). Ketuk untuk membuka panel: tab **Info** (monitor + status boost) dan **Game Tools** (crosshair).

## Boost
| Kapan | Apa | Butuh |
|---|---|---|
| Game dibuka | Tutup proses background aplikasi pihak ketiga, bersihkan page cache RAM | background: tidak ada; RAM cache: Root |
| Game ditutup (maks. sekali per 6 jam, tidak saat baterai < 15%) | Hapus cache semua aplikasi, hapus file sampah | Root atau Shizuku |

- Proses background ditutup dengan `killBackgroundProcesses` (bukan force-stop), jadi notifikasi chat tetap masuk. Launcher, keyboard, layanan aksesibilitas, layanan sistem, dan game aktif tidak disentuh.
- File sampah: `*.tmp`/`*.temp` > 1 hari, `*.log` > 7 hari, `.thumbdata*`, folder `.thumbnails`, di luar folder `Android/`. Foto, video, dokumen, dan unduhan tidak disentuh.
- Hasil boost ditampilkan dari ukuran nyata (RAM bebas sebelum/sesudah, ruang penyimpanan bebas), bukan klaim FPS.
- Cache aplikasi yang dihapus akan dibuat ulang, sehingga pembukaan pertama aplikasi tersebut bisa sedikit lebih lambat.

## Struktur
`boost/` (Booster, BoostService, BootReceiver) • `overlay/` (PanelController, Crosshair) • `monitor/` (MetricsSampler) • `games/` • `core/` (Privileged Root/Shizuku, NativeCore) • `rust/` (wtx-core parser + SHA-256, wtx-jni).

## Status
Build debug lulus di GitHub Actions. **Belum diuji di perangkat.** Yang paling mungkin bermasalah: akses Shizuku (refleksi), FPS dari SurfaceFlinger, baca CPU/GPU (sering diblokir Android), `pm trim-caches`, dan start layanan setelah boot di Android 12+.

## WTX AI Agent (modul `:agent`)

Aplikasi chat + agent terpisah (package `com.wtx.aiagent`, Android 8+, arm64/armv7).

- **Protokol:** OpenAI-compatible (`/chat/completions`), Anthropic (`/messages`), Google Gemini (`streamGenerateContent`). Layanan lain bisa dipakai bila kompatibel dengan salah satunya.
- **Endpoint kustom:** base URL atau URL lengkap, header tambahan (`{key}` diganti API key).
- **Agent:** waktu, kalkulator, catatan lokal, dan HTTP GET (mati secara bawaan; alamat lokal/privat diblokir).
- **Keamanan:** API key dienkripsi dengan AndroidKeyStore. HTTP tanpa TLS diizinkan untuk server lokal; jangan kirim API key lewat `http://` ke jaringan yang tidak dipercaya.
- **Inti Rust:** `rust/agent-core` (SSE, decoder, JSON, kalkulator) dengan tes unit; jembatan di `rust/agent-jni`.

Belum ada: lampiran gambar/file, tabel Markdown, `thoughtSignature` Gemini (model Gemini yang mewajibkannya bisa menolak pemanggilan alat).
