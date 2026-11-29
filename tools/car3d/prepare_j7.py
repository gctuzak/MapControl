"""
Jaecoo 7 3D modelini launcher için hazırlar (Blender 4.x/5.x, arka planda çalışır):

    Blender -b -P tools/car3d/prepare_j7.py -- <kaynak.glb> <çıktı.glb>

Kaynak: "2025 Chery Jaecoo J7", yazar 007 (sketchfab.com/tangwang920), CC BY 4.0. Bu betik modeli değiştirir:
iç mekân silinir ve kaba koyu silüetle değiştirilir, camlar opak koyu yansımalı cama çevrilir, jantlar Türkiye jantıyla
değiştirilir, perde eklenir, hareketli parçalar ve lambalar ayrı düğüm/malzeme olarak dışa aktarılır, dokular küçültülür.

Koordinatlar (Blender, metre): burun -Y, arka +Y, yukarı +Z; aracın solu +X (sürücü tarafı), sağı -X.
Dışa aktarılan düğümler (uygulama bu adlarla bulur):
  Body, Tailgate (menteşe orijinde, X ekseni etrafında döner), SunroofGlass (ön cam paneli, kayar),
  Shade (perde; orijin arka kenarda, Y ölçeğiyle toplanır), Wheel_FL/FR/RL/RR,
  Hood (kaput; menteşe orijinde, X ekseni etrafında döner), Platform ve Beam (döner platform, far huzmesi; stage.py),
  DoorFL/FR/RL/RR (menteşe orijinde, dikey eksen etrafında döner), GlassFL/FR/RL/RR (kapının çocuğu, aşağı iner).
Lamba malzemeleri (yayılım rengi uygulamada açılır/kapanır):
  Lamp_Drl_L/R (gündüz farı; sinyalde kehribar), Lamp_Head_L/R, Lamp_Tail_L/R (yan stop/sinyal),
  Lamp_TailCenter (bagajdaki orta şerit), Lamp_Hmsl (üçüncü stop), Lamp_Mirror_L/R.
Arka köşelerdeki dikey reflektörler (Reflector_Red) lamba değildir; modelde ayrı geri vites lambası yoktur.
Lastik malzemeleri Tire_FL/FR/RL/RR (düşük basınçta uygulama o lastiği kehribar yakar).
Gövde boyası malzemesi: CarPaint (baseColorFactor uygulamada renge göre değişir).
"""
import math
import os
import sys

import bmesh
import bpy
import mathutils as mu
import numpy as np
from mathutils.bvhtree import BVHTree

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import rim  # noqa: E402
import stage  # noqa: E402

SRC, DST = sys.argv[-2], sys.argv[-1]

INTERIOR = {
    "Interior_Map", "Seatbelts", "Leather", "Plastic_Int_1", "Plas_Int_3", "Plastic_Int_05",
    "Leather_Pattern_int", "Leather_SW_Mat", "Seat_Leather_1", "Plas_int__C", "INt_EMiss",
}
QUARTER_GLASS = "Window_Quarter"
GLASS = {"Window_Mat", "dark_glass", QUARTER_GLASS}
# Ön tekerlek ve arka tekerlek merkezleri (Y), yükseklik (Z), jant yarıçapı; kaynak janttan ölçüldü.
WHEEL_Y = (-1.526, 1.124)
WHEEL_Z = 0.350
WHEEL_X = 0.902
RIM_R = 0.255
# Bagaj kapağında dış kabuktan bundan uzak parça kapağa ait değildir (m)
STRAY_M = 0.07
# Lamba dokusunda stop LED bloklarının yeri (x0, x1, y0, y1)
LED_BOXES = ((44, 190, 24, 82), (836, 976, 24, 82), (28, 172, 885, 960), (232, 364, 885, 960))


# ---------------------------------------------------------------------------------------------------------------
# Yardımcılar

def log(*a):
    print("[car3d]", *a, flush=True)


def bbox(o):
    pts = [o.matrix_world @ mu.Vector(c) for c in o.bound_box]
    return [min(p[i] for p in pts) for i in range(3)], [max(p[i] for p in pts) for i in range(3)]


