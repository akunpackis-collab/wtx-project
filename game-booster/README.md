# Game Booster (Flutter + Kotlin + Shizuku)

Status: kode belum pernah di-compile maupun diuji di HP.

## Build
- PC: pasang Flutter 3.35.7 dan Android SDK, lalu
  `flutter pub get` dan `flutter build apk --release`.
  Hasil: `build/app/outputs/flutter-apk/app-release.apk`
- Tanpa PC: upload ISI folder ini ke repo GitHub (termasuk `.github`), buka tab
  Actions, jalankan "Build APK", unduh artifact `game-booster-apk`.

## Mengaktifkan Shizuku (tanpa root, Android 11+)
1. Pasang Shizuku dari Play Store atau shizuku.rikka.app.
2. Aktifkan Opsi pengembang (ketuk "Nomor build" 7 kali).
3. Di Opsi pengembang, aktifkan "Proses debug nirkabel" (perlu Wi-Fi).
4. Di Shizuku pilih Pairing, lalu di layar debug nirkabel pilih
   "Pasangkan dengan kode" dan masukkan kodenya di notifikasi Shizuku.
5. Kembali ke Shizuku, tekan Mulai.

Android 10 ke bawah: jalankan perintah ADB dari PC yang ditampilkan Shizuku.
Setelah reboot, Shizuku harus dimulai lagi. Di Xiaomi/POCO aktifkan juga
"USB debugging (Security settings)".

## Pakai
1. Buka Game Booster sekali, setujui dialog Shizuku, lalu aktifkan izin "Tampil di atas aplikasi lain".
2. SEBELUM membuka game: buka panel, ketuk "Kecualikan", centang aplikasi yang tidak boleh ditutup.
3. Buka game; boost berjalan otomatis dan dikembalikan saat game ditutup.
4. Panel: geser strip merah di tepi KIRI layar ke kanan (atau ketuk strip).
5. Tambah/hapus game: notifikasi > "Kelola game".

## Isi panel (hanya yang berhubungan dengan performa)
- TURBO: mode HEMAT/SEIMBANG/PERFORMA, batas FPS (sesuai Hz layar), ping boost,
  prioritas, auto cache, tutup paksa, monitor FPS kecil, profil per game, Jaga RAM,
  Optimasi game, Kunci Hz (HP di atas 60 Hz), RAM Boost manual, Kecualikan.
- SISTEM: animasi 0, senyap, blok popup, matikan scan Wi-Fi/BLE, serta (hanya jika HP
  mendukung) driver GPU, Wi-Fi cepat, hemat daya off, adaptive battery off.
- Panel kiri (layar landscape): RAM, baterai, suhu, ping, CPU, FPS, jitter, packet loss.

## Cara kerjanya (dibuat hemat)
- Boost dikirim sekali saat game dibuka; tutup paksa + hapus cache sekali saat itu juga.
- Jaga RAM hanya bertindak jika RAM bebas < 600 MB (dicek tiap ~1 menit).
- FPS, CPU, ping hanya diukur saat panel terbuka atau monitor kecil aktif.
- Semua setelan yang diubah dicadangkan sekali lalu dipulihkan saat game ditutup.

## Dihapus di v14
Rekam layar, screenshot, crosshair, filter mata, alarm suhu/baterai/rehat, riwayat,
kontrol Wi-Fi/Bluetooth, kecerahan/volume/rotasi, server ping, getar/suara sentuh/night light.

## Yang perlu diketahui
- Tutup paksa: app yang dihentikan tidak mengirim notifikasi/alarm sampai dibuka lagi. App yang tampil,
  punya foreground service, dipakai 5 menit terakhir, dan daftar pengecualian dilewati. Jika status tidak terbaca,
  tidak ada yang ditutup.
- Auto cache: hanya folder cache di penyimpanan bersama milik app lain; game aktif dilewati.
- Ping boost: hanya menahan data latar app lain di data seluler/berkuota.
- Prioritas: penanda aktif dan bebas hemat baterai, bukan prioritas CPU.
- Batas FPS hanya membatasi, tidak menaikkan FPS; sebagian game mengabaikan.
- FPS bisa tampil "--" di sebagian HP/game.
- Rekam: maksimal 3 menit, tanpa suara. Crosshair bisa melanggar aturan game.
- Tanpa root tidak ada: overclock, governor, kontrol kipas, suhu CPU/GPU, voice changer untuk game lain.

Status: kode belum pernah diuji di HP. Build lewat GitHub Actions; kirim log error jika ada.
