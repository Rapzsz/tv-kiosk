# TV Kiosk v1.1

## 1. Build APK (tanpa Android Studio)
Upload folder ini ke GitHub > Actions > Build APK > Run workflow > download artifact.

## 2. Install + konfigurasi massal via ADB
adb connect IP_TV:5555
adb install -r app-debug.apk
adb shell am start -n com.hotel.tvkiosk/.MainActivity \
  --es url "https://website-lu" --es name "Kamar 101" --es pin 1234 \
  --es server "http://IP_SERVER:3000" --es server_key "kuncitv" --es reload_min 60
(Setelah PIN pernah diset, tambahkan --es auth 1234 di setiap perintah berikutnya.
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
Tekan BACK 5x cepat atau MENU, masukkan PIN (default 1234, GANTI).