def principled(m):
    m.use_nodes = True
    return next(n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED")


def new_mat(name, color, metallic=0.0, roughness=0.5, emission=(0, 0, 0), alpha=1.0, coat=0.0):
    m = bpy.data.materials.new(name)
    p = principled(m)
    p.inputs["Base Color"].default_value = (*color, 1.0)
    p.inputs["Metallic"].default_value = metallic
    p.inputs["Roughness"].default_value = roughness
    p.inputs["Emission Color"].default_value = (*emission, 1.0)
    p.inputs["Emission Strength"].default_value = 1.0
    if coat:
        p.inputs["Coat Weight"].default_value = coat
        p.inputs["Coat Roughness"].default_value = 0.03
    if alpha < 1.0:
        p.inputs["Alpha"].default_value = alpha
        m.surface_render_method = "BLENDED"
    return m


def separate_loose(o):
    bpy.ops.object.select_all(action="DESELECT")
    o.select_set(True)
    bpy.context.view_layer.objects.active = o
    bpy.ops.object.mode_set(mode="EDIT")
    bpy.ops.mesh.select_all(action="SELECT")
    bpy.ops.mesh.separate(type="LOOSE")
    bpy.ops.object.mode_set(mode="OBJECT")
    return list(bpy.context.selected_objects)


def join(objs, name):
    objs = [o for o in objs if o]
    if not objs:
        return None
    bpy.ops.object.select_all(action="DESELECT")
    for o in objs:
        o.select_set(True)
    bpy.context.view_layer.objects.active = objs[0]
    if len(objs) > 1:
        bpy.ops.object.join()
    ob = bpy.context.view_layer.objects.active
    ob.name = ob.data.name = name
    return ob


def set_origin(ob, point):
    """Geometriyi yerinde tutup nesne orijinini point'e taşır."""
    p = mu.Vector(point)
    ob.data.transform(mu.Matrix.Translation(-p))
    ob.location = p


def box(bm, mn, mx):
    bmesh.ops.create_cube(bm, size=1.0, matrix=mu.Matrix.LocRotScale(
        mu.Vector([(a + b) / 2 for a, b in zip(mn, mx)]), None, mu.Vector([b - a for a, b in zip(mn, mx)])))


# ---------------------------------------------------------------------------------------------------------------
# 1. İçe al, metreye ölçekle, dönüşümleri uygula

bpy.ops.wm.read_factory_settings(use_empty=True)
bpy.ops.import_scene.gltf(filepath=SRC)
sc = bpy.context.scene
for r in [o for o in sc.objects if o.parent is None]:
    r.scale = r.scale * 100  # kaynakta kök 0.01 ölçek var (FBX'ten kalma); metreye çevir
bpy.context.view_layer.update()
meshes = [o for o in sc.objects if o.type == "MESH"]
for o in meshes:
    mw = o.matrix_world.copy()
    o.parent = None
    o.matrix_world = mw
for o in [o for o in sc.objects if o.type != "MESH"]:
    bpy.data.objects.remove(o)
bpy.ops.object.select_all(action="SELECT")
bpy.context.view_layer.objects.active = meshes[0]
bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
for o in meshes:
    o.name = o.data.name = o.data.materials[0].name

# ---------------------------------------------------------------------------------------------------------------
# 2. İç mekânı ve eski jantları sil

for o in list(sc.objects):
    m = o.data.materials[0].name
    if m in INTERIOR or m == "Rim_C1":
        bpy.data.objects.remove(o)
log("iç mekân ve eski jant silindi")

# ---------------------------------------------------------------------------------------------------------------
# 3. Tüm parçaları gevşek adalara ayır, gruplara dağıt

islands = []
for o in list(sc.objects):
    islands += separate_loose(o)
log("ada sayısı", len(islands))


def mat_of(o):
    return o.data.materials[0].name


def side(mn, mx):
    return "L" if (mn[0] + mx[0]) / 2 > 0 else "R"


groups = {}  # grup adı -> nesne listesi


def put(g, o):
    groups.setdefault(g, []).append(o)


# Bagaj kapağı: arka, |x| <= 0.69, z 0.70..1.62 bandındaki parçalar (yan çamurluk ve tampon hariç).
def is_tailgate(o, mn, mx):
    if mn[1] < 1.36 or mn[2] < 0.70 or mx[2] > 1.62:
        return False
    if max(abs(mn[0]), abs(mx[0])) > 0.69:
        return False
    if mat_of(o) in ("tire_mat", "Calipers_Mat"):
        return False
    # bagaj örtüsü (yatay, geniş, derin): gövdede kalır, kapakla kalkmaz
    if mx[2] - mn[2] < 0.15 and mx[0] - mn[0] > 0.8 and mx[1] - mn[1] > 0.25:
        return False
    return True


def wheel_of(mn, mx):
    """Ada bir tekerleğin 0.4 m içindeyse o tekerleğin adı, değilse None."""
    cy, cz = (mn[1] + mx[1]) / 2, (mn[2] + mx[2]) / 2
    for fy, wy in (("F", WHEEL_Y[0]), ("R", WHEEL_Y[1])):
        if abs(cy - wy) < 0.4 and abs(cz - WHEEL_Z) < 0.4 and max(abs(mn[0]), abs(mx[0])) > 0.6:
            return "Wheel_" + fy + side(mn, mx)
    return None


# Yan kapılar: kapı boyuna (Y) ve yan yüze oturan parçalar. Gövde yan kabuğu kapı boyundan taşar, gövdede kalır.
DOOR_F_Y = (-1.12, 0.10)   # ön kapı: menteşe önde, B direğine kadar
DOOR_R_Y = (-0.05, 1.13)   # arka kapı: B direğinden arka çamurluk kaplamasına kadar
DOORS = ("DoorFL", "DoorFR", "DoorRL", "DoorRR")


def door_of(m, mn, mx):
    """Ada bir yan kapıya aitse (kapı adı, cam mı), değilse None. Sabit küçük arka cam gövdededir."""
    inner, outer = sorted((abs(mn[0]), abs(mx[0])))
    # arka kapının cam arkasındaki sabit üçgen köşesi: içeride durur (outer küçük) ama kapıyla döner
    corner = mn[1] >= 0.70 and mx[1] <= DOOR_R_Y[1] and mn[2] >= 1.19
    if mn[0] * mx[0] < 0 or inner < 0.54 or outer < (0.62 if corner else 0.74) or mn[2] < 0.27 or mx[2] > 1.57:
        return None
    if m.startswith("Map_") or m in ("tire_mat", "Calipers_Mat", "Metal_Mat", "OUT_color1"):  # OUT_color1: kaliper yazısı
        return None
    cy, cz = (mn[1] + mx[1]) / 2, (mn[2] + mx[2]) / 2
    if outer < 0.89 and math.hypot(cy - WHEEL_Y[1], cz - WHEEL_Z) < RIM_R:  # fren ve poyra parçaları tekerlekte kalır
        return None
    if mn[1] > 1.09:  # arka çamurluk kenarındaki klips gövdede kalır
        return None
    if mn[1] >= DOOR_F_Y[0] and mx[1] <= DOOR_F_Y[1]:
        fr = "F"
    elif mn[1] >= DOOR_R_Y[0] and mx[1] <= DOOR_R_Y[1]:
        fr = "R"
    else:
        return None
    return fr + side(mn, mx), m == "Window_Mat"


lamp_mats = {}
for o in islands:
    mn, mx = bbox(o)
    m = mat_of(o)
    cx = (mn[0] + mx[0]) / 2
    # --- lambalar ---
    if m in ("Light_glass_Mat", "OUT_color1", "Black_Plastic_SH"):
        # ön gündüz farı şeridi (üst, ince)
        if mx[1] < -1.88 and mn[2] > 0.83 and mx[2] < 1.0 and 0.57 < abs(cx) < 0.86 and m != "Black_Plastic_SH":
            put("Lamp_Drl_" + side(mn, mx), o); continue
        # ana farlar (alt, tampon içinde)
        if mx[1] < -2.0 and mn[2] > 0.45 and mx[2] < 0.82 and 0.63 < abs(cx) < 0.86 and m != "Black_Plastic_SH":
            put("Lamp_Head_" + side(mn, mx), o); continue
        # ayna sinyalleri
        if m == "OUT_color1" and abs(cx) > 1.0 and -0.8 < cx * 0 + mn[1] < -0.6:
            put("Lamp_Mirror_" + side(mn, mx), o); continue
        # arka stop şeridi: yanlar gövdede, orta bagajda
        if m == "OUT_color1" and mn[1] > 1.7 and 1.0 < mn[2] and mx[2] < 1.22:
            if abs(cx) > 0.665:
                put("Lamp_Tail_" + side(mn, mx), o)
            else:
                put("Lamp_TailCenter", o)
            continue
        # üçüncü stop (bagaj üstü)
        if m == "OUT_color1" and 1.55 < mn[1] and mx[1] < 1.8 and mn[2] > 1.45:
            put("Lamp_Hmsl", o); continue
        # arka köşelerdeki dikey parçalar reflektördür, ışımaz
        if m == "Black_Plastic_SH" and 1.70 < mn[1] and mx[1] < 1.80 and 0.80 < abs(cx) < 0.87 and mn[2] > 0.6:
            put("Reflector", o); continue
    # --- cam tavan: ön panel (kayan) ve çerçevesi ---
    if m in ("dark_glass", "Glass_Surr_Mat") and mn[2] > 1.58 and mx[1] < 0.45 and mn[1] > -0.3:
        put("SunroofGlass", o); continue
    # --- kaput: ön üstte, gövdeden ayrı boya adası ve kenar parçaları ---
    if m == "CarPaint" and mn[2] >= 0.93 and mx[1] < -1.15 and mn[1] > -2.40:
        put("Hood", o); continue
    # --- yan kapılar ve camları ---
    d = door_of(m, mn, mx)
    if d:
        put(("Glass" if d[1] else "Door") + d[0], o); continue
    # --- bagaj kapağı ---
    if is_tailgate(o, mn, mx):
        put("Tailgate", o); continue
    # --- tekerlek (lastik + kaliper) ---
    if m in ("tire_mat", "Calipers_Mat") and wheel_of(mn, mx):
        put(wheel_of(mn, mx), o); continue
    put("Body", o)

# Bagaj ağzı: iç mekân silinince geriye yarım trimler, havada duran fitil çerçevesi, kapakçıklar ve kırmızı bir parça
# kalıyor. Kapağın dış kabuğundan uzak parçalar ve bagaj boşluğundaki iç parçalar silinir; temiz bagaj içi aşağıda kurulur.
SKIN = ("CarPaint", "Window_Mat", "OUT_color1")
TRIM = ("Map_A_AO", "Map_A_C_AO", "Map_B_AO", "Metal_Mat", "Plastic_Rough", "Black_Plastic_SH", "Calipers_Mat",
        "Chrome_Mat", "Mirror_Mat")


def world_verts(o):
    return [o.matrix_world @ v.co for v in o.data.vertices]


verts, polys = [], []
for g in ("Tailgate", "Lamp_TailCenter"):
    for o in groups.get(g, []):
        if mat_of(o) in SKIN:
            base_i = len(verts)
            verts += world_verts(o)
            polys += [[base_i + i for i in f.vertices] for f in o.data.polygons]
skin = BVHTree.FromPolygons(verts, polys)

def is_stray(o):
    if mat_of(o) in SKIN:
        return False
    limit = 0.03 if mat_of(o) == "Metal_Mat" else STRAY_M  # metal: kilit halkaları ve bağlantılar, açıkken sarkar
    if len(o.data.vertices) <= 12:  # tek tük üçgen kırıntıları
        limit = 0.03
    return max(skin.find_nearest(v)[3] for v in world_verts(o)) > limit


stray = [o for o in groups["Tailgate"] if is_stray(o)]


def in_cargo(o):
    mn, mx = bbox(o)
    wide = max(abs(mn[0]), abs(mx[0]))
    if mat_of(o) not in TRIM or wide > 0.74 or (wide > 0.55 and mx[1] > 1.78):  # dışta köşe parçaları kalır
        return False
    if mn[1] < 0.95 or mx[1] > 1.98 or mn[2] < 0.40 or mx[2] > 1.50:
        return False
    return mn[2] > 0.72 or mx[1] < 1.75  # alt arka bant tamponun dış parçalarıdır


cargo = [o for o in groups["Body"] if in_cargo(o)]
for g, objs in (("Tailgate", stray), ("Body", cargo)):
    log("silinen", g, len(objs), sorted({mat_of(o) for o in objs}))
    for o in objs:
        groups[g].remove(o)
        bpy.data.objects.remove(o)

# Kapıda birkaç santimlik kırıntılar (klips, vida) kapı açılınca havada nokta gibi kalıyor: silinir.
for g in [g for g in groups if g.startswith("Door")]:
    for o in list(groups[g]):
        mn, mx = bbox(o)
        if max(b - a for a, b in zip(mn, mx)) < 0.04:
            groups[g].remove(o)
            bpy.data.objects.remove(o)

for g, objs in sorted(groups.items()):
    log("grup", g, len(objs))

# Lamba malzemeleri: her grup kendi malzemesi (uygulama yayılımını ayrı açar). Kaynağın lamba dokusu (OUT_color1: stop
# LED'leri, gündüz farı deseni, yazı) ve ana farın saydam camı korunur: malzeme kopyalanır, düz renkle değiştirilmez.
# Ayna sinyali dokuda ışık alanı olmadığından düz malzemedir.
LAMP_FLAT = {"Mirror": ((0.35, 0.2, 0.05), 0.3)}


def socket_image(mat, socket):
    """Principled girişine bağlı görüntü düğümü (arada çarpma vb. olabilir)."""
    todo = [l.from_node for l in principled(mat).inputs[socket].links]
    while todo:
        n = todo.pop()
        if n.type == "TEX_IMAGE":
            return n
        todo += [l.from_node for i in n.inputs for l in i.links]
    return None


def pixels(img):
    a = np.empty(len(img.pixels), dtype=np.float32)
    img.pixels.foreach_get(a)
    return a.reshape(img.size[1], img.size[0], 4)


def lamp_mask(src):
    """
    Gri yayılım maskesi: rengi uygulama verir (kırmızı stop, beyaz gündüz farı, kehribar sinyal). Kaynaktaki kırmızı
    çizgiler parlaklığıyla alınır; beyaz blok (gündüz farı) temel dokunun deseniyle çarpılır.
    """
    base = pixels(socket_image(src, "Base Color").image)
    emis = pixels(socket_image(src, "Emission Color").image)
    assert base.shape == emis.shape
    v = emis[..., :3].max(axis=2)
    lum = base[..., :3] @ np.array([0.2126, 0.7152, 0.0722], dtype=np.float32)
    white = emis[..., 1] > 0.5
    v = np.where(white, np.clip((lum - 0.2) / 0.55, 0.0, 1.0), v)
    # stop LED blokları: kırmızı çizgi dışındaki kırmızı desen de hafifçe ışır
    red = np.clip((base[..., 0] - base[..., 1] - 0.15) / 0.4, 0.0, 1.0)
    led = np.zeros_like(v)
    for x0, x1, y0, y1 in LED_BOXES:  # doku pikseli, sol üst köşeden (1024'lük doku)
        h, w = v.shape
        ys, ye = h - y1 * h // 1024, h - y0 * h // 1024
        xs, xe = x0 * w // 1024, x1 * w // 1024
        led[ys:ye, xs:xe] = red[ys:ye, xs:xe] * 0.6
    v = np.maximum(v, led)
    img = bpy.data.images.new("Lamp_Mask", base.shape[1], base.shape[0], alpha=True)
    out = np.ones_like(base)
    out[..., :3] = v[..., None]
    img.pixels.foreach_set(out.ravel())
    img.pack()
    return img


def uv_coverage(o, img):
    """Nesnenin köşe UV'lerinde maskenin en büyük değeri (0 ise lamba hiç yanmaz)."""
    a = pixels(img)
    h, w = a.shape[:2]
    return max((float(a[int((d.uv.y % 1) * (h - 1)), int((d.uv.x % 1) * (w - 1)), 0]) for d in o.data.uv_layers.active.data),
               default=0.0)


out_src = bpy.data.materials["OUT_color1"]
glass_src = bpy.data.materials["Light_glass_Mat"]
principled(glass_src).inputs["Alpha"].default_value = 0.16  # far camı: içi görünsün
mask = lamp_mask(out_src)
for g in [g for g in groups if g.startswith("Lamp_")]:
    key = g.split("_")[1]
    if key in LAMP_FLAT:
        col, rough = LAMP_FLAT[key]
        mat = new_mat(g, col, 0.0, rough)
        for o in groups[g]:
            o.data.materials.clear()
            o.data.materials.append(mat)
        continue
    if key == "Head":  # ana far: saydam cam, yayılımı uygulama açar
        log("far malzemeleri", g, sorted({mat_of(o) for o in groups[g]}))
        mat = glass_src.copy()
        mat.name = g
        targets = groups[g]
    else:
        # cam kapaklar boyanmadan gövdede kalır; ışıyan parça dokulu olandır
        for o in [o for o in groups[g] if mat_of(o) != "OUT_color1"]:
            groups[g].remove(o)
            put("Tailgate" if g == "Lamp_TailCenter" else "Body", o)
        targets = groups[g]
        mat = out_src.copy()
        mat.name = g
        socket_image(mat, "Emission Color").image = mask
        principled(mat).inputs["Emission Strength"].default_value = 1.0
        log("maske kapsaması", g, round(max((uv_coverage(o, mask) for o in targets), default=0.0), 2), "parça", len(targets))
    for o in targets:
        o.data.materials.clear()
        o.data.materials.append(mat)
# Gövdede kalan OUT_color1 parçaları kendiliğinden ışımaz.
principled(out_src).inputs["Emission Strength"].default_value = 0.0

reflector = new_mat("Reflector_Red", (0.22, 0.006, 0.006), 0.0, 0.18, coat=1.0)
reflector.use_backface_culling = False
for o in groups.get("Reflector", []):
    o.data.materials.clear()
    o.data.materials.append(reflector)

# Grupları birleştir (aynı malzemeler tek çizime iner)
final = {}
for g, objs in groups.items():
    final[g] = join(objs, g)

# Lambalar hangi düğüme bağlı: yalnız bagajdaki orta şerit kapakla döner.
TAILGATE_CHILD = ("Lamp_TailCenter",)  # üçüncü stop tavan rüzgârlığında, gövdede kalır
WHEEL_CHILD = {}

# ---------------------------------------------------------------------------------------------------------------
# 4. Bagaj menteşesi: kapağın en üst ön kenarı

tg = final["Tailgate"]
mn, mx = bbox(tg)
hinge = (0.0, mn[1] + 0.02, mx[2] - 0.01)
set_origin(tg, hinge)
for c in TAILGATE_CHILD:
    if final.get(c):
        ch = final[c]
        set_origin(ch, hinge)
        ch.parent = tg
        ch.location = (0, 0, 0)
log("bagaj menteşesi", [round(v, 3) for v in hinge])

# Kapı menteşeleri: kapının ön kenarı, dikey eksen. Cam (orijin menteşede) ve ayna sinyali kapıyla birlikte döner.
for d in DOORS:
    dr = final[d]
    dmn, dmx = bbox(dr)
    sgn = 1 if d.endswith("L") else -1
    dh = (sgn * 0.86, dmn[1] + 0.04, 0.35)
    children = [d.replace("Door", "Glass")] + (["Lamp_Mirror_" + d[-1]] if d[4] == "F" else [])
    for c in children:
        if final.get(c):
            ch = final[c]
            set_origin(ch, dh)
            ch.parent = dr
            ch.location = (0, 0, 0)
    set_origin(dr, dh)
    log("kapı", d, "menteşe", [round(v, 3) for v in dh], "cam", d.replace("Door", "Glass") in final)

# Kaput menteşesi arka kenarda; altı koyu astar (tek yüzlü sac açılınca görünmez olmasın).
hood = final["Hood"]
hmn, hmx = bbox(hood)
liner = hood.copy()
liner.data = hood.data.copy()
sc.collection.objects.link(liner)
liner.data.transform(mu.Matrix.Translation((0, 0, -0.008)))
liner.data.flip_normals()
liner.data.materials.clear()
liner.data.materials.append(new_mat("Hood_Liner", (0.03, 0.032, 0.035), 0.0, 0.7))
for f in liner.data.polygons:
    f.material_index = 0
hood = final["Hood"] = join([hood, liner], "Hood")
hood_hinge = (0.0, hmx[1] - 0.02, hmx[2] - 0.015)
set_origin(hood, hood_hinge)
log("kaput menteşesi", [round(v, 3) for v in hood_hinge], "ön", [round(v, 3) for v in hmn])

# Lastikler: tekerlek başına ayrı malzeme (uygulama düşük basınçlı lastiği tek başına boyar).
for w in ("FL", "FR", "RL", "RR"):
    ob = final.get("Wheel_" + w)
    n = 0
    for i, m in enumerate(ob.data.materials if ob else []):
        if m.name.startswith("tire_mat"):
            c = bpy.data.materials["tire_mat"].copy()
            c.name = "Tire_" + w
            ob.data.materials[i] = c
            n += 1
    assert n, "lastik yok: " + w

# ---------------------------------------------------------------------------------------------------------------
# 5. Cam tavan: kayan ön panel orijini kendi arka kenarında; perde ekle

sg = final["SunroofGlass"]
smn, smx = bbox(sg)
set_origin(sg, (0.0, smx[1], smx[2]))

# Perde: ön cam açıklığından arka camın sonuna kadar, camın 3 cm altında; orijin arka kenarda (açılınca arkaya toplanır)
shade_mn = (-0.40, -0.25, 1.585)
shade_mx = (0.40, 1.08, 1.59)
bm = bmesh.new()
box(bm, shade_mn, shade_mx)
me = bpy.data.meshes.new("Shade")
bm.to_mesh(me)
bm.free()
shade = bpy.data.objects.new("Shade", me)
sc.collection.objects.link(shade)
shade.data.materials.append(new_mat("Shade_Fabric", (0.30, 0.29, 0.28), 0.0, 0.9))
set_origin(shade, (0.0, shade_mx[1], shade_mx[2]))
final["Shade"] = shade

# ---------------------------------------------------------------------------------------------------------------
# 6. Kaba iç mekân silüeti (açık tavandan bakınca boşluk görünmesin)

cabin = new_mat("Cabin", (0.025, 0.025, 0.027), 0.0, 0.85)
bm = bmesh.new()
for sx in (0.36, -0.36):                       # ön koltuklar: oturak + sırt + başlık
    box(bm, (sx - 0.25, -0.55, 0.50), (sx + 0.25, 0.0, 0.66))
    box(bm, (sx - 0.24, -0.02, 0.60), (sx + 0.24, 0.12, 1.20))
    box(bm, (sx - 0.12, 0.0, 1.20), (sx + 0.12, 0.12, 1.33))
box(bm, (-0.70, 0.45, 0.52), (0.70, 1.00, 0.68))  # arka koltuk
box(bm, (-0.70, 0.95, 0.62), (0.70, 1.10, 1.18))
box(bm, (-0.80, -1.30, 0.72), (0.80, -0.85, 1.02))  # torpido
box(bm, (-0.65, -1.30, 0.40), (0.65, 1.40, 0.50))   # taban (arkada tamponun altından görünmesin)
box(bm, (-0.64, 1.08, 0.50), (0.64, 1.68, 0.73))    # bagaj tabanı
box(bm, (-0.50, 1.68, 0.50), (0.50, 1.82, 0.73))    # eşiğe doğru daralır (köşeden dışarı taşmasın)
box(bm, (-0.66, 1.06, 0.72), (0.66, 1.12, 1.24))    # arka koltuk sırtı (bagaj tarafı)
for sx in (-0.67, 0.63):                            # bagaj yan döşemeleri
    box(bm, (sx, 1.10, 0.72), (sx + 0.04, 1.70, 1.05))
box(bm, (-0.10, -0.85, 0.50), (0.10, -0.10, 0.75))  # orta konsol
box(bm, (-0.70, -2.12, 0.74), (0.70, -1.28, 0.78))  # motor boşluğu tabanı
box(bm, (-0.38, -1.88, 0.78), (0.38, -1.42, 0.87))  # motor kapağı
box(bm, (-0.68, -1.36, 0.78), (0.68, -1.28, 0.96))  # göğüs duvarı
box(bm, (0.46, -1.75, 0.78), (0.64, -1.50, 0.88))   # akü
box(bm, (-0.62, -2.08, 0.78), (0.62, -1.98, 0.84))  # ön travers
me = bpy.data.meshes.new("Cabin")
bm.to_mesh(me)
bm.free()
cab = bpy.data.objects.new("Cabin", me)
sc.collection.objects.link(cab)
cab.data.materials.append(cabin)

# ---------------------------------------------------------------------------------------------------------------
# 7. Jantlar: Türkiye jantı, dört tekerleğe yerleştir

rim_src = rim.build_rim("RimSrc", radius=RIM_R)
for fy, y in (("F", WHEEL_Y[0]), ("R", WHEEL_Y[1])):
    for sd, sgn in (("L", 1), ("R", -1)):
        r = rim_src.copy()
        r.data = rim_src.data.copy()
        sc.collection.objects.link(r)
        # dış yüz +X'e bakıyor; sağ tarafta aynala (dönüş yönü de aynalanır, gerçekte de öyle)
        r.data.transform(mu.Matrix.Scale(sgn, 4, (1, 0, 0)))
        if sgn < 0:
            r.data.flip_normals()
        r.location = (sgn * (WHEEL_X - 0.004), y, WHEEL_Z)
        name = "Wheel_" + fy + sd
        w = final.get(name)
        if w:
            set_origin(w, (sgn * WHEEL_X * 0.9, y, WHEEL_Z))
            r.parent = w
            r.location = (sgn * (WHEEL_X - 0.004) - w.location.x, 0, 0)
bpy.data.objects.remove(rim_src)

# Arka köşelerdeki sabit küçük camlar bakış açısı yüzünden kapı camlarından açık görünür: yansıması kısılmış kendi malzemesi.
quarter = bpy.data.materials["Window_Mat"].copy()
quarter.name = QUARTER_GLASS
body = final["Body"]
slot = next(i for i, m in enumerate(body.data.materials) if m.name == "Window_Mat")
body.data.materials.append(quarter)
n = 0
for f in body.data.polygons:
    c = f.center + body.location
    if f.material_index == slot and c.y > 0.8 and abs(c.x) > 0.55 and abs(f.normal.x) > 0.6:
        f.material_index = len(body.data.materials) - 1
        n += 1
log("arka köşe camı yüzeyi", n)

# ---------------------------------------------------------------------------------------------------------------
# 8. Malzemeler: camlar opak koyu yansımalı, gövde boyası parlak; geçirgenlik eklentisi kaldırılır

for m in bpy.data.materials:
    if not m.use_nodes:
        continue
    p = principled(m)
    if "Transmission Weight" in p.inputs:
        p.inputs["Transmission Weight"].default_value = 0.0
    if m.name in GLASS:
        if m.name == "dark_glass":  # cam tavan: perde görünsün diye hafif saydam
            p.inputs["Base Color"].default_value = (0.01, 0.012, 0.014, 1)
            p.inputs["Alpha"].default_value = 0.72
            m.surface_render_method = "BLENDED"
        else:
            p.inputs["Base Color"].default_value = (0.015, 0.017, 0.02, 1)
            p.inputs["Alpha"].default_value = 1.0
            m.surface_render_method = "DITHERED"
        p.inputs["Metallic"].default_value = 0.0
        p.inputs["Roughness"].default_value = 0.04
        p.inputs["Coat Weight"].default_value = 1.0
        p.inputs["Coat Roughness"].default_value = 0.02
        if m.name == QUARTER_GLASS:  # cila yok, yansıma doğrudan renkten (kapı camlarıyla benzer ton)
            p.inputs["Coat Weight"].default_value = 0.0
            p.inputs["Metallic"].default_value = 1.0
            p.inputs["Base Color"].default_value = (0.072, 0.077, 0.085, 1)
        for l in list(m.node_tree.links):  # dokuyu kopar, düz renk
            if l.to_socket == p.inputs["Base Color"]:
                m.node_tree.links.remove(l)
    # Camlar, lambalar, perde ve kabin iki yüzlü: açık bagaj camı ve tavan altı her açıdan görünsün.
    if m.name in GLASS or m.name.startswith("Lamp_") or m.name in ("Shade_Fabric", "Cabin", "Glass_Surr_Mat"):
        m.use_backface_culling = False
    if m.name == "CarPaint":
        p.inputs["Coat Weight"].default_value = 1.0
        p.inputs["Coat Roughness"].default_value = 0.03

# ---------------------------------------------------------------------------------------------------------------
# 9. Dokuları küçült (uzaktan bakılan sahne: 512 yeterli)

keep = {mask.name, socket_image(out_src, "Base Color").image.name}  # lamba ayrıntıları 1024 kalır
for img in bpy.data.images:
    if img.name not in keep and img.size[0] > 512:
        img.scale(512, 512)
        img.pack()  # değişmeyen görüntü yeniden paketlenmez (paketli veri boşalır)

# ---------------------------------------------------------------------------------------------------------------
# Sahne öğeleri (doku küçültmeden sonra: platform dokusu 1024 kalır)

car_z = min(bbox(final["Wheel_" + w])[0][2] for w in ("FL", "FR", "RL", "RR"))
bpy.context.view_layer.update()
final["Platform"] = stage.platform(sc, car_y=(-2.41, 2.20), ground=car_z)
final["Beam"] = stage.beams(sc)
log("zemin", round(car_z, 3))

# ---------------------------------------------------------------------------------------------------------------
# 10. Kök düğüm ve dışa aktar (glTF Y-yukarı; Blender dışa aktarıcısı çevirir)

root = bpy.data.objects.new("Jaecoo7", None)
sc.collection.objects.link(root)
for name, ob in final.items():
    if ob and ob.parent is None:
        ob.parent = root
cab.parent = root
for o in sc.objects:
    if o.type == "MESH" and o.parent is None:
        o.parent = root

bpy.ops.object.select_all(action="SELECT")
bpy.ops.export_scene.gltf(
    filepath=DST, export_format="GLB", use_selection=False, export_apply=False,
    export_image_format="AUTO", export_extras=False, export_cameras=False, export_lights=False,
    export_animations=False, export_yup=True,
    export_draco_mesh_compression_enable=True, export_draco_mesh_compression_level=7,
    export_draco_position_quantization=14, export_draco_normal_quantization=10, export_draco_texcoord_quantization=12,
)
stage.make_unlit(DST, ("Platform_", "Beam_"))
log("yazıldı", DST, os.path.getsize(DST) // 1024, "KB")
bpy.ops.wm.save_as_mainfile(filepath=os.path.splitext(DST)[0] + ".blend")
