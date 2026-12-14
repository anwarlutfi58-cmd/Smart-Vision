# PLA Mata Netra (Smart-Vision)

Asisten visual Android untuk tunanetra: deteksi warna yang diucapkan,
deteksi wajah yang diucapkan, foto wajah otomatis ke folder
`Pictures/PLA Mata Netra`, dan **Cek Uang profesional** — mengenali uang
kertas rupiah dari gambar yang tercetak di uang itu, lalu membacakan
nominalnya dengan suara. Semua pemrosesan di HP, tanpa internet.

## Cek Uang profesional: kenali uang dari gambarnya

Pengguna cukup mengarahkan kamera ke uangnya di mana saja di frame —
tanpa mencari angka, tanpa menebak warna. Aplikasi mengenali uang dari
gambar yang tercetak di uang itu, terutama potret pahlawannya:

| Nominal | Potret (sisi depan, seri 2016/2022) |
|--------|--------------------------------------|
| Rp1.000 | Tjut Meutia |
| Rp2.000 | Mohammad Hoesni Thamrin |
| Rp5.000 | K.H. Idham Chalid |
| Rp10.000 | Frans Kaisiepo |
| Rp20.000 | G.S.S.J. Ratulangi |
| Rp50.000 | Djuanda Kartawidjaja |
| Rp75.000 | Soekarno–Hatta (uang peringatan 2020) |
| Rp100.000 | Soekarno–Hatta |

Cara kerja (`MoneyAnalyzer.kt`, satu frame tiap ~1 detik):

1. **Model TFLite (penentu utama):** MobileNetV2, klasifikasi gambar
   8 kelas (7 nominal + `bukan_uang`), input piksel RGB mentah 224×224.
   Nominal hanya diucapkan bila keyakinan model ≥ 0,75 DAN nominal yang
   sama terprediksi pada 2 frame berurutan. Bila tidak yakin, aplikasi
   berkata "Belum terbaca, arahkan kamera ke uangnya." — tidak mengarang,
   tidak menebak.
2. **OCR angka (pemeriksa diam-diam):** bila model ragu (keyakinan
   0,50–0,75), OCR ML Kit dipakai diam-diam untuk mengonfirmasi — hanya
   bila OCR membaca nominal yang sama dengan prediksi model, nominal itu
   diakui. Bila model yakin (≥ 0,75), OCR dipakai sebagai **veto**
   diam-diam: bila OCR membaca jelas nominal lain, prediksi model tidak
   diucapkan (lebih aman belum terbaca daripada salah nominal).
3. **Rp75.000:** model tidak punya kelas 75000 (uang peringatan, tidak
   ada di dataset latih). Bila model memprediksi 100000 — uang yang
   gambarnya sama-sama Soekarno-Hatta — dan OCR diam-diam membaca 75000,
   yang diucapkan adalah 75000.

## Model: dilatih sendiri

Model `app/src/main/assets/rupiah_model.tflite` (float16, 4.535.928 byte)
dan `labels.txt` dilatih sendiri oleh ana (bukan memakai model jadi —
lihat di bawah kenapa model jadi ditolak). Arsitektur: MobileNetV2
(bobot ImageNet) + Dropout + Dense 8 kelas; fine-tune bertahap
(kepala saja, lalu 60 lapisan terakhir, lalu semua lapisan). Augmentasi:
balik horizontal, rotasi ±43°, zoom, geser, kecerahan, kontras.
Dataset latih: 1.010 gambar (85% latih / 15% validasi, dipisah per foto).

### Sumber data latih

- **drawrs/dataset-indonesian-rupiah** (GitHub): 386 foto asli uang
  rupiah beserta anotasi Pascal VOC. Tidak ada lisensi yang dinyatakan
  di repo itu; foto-fotonya TIDAK didistribusikan ulang di repo ini,
  hanya model hasil latihnya.
- **rioferzz/RupiahCNN** (GitHub): 29 foto asli uang rupiah
  (Rp1.000, Rp2.000, Rp50.000, Rp100.000). Tidak ada lisensi yang
  dinyatakan; foto-fotonya juga tidak didistribusikan ulang.
