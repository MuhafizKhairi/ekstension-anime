# ekstension-anime

Koleksi extension Aniyomi/Anikku buatan sendiri. Tiap extension tinggal ditaruh di `src/id/<nama>/` di repo template Yuzono (`yuzono/anime-extensions`), terus build pakai:

```bash
./gradlew :src:id:<nama>:assembleDebug
```

## Extension yang ada

- **Doronime** (`doronime/`) — extension buat situs fansub Indonesia Doronime (https://doroni.me). Detail lengkap, batasan, dan cara build ada di [doronime/README.md](doronime/README.md). APK hasil build: `Doronime-v1.apk` (193 KB, lib 14).

## Catatan

- Ikon `res/mipmap-*/ic_launcher.png` belum ikut di repo ini (ikon sementara huruf D, bisa diganti logo situsnya).
- Situs Doronime itu situs download, bukan streaming — halaman episode cuma ada file MKV di Google Drive/Acefile/Gofile. Extension ini cuma me-resolve link Google Drive-nya.
