# TV Kiosk v1.1

## 1. Build APK (tanpa Android Studio)
Upload folder ini ke GitHub > Actions > Build APK > Run workflow > download artifact.

## 2. Install + konfigurasi massal via ADB
adb connect IP_TV:5555
adb install -r app-debug.apk
adb shell am start -n com.hotel.tvkiosk/.MainActivity \
  --es url "https://website-lu" --es name "Kamar 101" --es pin 979797 \
  --es server "http://IP_SERVER:3000" --es server_key "kuncitv" --es reload_min 60
(Setelah PIN pernah diset, tambahkan --es auth 979797 di setiap perintah berikutnya.
 Opsi lain: --es whitelist "domain1.com,domain2.com" --es auth_user .. --es auth_pass .. --es ua ".." --ez ignore_ssl true)
Lalu set "TV Kiosk" sebagai Home app di pengaturan TV.

## 3. Kunci kiosk penuh (opsional, Device Owner)
Hanya bisa kalau TV belum ada akun Google / baru factory reset:
adb shell dpm set-device-owner com.hotel.tvkiosk/.AdminReceiver
Setelah itu app otomatis masuk lock task mode dan fitur "Reboot dari dashboard" aktif.

## 4. Server dashboard
cd server && ADMIN_TOKEN=rahasia DEVICE_KEY=kuncitv node server.js
Buka http://IP_SERVER:3000 . Pasang HTTPS (reverse proxy) kalau diakses dari luar LAN.

## Pengaturan di TV
Tekan BACK 5x cepat atau MENU, masukkan PIN (default 979797, GANTI).

## 5. Buka app / Live TV dari dashboard web (v1.2)
App memasang objek JavaScript `Kiosk` (hanya aktif untuk domain URL utama):
  Kiosk.openApp("com.netflix.ninja")
  Kiosk.openApp("com.paket/.NamaActivity")
  Kiosk.openLiveTV()
  JSON.parse(Kiosk.listApps())
Contoh tombol: <button onclick="window.Kiosk && Kiosk.openApp('com.google.android.youtube.tv')">YouTube</button>
Cari package/activity di TV: Pengaturan (BACK 5x) > "Daftar app terpasang" > pilih app = dibuka, spec tampil di layar.

## 6. Tanpa edit dashboard (v1.3)
Link/tombol di dashboard yang menuju youtube.com atau netflix.com otomatis membuka app-nya (aturan bisa diubah di
pengaturan: "Link ke app", format domain=package). Link khusus juga didukung:
  kiosk://livetv                       -> buka Live TV
  kiosk://app/com.paket                -> buka app by package
  intent://... , vnd.youtube:..., dll  -> diteruskan ke app yang menangani
Kalau app belum terpasang, link dibuka biasa di WebView.

## 7. Blokir tombol remote + Back/Home ke dashboard (v1.5)
- BACK = selalu kembali ke halaman dashboard. HOME = kembali ke dashboard (syarat: TV Kiosk jadi Home app).
  Set Home app via ADB:  adb shell cmd package set-home-activity com.hotel.tvkiosk/.MainActivity
- Tombol diblokir: Pengaturan > "Tombol diblokir" (kode tombol, pisah koma). Cari kode tombol di "Tes tombol remote".
- Agar tombol yang dipegang sistem (Input, Settings, Assistant, dll) ikut mati, aktifkan Aksesibilitas lewat ADB:
    adb shell settings put secure enabled_accessibility_services com.hotel.tvkiosk/com.hotel.tvkiosk.KeyBlockerService
    adb shell settings put secure accessibility_enabled 1
- Paling kuat: Device Owner (bagian 3) - Play Store, Settings, dan Assistant diblokir dari sisi sistem.

## 8. Blokir tombol tanpa ngetik (v1.6)
Pengaturan > "Tes & blokir tombol remote": tekan tombol di remote, lalu pilih "Blokir tombol ini".
"Lihat daftar" menampilkan tombol yang diblokir (pilih = hapus dari daftar).

