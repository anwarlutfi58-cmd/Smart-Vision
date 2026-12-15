# PLA Mata Netra (Smart-Vision)

Asisten visual Android untuk tunanetra: deteksi warna yang diucapkan,
deteksi wajah yang diucapkan, foto wajah otomatis ke folder
`Pictures/PLA Mata Netra`, dan **Cek Uang profesional** — mengenali uang
kertas rupiah dari gambar yang tercetak di uang itu, lalu membacakan
nominalnya dengan suara. Semua pemrosesan di HP, tanpa internet.

## Deteksi wajah mandiri: BlazeFace PLA

Deteksi wajah tidak lagi memakai ML Kit. Modelnya BlazeFace
short-range tertanam di assets
(`blaze_face_short_range.tflite`, 229.746 byte, dari
MediaPipe/Google, lisensi Apache-2.0, berkas tidak diubah;
atribusi dan SHA-256 di
`app/src/main/assets/NOTICE-blaze-face.txt`), dijalankan
TensorFlow Lite yang sama dengan model uang, di HP tanpa
internet. Semua pra/pasca-proses tulisan sendiri di
`PlaFaceDetector.kt`: frame ditegakkan sesuai rotasi kamera,
di-letterbox 128×128 tanpa distorsi (padding abu-abu 114),
dinormalisasi [-1,1], lalu 896 anchor SSD di-decode, skor
sigmoid, dan kotak dobel dilebur NMS berbobot (IoU 0,3).
Gambar utuh dipindai pada ambang 0,5, ditambah empat ubin
62,5% yang tumpang tindih pada ambang 0,7 supaya wajah
kelompok yang lebih kecil ikut terdeteksi.
Hasilnya jumlah wajah, kotak wajah terbesar ternormalisasi
pada gambar tegak untuk foto otomatis dan edit foto, titik
tengah wajah, dan enam titik kunci kasar.

Batas jujur: model ini dirancang untuk wajah dekat kamera
(kurang dari ±2 meter, sisi kotak minimal ±20% gambar).
Pemindaian ubin membantu wajah kelompok yang lebih kecil,
tetapi wajah jauh sangat kecil, tertutup berat, atau profil
ekstrem tetap bisa tidak terdeteksi, jadi jumlah wajah
kelompok jauh bisa kurang dari sebenarnya. **Senyum dan mata tertutup tidak lagi
diucapkan**: detektor hanya memberi satu titik kasar per mata
dan satu titik mulut, tidak cukup untuk menyimpulkan senyum
atau mata tertutup dengan jujur. Fitur itu menunggu
pengklasifikasi kecil buatan sendiri di atas potongan wajah;
aplikasi memilih tidak mengucapkannya daripada mengarang.
Tidak ada ML Kit Google yang tersisa di aplikasi. Hasil
pengukuran detektor wajah dekat: foto diri satu wajah 46/46
tepat satu wajah, strata dekat recall 59/60 dan jumlah tepat
59/60 pada subset validasi WIDER FACE; wajah kerumunan sangat
kecil tetap batas jujurnya.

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

Cara kerja (`MoneyAnalyzer.kt`, satu frame tiap 300 ms):

1. **Dua pandangan:** frame ditegakkan, lalu dilihat sebagai
   letterbox polos 320×160 dan sebagai hasil pelurusan kontur
   uang buatan sendiri (`PlaRektifikasi.kt`: tepi, convex hull,
   quad, warp bilinear, tanpa OpenCV/Google). Masing-masing
   diklasifikasi tegak dan putar 180°, empat logit dirata-rata.
   Pandangan kedua menaikkan bingkai kamera realistis turunan
   dari 24/56 menjadi 39/56 benar dan Rp20.000 dari 3/8 menjadi
   7/8, tanpa menurunkan set standar.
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
3. **Tanpa OCR:** veto/konfirmasi OCR ML Kit dilepas karena bisa
   membungkam nominal yang benar, termasuk Rp20.000, bila angka
   salah dibaca. Keselamatan dijaga dua pandangan, ambang/margin,
   dan stabil 2 frame cepat; jalur segera 1 frame hanya untuk
   keyakinan ≥ 0,995, margin ≥ 0,90, di luar pasangan sulit.
4. **Rp75.000:** model pemeriksa 9 kelas buatan sendiri
   (`rupiah9_model.tflite`, 4.538.284 byte) hanya berjalan bila
   kandidat utama 100000. p75000 ≥ 0,75 mengucapkan 75000,
   p100000 ≥ 0,50 mempertahankan 100000, selain itu belum
   terbaca. Pada 2 foto asli tahan dan 12 varian turunannya,
   Rp75.000 terbaca 2/2 dan 12/12.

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

Angka model lama di bawah diukur satu frame. Hibrida dua
pandangan mempertahankan validasi 120 benar ucap/0 salah/6 belum
terbaca, independen 11/0/3, varian 65/2/17, dan menambah
Rp75.000 terbaca. Dua salah ucap varian lama tetap ada dan
disebut jujur, bukan diklaim nol mutlak. "Benar ucap" = nominal benar dan lolos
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
  yakin), belum terbaca 17.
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
