# Doronime — Extension Aniyomi

Extension Aniyomi/Anikku buat situs **Doronime** (https://doroni.me), situs fansub anime Indonesia.

## Yang bisa dilakukan extension ini

- Browse / Latest: daftar "Anime Terbaru" di homepage (`/?page=N`)
- Search: `/search?s=<query>` (contoh: Frieren ketemu 2 hasil)
- Detail anime: `/anime/<slug>` — judul, thumbnail, status, genre, studio, sinopsis
- Daftar episode: `/anime/<slug>/episode-08`, `episode-01-bd`, `episode-09-uncen`, dst.
- Video: **hanya link Google Drive** yang berhasil di-resolve (lihat batasan di bawah)

## Batasan penting — baca dulu

Doronime itu **situs download, bukan situs streaming**. Ini hasil cek langsung 1 Des 2026:

- Halaman episode nggak punya player, nggak ada mp4/m3u8, nggak ada embed.
- Tiap episode cuma ada file MKV 1080p / 720p / 480p di Google Drive (GD), Acefile (AF), sama Gofile/MiteDrive (GF).
- Link download terenkripsi ala Laravel: `/download?id=<payload>` → halaman `/download` (hitung mundur 5 detik + klik "Ambil Link") → `/go/<id>` → shortlink `sfl.gl` yang dijaga Cloudflare Turnstile.
- Extension ini ngikutin rantai itu sampai `/go/`, terus baca parameter `url=` dari redirect-nya tanpa buka halaman sfl.gl-nya, jadi Turnstile nggak kena. Kalau redirect-nya berubah atau `/go/` nggak ngasih Location, video-nya nggak ketemu.
- Link Acefile/Gofile sengaja dilewat: itu halaman file host, bukan video yang bisa diputar.
- Link Google Drive besar kadang kena halaman konfirmasi virus-scan Google, jadi bisa gagal diputar di player bawaan Aniyomi. File-nya MKV softsub, situsnya sendiri bilang wajib pakai mpv/VLC.

Jadi ekspektasi yang jujur: browse, cari, dan daftar episode kemungkinan besar jalan. Nonton langsung di Aniyomi cuma jalan kalau link Drive-nya lolos — kalau nggak, episode itu bakal tampil "no videos", dan kamu tetap bisa buka halaman episode-nya di browser buat download manual.

## Selector — sudah diverifikasi dari HTML mentah

Selector di `Doronime.kt` diambil dari HTML mentah situsnya (snapshot Wayback: homepage 14 Okt 2026, episode 13 Okt 2026, detail 9 Mar 2024, template BEM yang sama kayak situs live): kartu `div.Card` / `a.Card`, detail `h5.Content__title` + `div.Content__header-caption-item`, episode `div.Content__table-body.form-row`, download `div.Download__container > div.Download__group` (`div.Download__group-title` = kualitas, link `a[href*=/download?id=]` teks GDrive/AceFile).

## Cara build

Butuh Android SDK + JDK 17. Di repo template Yuzono (`yuzono/anime-extensions`), taruh folder `doronime/` ini di `src/id/doronime/`, terus:

```bash
./gradlew :src:id:doronime:assembleDebug
```

APK hasil build ada di `src/id/doronime/build/outputs/apk/debug/`. Install APK itu di HP, buka Aniyomi → Browse → Doronime.

Atau, tanpa repo template, build manual pakai Android Studio dengan file `Doronime.kt` dan `build.gradle.kts` di sini sebagai acuan.

## File

- `doronime/src/eu/kanade/tachiyomi/animeextension/id/doronime/Doronime.kt` — kode extension (Kotlin, lib 14, `ParsedAnimeHttpLegacySource`, pola yang sama kayak OtakuDesu)
- `doronime/build.gradle.kts` — metadata extension (nama Doronime, lang id, baseUrl https://doroni.me, versionCode 1)
- `doronime/res/mipmap-*/ic_launcher.png` — ikon sementara huruf D (ganti dengan logo Doronime kalau mau)

## Catatan soal Cloudflare

Request langsung dari IP datacenter (server/VPS) kena Cloudflare 403 di doroni.me, tapi dari browser biasa dan dari HP (IP seluler/rumahan) situsnya kebuka normal tanpa challenge. Jadi extension ini kemungkinan besar jalan di HP kamu, walau di server build/test-ku nggak bisa diakses langsung.