## 9. Buka pengaturan dengan kode angka (v1.7)
Ketik PIN lewat tombol angka remote (default 1-2-3-4, berurutan, jeda antar angka maks 3 detik) di halaman dashboard
-> pengaturan langsung terbuka (kode itu sendiri adalah PIN). Ganti PIN = ganti kodenya.
Syarat: PIN harus angka saja, minimal 4 digit. Kalau tidak, cara lama (BACK 5x + PIN) dipakai sebagai cadangan.

## 10. Kode buka Settings TV (v1.8)
Pengaturan > "Kode buka Settings TV" (angka min. 4 digit, harus beda dari PIN, kosong = mati).
Ketik kode itu lewat tombol angka remote di halaman dashboard -> Settings bawaan TV terbuka (untuk teknisi).
Tombol Settings di remote tetap mati. Kalau TV memakai Device Owner, kunci kiosk dilepas sementara dan dipasang lagi saat kembali.
Lewat ADB: --es tv_pin 135790

## 11. Penjaga kiosk (v1.9)
Isi form sudah terisi default: URL, Nama TV 101, PIN 979797, Live TV com.mediatek.wwtv.tvcenter, kode Settings TV 989898, abaikan SSL aktif.
Ganti URL (room=) dan Nama TV untuk setiap kamar.

Penjaga kiosk: bila app lain terbuka tanpa dibuka dari kiosk (Settings, Play Store, Assistant, atau TV menyala ke input terakhir),
layar ditarik kembali ke kiosk. App yang dibuka dari kiosk (YouTube, Netflix, Live TV, game) tetap bisa dipakai.
Back dan Home dari app mana pun kembali ke kiosk; di dalam kiosk Back tetap berfungsi.
Saat TV menyala dari standby, kiosk ditampilkan.
Teknisi: ketik kode Settings TV (default 989898), penjaga berhenti 10 menit sampai kembali ke kiosk.

Syarat (sekali per TV):
1. Aktifkan layanan Aksesibilitas "TV Kiosk":
   adb shell settings put secure enabled_accessibility_services com.hotel.tvkiosk/com.hotel.tvkiosk.KeyBlockerService
   adb shell settings put secure accessibility_enabled 1
   Tanpa ADB: ketik kode Settings TV, buka Aksesibilitas, aktifkan TV Kiosk. Atau pakai tombol "Buka pengaturan Aksesibilitas" di pengaturan kiosk.
2. Jadikan TV Kiosk Home app:
   adb shell cmd package set-home-activity com.hotel.tvkiosk/.MainActivity
   Tanpa ADB: tombol "Jadikan app ini Home (pilih Selalu)" di pengaturan kiosk.
3. Opsional agar kiosk bisa tampil dari belakang: adb shell appops set com.hotel.tvkiosk SYSTEM_ALERT_WINDOW allow

## 12. Selalu ke kiosk, termasuk setelah listrik dicabut (v2.0)
Dengan Device Owner, app mengatur sendiri tiap kali dibuka:
- menjadi Home app permanen (tidak perlu set-home-activity),
- menangguhkan Settings, Play Store, dan Assistant (tidak bisa dibuka sama sekali),
- menyalakan layanan Aksesibilitas penjaga,
- mengunci kiosk (Home dan Recents mati).
Teknisi: kode Settings TV (default 989898) membuka Settings sementara; kembali ke kiosk = ditangguhkan lagi.

Per TV (urutan penting, TV belum boleh ada akun):
  adb connect IP:5555
  adb install -r app-debug.apk
  adb shell dpm set-device-owner com.hotel.tvkiosk/.AdminReceiver
  adb shell appops set com.hotel.tvkiosk SYSTEM_ALERT_WINDOW allow
  adb shell am start -n com.hotel.tvkiosk/.MainActivity --es url "https://.../?room=101" --es name 101
Banyak TV: pakai pasang-tv.bat dan tv-list.txt (jangan di-upload ke GitHub).
Melepas Device Owner: tombol "Lepas Device Owner" di pengaturan kiosk.

