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
1. Buka Game Booster sekali, setujui dialog Shizuku. Setelah itu tidak ada tampilan app lagi.
2. SEBELUM membuka game: tarik notifikasi, pilih "Pengecualian", centang aplikasi yang tidak boleh ditutup.
3. Buka game; boost berjalan otomatis. Buka panel: geser ke atas dari tepi bawah layar
   (atau ketuk garis merah kecil di sana). Landscape: dua sayap (status di kiri, tombol di kanan).
4. Tambah/hapus game: notifikasi > "Kelola game".
5. Saat game ditutup, semua setelan sementara dikembalikan otomatis.

## Isi panel (geser dari tepi bawah layar)
- TURBO: mode HEMAT/SEIMBANG/PERFORMA, batas FPS (sesuai Hz layar), ping boost,
  prioritas, auto cache, tutup paksa, mini monitor, profil game, Jaga RAM,
  Optimasi game, Kunci Hz (hanya HP di atas 60 Hz), RAM Boost manual.
- ALAT: screenshot, rekam, crosshair (hanya game FPS), senyap, blok popup,
  alarm suhu, alarm baterai, rehat, riwayat, Wi-Fi, Bluetooth, server ping, kecualikan.
- LAYAR: kecerahan, volume, kunci terang, kunci rotasi, layar nyala, filter mata.
- SISTEM: animasi 0, matikan scan, driver GPU, Wi-Fi cepat, getar/suara sentuh off,
  hemat daya off, adaptive battery off, night light off (hanya yang didukung HP).
- Panel kiri: RAM, baterai, suhu, ping, CPU, disk, jitter, packet loss.

## Baru di versi 13
- Panel jauh lebih ringan: tombol dan tab diganti di tempat, tanpa membangun ulang jendela.
- Tampilan: gradasi tombol, sudut miring, lencana BOOST AKTIF.
- Jaga RAM: tiap ~1 menit, jika RAM bebas < 600 MB, aplikasi latar ditutup lagi.
- Optimasi game: `cmd package compile -m speed-profile` (maks seminggu sekali per game).
- Jitter dan packet loss dari 20 sampel ping terakhir.
- Alarm baterai (<=15% dan tidak mengisi). Adaptive battery off (jika HP punya).

## Ringan
- Rust tidak dipakai: bagian yang berat adalah memanggil perintah shell (dumpsys, settings),
  bukan bahasa pemrogramannya. Jadi yang dikurangi adalah jumlah panggilan:
  FPS tiap 2 detik dengan satu proses (bukan tiga per detik), CPU tiap 3 detik,
  ping dan status Wi-Fi/Bluetooth/rekam tiap 4 detik, semuanya hanya saat panel/mini terlihat.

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
