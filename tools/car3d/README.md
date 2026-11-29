# Ana ekran 3D aracı (Jaecoo 7)

`app/src/main/assets/car3d/jaecoo7.glb` bu klasördeki betiklerle üretilir. Uygulama tarafı:
`app/src/main/java/com/mapcontrol/launcher/Car3DLayer.kt`.

## Kaynak ve lisans

"2025 Chery Jaecoo J7", yazar **007** (https://sketchfab.com/tangwang920),
kaynak https://sketchfab.com/3d-models/2025-chery-jaecoo-j7-b79411ae7d784317a147e9ec280f9fc5,
lisans **CC BY 4.0** (https://creativecommons.org/licenses/by/4.0/). Model değiştirilmiştir (aşağıda); atıf `NOTICE` dosyasında.

Kaynak dosya (`Jaecoo-J7.glb`) depoya konmaz; yalnız işlenmiş çıktı ve betikler depodadır.

## Yeniden üretme

```
Blender -b -P tools/car3d/prepare_j7.py -- <kaynak Jaecoo-J7.glb> app/src/main/assets/car3d/jaecoo7.glb
```

Blender 4.2+ (5.0 ile denendi). Betik:

- iç mekânı siler, yerine birkaç kutudan oluşan koyu silüet koyar,
- camları opak, koyu ve yansımalı yapar (cam tavan perde görünsün diye hafif saydam),
- jantları `rim.py` ile modellenen Türkiye jantıyla değiştirir (5 geniş eğik kol, işlenmiş yüz, karbon desenli dolgu),
- bagajda sahipsiz kalan parçaları (sarkan fitil, kilit halkaları, yarım trimler) siler, temiz bagaj tabanı ve yan döşeme ekler,
- yan kapıları (`DoorFL/FR/RL/RR`, menteşe orijinde) ve camlarını (`GlassFL/FR/RL/RR`, kapının çocuğu) ayırır,
- kaputu (`Hood`, menteşe arkada, altı koyu astarlı) ayırır, altına motor boşluğu kutuları koyar,
- her lastiğe ayrı malzeme verir (`Tire_FL/FR/RL/RR`; düşük basınçta uygulama o lastiği kehribar yakar),
- döner platformu (`Platform`: halkalar, pişirilmiş araç gölgesi, alt ışık halesi) ve far huzmesini (`Beam`) `stage.py`
  ile ekler; bu malzemeler ışıktan etkilenmez (`KHR_materials_unlit`, dışa aktarımdan sonra GLB'ye yazılır). Kamera yalnız
  araca göre kurulur; platform yarıçapı (`stage.RADIUS`) görünüme sığacak boyda tutulur,
- perde ekler; bagaj kapağını (`Tailgate`, menteşe orijinde), cam tavanın kayan ön panelini (`SunroofGlass`) ve perdeyi (`Shade`) ayrı düğüm yapar,
- lambaları ayrı malzemeye ayırır (`Lamp_*`; uygulama yayılım rengini açar). Kaynağın lamba dokusu ve saydam far camı
  korunur; yayılım dokusu gri maskeye çevrilir, böylece stop kırmızı, gündüz farı beyaz, sinyal kehribar yanabilir,
- dokuları 512 px'e indirir (lamba dokuları 1024 kalır), geometriyi Draco ile sıkıştırır (~1,9 MB).

Düğüm ve malzeme adları `Car3DLayer`'daki sabitlerle aynı olmalıdır.
