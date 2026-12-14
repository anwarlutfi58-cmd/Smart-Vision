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

1. **Letterbox persegi panjang:** frame ditegakkan, lalu di-letterbox ke
   320×160 (rasio uang 2,25:1 dipertahankan, padding abu-abu) — sama
   persis dengan pelatihan — supaya model melihat uangnya utuh dan
   tegak, bukan terdistorsi persegi. Klasifikasi dilakukan dua kali
   (asli + putar 180°) dan logitnya dirata-rata, jadi uang terbalik
   tetap dikenali.
2. **Model TFLite (penentu utama):** MobileNetV2, klasifikasi gambar
   8 kelas (7 nominal + `bukan_uang`), keluaran logit. Logit diubah
   jadi keyakinan dengan **temperature scaling** (kalibrasi, T = 0,5
   dicari di set validasi; ECE validasi turun 0,093 → 0,022) supaya
   angka keyakinan jujur. Nominal hanya diucapkan bila keyakinan
   terkalibrasi ≥ 0,75 DAN selisih keyakinan tertinggi–kedua (margin)
   ≥ 0,15 DAN nominal yang sama terprediksi pada 2 frame berurutan.
   Pasangan yang mudah tertukar Rp50.000/Rp2.000 lebih ketat: ambang
   0,85 dan margin pasangan 0,25. Bila tidak yakin, aplikasi berkata
   "Belum terbaca, arahkan kamera ke uangnya." — tidak mengarang,
   tidak menebak; lebih baik belum terbaca daripada salah nominal.
3. **OCR angka (pemeriksa diam-diam):** bila model ragu (keyakinan
   ≥ 0,50 tapi belum lolos aturan bicara), OCR ML Kit dipakai diam-diam
   untuk mengonfirmasi — hanya bila OCR membaca nominal yang sama
   dengan prediksi model, nominal itu diakui. Bila model lolos aturan
   bicara, OCR dipakai sebagai **veto** diam-diam: bila OCR membaca
   jelas nominal lain, prediksi model tidak diucapkan (lebih aman
   belum terbaca daripada salah nominal).
4. **Rp75.000:** model tidak punya kelas 75000 (uang peringatan, tidak
   ada di dataset latih). Bila model memprediksi 100000 — uang yang
   gambarnya sama-sama Soekarno-Hatta — dan OCR diam-diam membaca 75000,
   yang diucapkan adalah 75000.

## Model: dilatih sendiri

Model `app/src/main/assets/rupiah_model.tflite` (float16, 4.535.720 byte)
dan `labels.txt` dilatih sendiri oleh ana (bukan memakai model jadi —
lihat di bawah kenapa model jadi ditolak). Arsitektur: MobileNetV2
(bobot ImageNet) + Dropout + Dense 8 kelas berkeluaran logit (tanpa
softmax, supaya temperature scaling bersih); fine-tune bertahap
(kepala saja, lalu 60 lapisan terakhir, lalu semua lapisan).
Praproses letterbox 320×160 identik antara pelatihan dan aplikasi
(foto potret diputar dulu menjadi lanskap). Augmentasi: balik
horizontal, rotasi ±43°, perspektif ringan, zoom, geser, kecerahan,
kontras; loss cross-entropy dengan label smoothing 0,05 dan bobot
kelas. Dataset latih: 1.010 gambar (85% latih / 15% validasi, dipisah
per foto).

Dua varian dicoba dan **ditolak berdasarkan pengukuran**: focal loss
gamma=2 + augmentasi berat (rotasi penuh, perspektif besar, CutMix)
mengalami underfitting pada 1.010 gambar (validasi mentok ~66%);
kuantisasi int8 dengan dataset representatif berstrata per nominal
menghancurkan Rp100.000 (uji independen varian hanya 1 dari 12
terbaca benar, 7 salah ucap) — jadi yang dikirim float16.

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

Diukur dengan protokol aplikasi persis (letterbox + dua arah 180° +
temperature + ambang/margin), satu frame tanpa OCR dan tanpa syarat
2 frame — jadi ini batas bawah; OCR veto dan syarat 2 frame di
aplikasi hanya menambah aman. "Benar ucap" = nominal benar dan lolos
aturan bicara; "salah ucap" = nominal salah tapi lolos aturan bicara;
"belum terbaca" = aplikasi memilih diam daripada menebak.

- **Validasi (foto sejenis data latih, 132 gambar): akurasi 97,7%**
  (sebelumnya 94,7%). Benar ucap 121, **salah ucap 0** (sebelumnya 2
  yang salah dengan yakin), belum terbaca 5. Per nominal benar ucap:
  1000: 17/18, 2000: 21/21, 5000: 33/34, 10000: 19/20, 20000: 3/3,
  **50000: 10/12 (83%, naik dari 75%)**, 100000: 18/18,
  bukan uang: 6/6.
- **Uji independen (14 foto asli seri 2016/2022 yang TIDAK pernah
  dipakai melatih): akurasi 85,7%** (sebelumnya 64,3%). Benar ucap 11,
  **salah ucap 0** (sebelumnya 1 yang salah dengan yakin), belum
  terbaca 3. Seri 2016: 7 dari 7 benar; seri 2022: 5 dari 7 benar
  (sebelumnya 3 dari 7) — yang masih meleset Rp5.000 dan Rp100.000
  seri 2022, keduanya berakhir "belum terbaca", bukan salah ucap.
- **Varian uji independen (84 kasus: foto asli diputar ±20°,
  digelapkan/diterangkan, dikecilkan): akurasi 84,5%**, benar ucap 65,
  salah ucap 2 (Rp1.000 dan Rp5.000 terbaca Rp2.000 dengan sangat
  yakin — di aplikasi, veto OCR dan syarat 2 frame adalah pertahanan
  berikutnya), belum terbaca 17.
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
- Rp50.000 masih nominal yang paling sulit dikenali (benar ucap
  validasi 83%); seri 2022 masih lebih sulit daripada seri 2016,
  terutama Rp5.000 dan Rp100.000 yang bisa berakhir "belum terbaca".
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