## 13. Blokir semua tombol (v2.1)
Semua tombol remote diblokir kecuali: panah, OK, Back, Home, volume, power, angka, huruf, media, dan channel +/-.
Tombol lain (Input, Settings, Assistant, P.MODE, Media, Google Play, warna, Guide, titik 6, profil, tombol vendor) mati tanpa perlu kode.
Perlu tombol tambahan boleh? Isi kolom "Tombol tambahan yang boleh" dengan kodenya (cari lewat "Tes & blokir tombol remote").
Back di kiosk tidak pernah keluar dari app. Home di kiosk dikonsumsi layanan Aksesibilitas (layanan "TV Kiosk" harus aktif).
Teknisi: kode Settings TV membuka mode teknisi 10 menit, semua tombol berfungsi normal.

## 14. Tombol Back diteruskan ke web (v2.2)
Back remote (tombol Back Android) tidak pernah sampai ke halaman web. Sekarang APK mengirim Backspace ke halaman, sama seperti tombol BACK di keyboard.
Pengaturan > "Tombol Back dikirim ke web sebagai": backspace (default), escape, atau dashboard (kembali ke URL utama, cara lama).

## 15. PIN baru dan diagnosa panah (v2.3)
PIN pengaturan kiosk default 979797, kode Settings TV default 989898, tombol MENU (82) ikut diblokir.
Nilai yang sudah tersimpan di TV tidak berubah sendiri: ubah di pengaturan kiosk atau pasang ulang lewat ADB (--es pin ... --es tv_pin ...).
"Tes & blokir tombol remote" sekarang juga menampilkan tekanan terakhir termasuk panah (keyCode 21 = kiri, 22 = kanan).

## 16. Back tidak boleh macet (v2.4)
Home di app lain langsung kembali ke kiosk. Back di app lain (YouTube dll) tidak dicegat sama sekali: Back bekerja normal di dalam app (video -> beranda YouTube -> dst). Begitu Back terakhir membuat app keluar, penjaga menarik layar kembali ke kiosk.
Back di halaman web di luar domain dashboard (mis. youtube.com yang terbuka di dalam kiosk) kembali ke dashboard.
Agar kiosk bisa tampil dari belakang: adb shell appops set com.hotel.tvkiosk SYSTEM_ALERT_WINDOW allow

## 17. Back di app lain dan di web (v2.6)
Back di app lain (YouTube, Netflix, Prime, dll) tidak dicegat; app mengurus back-nya sendiri. Back terakhir yang membuat app keluar
menarik layar ke kiosk lewat penjaga. Home di app lain tetap langsung ke kiosk.
Back di halaman web luar dashboard (app belum terpasang, link dibuka di WebView) mundur per halaman dulu, baru ke dashboard.
Layar "Menghubungkan kembali..." hanya muncul kalau halaman utama gagal dimuat; gagal memuat gambar/iklan/skrip atau link dengan
skema tidak dikenal tidak lagi menutupi halaman yang sedang jalan.

## 18. Situs streaming di WebView + fallback app (v2.6)
Kalau app belum terpasang, link dibuka di WebView dengan penyesuaian: cookie (termasuk pihak ketiga) aktif dan disimpan, izin DRM (Widevine)
diberikan (kamera/mikrofon tetap ditolak), dan situs di luar dashboard memakai UA mirip Chrome (tanpa "wv") kecuali kolom UA diisi.
Aturan "Link ke app" bawaan ditambah Vidio, WeTV, Viu, dan Disney+ (nama package perkiraan; cek yang benar di "Daftar app terpasang").
Aturan boleh ganda per domain: dicoba berurutan, kalau tidak ada yang terpasang link dibuka di WebView. Aturan yang sudah tersimpan di TV
tidak ditimpa; hanya domain yang belum ada yang ditambahkan.
Install app lewat kode Settings TV (mode teknisi 10 menit, Play Store sementara aktif).