- **Scan spesimen Bank Indonesia seri 2016 dan 2022** (Wikimedia
  Commons): 27 scan depan/belakang. Scan ini membawa tulisan
  "SPESIMEN" dan hanya dipakai sebagai tambahan kecil data latih.

### Akurasi terukur (jujur)

- **Validasi (foto sejenis data latih, 132 gambar): 94,7%**
  per nominal: 1000: 94%, 2000: 95%, 5000: 94%, 10000: 100%,
  20000: 100%, **50000: 75% (paling sulit)**, 100000: 100%,
  bukan uang: 100%.
- **Uji independen (14 foto asli seri 2016/2022 yang TIDAK pernah
  dipakai melatih, beserta variannya): 64,3%.** Seri 2016 hampir semua
  benar (6 dari 7); seri 2022 lebih sulit (3 dari 7). Pada foto asli
  saja, hanya 1 dari 14 yang salah dengan keyakinan tinggi.
- Foto bukan uang (putih/abu-abu/hitam/noise/merah polos): 5/5 benar.

### Model jadi yang DITOLAK (tidak dipakai)

**Handaeme/RupiahVision** (GitHub, lisensi MIT, model MobileNetV2
TFLite 3 MB, 7 nominal + "tidak ada objek") diuji dengan jujur sebelum
memutuskan melatih sendiri: pada 14 foto asli + varian hanya **47,6%
benar, dan 37 dari 84 kasus SALAH dengan keyakinan ≥ 0,75** (misalnya
Rp100.000 dibaca "20.000" dengan keyakinan 0,99). Model yang yakin tapi
salah sangat berbahaya bagi pengguna tunanetra, jadi model ini TIDAK
dipakai. Model ViT di Hugging Face (`Remunata/rupiah_classifier`,
`RafidPratama2003/vit-rupiah-classifier`, masing-masing 343 MB) juga
ditolak karena jauh di atas target ukuran 15 MB.

## Batas jujur

- Aplikasi mengenali **GAMBAR/DESAIN yang tercetak pada uang, BUKAN
  memeriksa keaslian uang**. Uang palsu yang gambarnya sama akan
  terbaca sama.
- Butuh cahaya cukup dan uang cukup terlihat; uang lusuh, terlipat,
  atau tertutup sebagian bisa tidak terbaca.
- Rp50.000 adalah nominal yang paling sulit dikenali (akurasi validasi
  75%); seri 2022 lebih sulit daripada seri 2016.
- Model diverifikasi lewat kode dan build hijau, belum diuji di HP
  sungguhan.

## Bangun

Ana hanya menulis kode dan menyerahkan ke GitHub; GitHub Actions yang
mengemas APK (workflow `.github/workflows/build.yml`, memakai kunci
rilis PLA bersama — lihat `SIGNING-BERSAMA.md`; jangan ubah workflow,
secret, atau signing). Mode warna dan wajah tidak diubah oleh fitur ini.

## Edit otomatis foto

Foto wajah otomatis diedit rapi oleh aplikasi sendiri sebelum disimpan
ke `Pictures/PLA Mata Netra` (`PhotoEditor.kt`): foto ditegakkan sesuai
orientasi kamera, dipotong berpusat pada wajah dengan rasio potret 4:5
(wajah di tengah-atas, ada ruang napas di sekelilingnya; bila kotak
wajah tidak tersedia, foto disimpan utuh), kecerahan dan kontras
diperbaiki otomatis (auto-levels), keseimbangan warna dirapikan
(gray-world), ditambah sedikit peningkatan saturasi dan penajaman
ringan. Pengaturan format, ukuran maksimum, dan mode foto tetap
berlaku; yang disimpan adalah hasil editnya, siap langsung dibagikan.
Di Pengaturan ada pilihan "Edit Otomatis Foto" (bawaan aktif) untuk
mematikannya bila ingin foto asli.

Batas jujur: edit otomatis memperbaiki terang, warna, dan komposisi,
tapi tidak bisa membuat foto yang sangat buram jadi tajam atau wajah
yang terpotong jadi utuh.
