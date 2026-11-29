"""
Jaecoo 7 (Türkiye) jantı: 5 geniş, kanat gibi eğik kol; kol üstleri işlenmiş gri, aralar karbon desenli koyu panel,
parlak siyah gövde ve işlenmiş dış dudak. Blender içinde bmesh ile sıfırdan üretilir (prepare_j7.py çağırır).

Jant yerel ekseni: dönme ekseni +X (dış yüz +X'e bakar), merkez orijinde. Ölçüler metre.
"""
import math
import os
import tempfile

import bmesh
import bpy


def _mat(name, color, metallic, roughness, clearcoat=0.0):
    m = bpy.data.materials.get(name) or bpy.data.materials.new(name)
    m.use_nodes = True
    p = m.node_tree.nodes.get("Principled BSDF")
    p.inputs["Base Color"].default_value = (*color, 1.0)
    p.inputs["Metallic"].default_value = metallic
    p.inputs["Roughness"].default_value = roughness
    if "Coat Weight" in p.inputs:
        p.inputs["Coat Weight"].default_value = clearcoat
    m.diffuse_color = (*color, 1.0)
    return m


def _carbon_material():
    """Kollar arasındaki dolgu: koyu gri, ince çapraz örgü (256 px doku, tekrar eden)."""
    m = _mat("Rim_Carbon", (0.05, 0.05, 0.055), 0.2, 0.45)
    n = 64
    img = bpy.data.images.new("rim_carbon", n, n)
    px = []
    for y in range(n):
        for x in range(n):
            # 2x2 dimi örgü: her 8 pikselde çapraz bant
            band = ((x // 8) + (y // 8)) % 2
            t = ((x + y) % 8) / 8.0 if band else ((x - y) % 8) / 8.0
            v = 0.035 + 0.05 * (0.5 + 0.5 * math.cos(t * math.tau))
            px += [v, v, v * 1.05, 1.0]
    img.pixels = px
    # dışa aktarıcı yalnız diskte/paketli veriyi okur: PNG'ye yaz, geri yükle, paketle
    path = os.path.join(tempfile.gettempdir(), "rim_carbon.png")
    img.filepath_raw = path
    img.file_format = "PNG"
    img.save()
    bpy.data.images.remove(img)
    img = bpy.data.images.load(path)
    img.name = "rim_carbon"
    img.pack()
    nt = m.node_tree
    tex = nt.nodes.new("ShaderNodeTexImage")
    tex.image = img
    tex.interpolation = "Closest"
    uv = nt.nodes.new("ShaderNodeUVMap")
    nt.links.new(uv.outputs["UV"], tex.inputs["Vector"])
    nt.links.new(tex.outputs["Color"], nt.nodes["Principled BSDF"].inputs["Base Color"])
    return m


def _polar(r, a, x):
    """Jant düzleminde (Y,Z) kutupsal nokta, X derinlik."""
    return (x, r * math.cos(a), r * math.sin(a))


def build_rim(name="Rim", radius=0.255, width=0.20, spokes=5):
    gloss = _mat("Rim_Black", (0.012, 0.012, 0.014), 0.0, 0.18, clearcoat=1.0)
    machined = _mat("Rim_Machined", (0.80, 0.81, 0.82), 0.85, 0.32)
    carbon = _carbon_material()
    mats = [gloss, machined, carbon]

    me = bpy.data.meshes.new(name)
    ob = bpy.data.objects.new(name, me)
    bpy.context.scene.collection.objects.link(ob)
    for m in mats:
        me.materials.append(m)
    bm = bmesh.new()
    uv_layer = bm.loops.layers.uv.new("UVMap")
    seg = 96

    def ring(r0, r1, x0, x1, mat, segs=seg):
        """r0..r1 arası halka yüzeyi, x0'dan x1'e eğimli."""
        v0 = [bm.verts.new(_polar(r0, i / segs * math.tau, x0)) for i in range(segs)]
        v1 = [bm.verts.new(_polar(r1, i / segs * math.tau, x1)) for i in range(segs)]
        for i in range(segs):
            j = (i + 1) % segs
            f = bm.faces.new((v0[i], v0[j], v1[j], v1[i]))
            f.material_index = mat
            f.smooth = True
        return v0, v1

    rim_in = radius - 0.022
    face_x = 0.0           # dış yüz düzlemi
    deep = -0.045          # karbon panellerin oturduğu derinlik
    # Dış dudak: işlenmiş, ince; arkasında parlak siyah omuz
    ring(radius, radius - 0.010, face_x - 0.004, face_x, 1)
    ring(radius - 0.010, rim_in, face_x, face_x - 0.006, 0)
    # İç fıçı (lastik içinde, yalnızca dudak arkasından görünür)
    ring(rim_in, rim_in, face_x - 0.006, -width, 0)
    # Fıçının içi: karbon tabanın arkası kapalı görünsün diye derin disk
    ring(rim_in, 0.07, deep, deep, 2)

    # Göbek: parlak siyah, hafif kubbe ve bijon yuvaları
    ring(0.07, 0.055, deep, face_x + 0.004, 0, segs=60)
    ring(0.055, 0.0001, face_x + 0.004, face_x + 0.010, 0, segs=60)

    # Kollar: köşeli, dönme yönünde eğik geniş kanat. Her kesit (r, arka kenar açısı, ön kenar açısı, yüz malzemesi):
    # göbekte dar, ortada en geniş düz işlenmiş dörtgen, dış uçta parlak siyah ve öne eğilerek dudağa bağlanır.
    # Ön kenar boyunca ince işlenmiş şerit dudağa kadar uzanır (fotoğraftaki gümüş çizgi).
    prof = [
        (0.060, -11, 11, 1),
        (0.095, -9, 19, 1),
        (0.175, -2, 33, 1),   # işlenmiş yüzün dış kenarı (düz kesik)
        (0.180, -1, 33, 0),
        (0.215, 9, 35, 0),
        (rim_in + 0.003, 19, 37, 0),
    ]
    stripe = 2.2  # derece: ön kenardaki işlenmiş şerit genişliği
    for s in range(spokes):
        base = s / spokes * math.tau

        def P(r, deg, x):
            return bm.verts.new(_polar(r, base + math.radians(deg), x))

        rows = []
        for r, at, al, mat in prof:
            k = (r - 0.06) / (rim_in - 0.06)
            xtop = face_x + 0.010 - 0.012 * max(0.0, k - 0.45)  # dış uç dudağa doğru alçalır
            rows.append(dict(
                t=P(r, at, xtop), l=P(r, al, xtop), s=P(r, al - stripe, xtop),
                bt=P(r, at, deep), bl=P(r, al, deep), mat=mat,
            ))
        for a, b in zip(rows, rows[1:]):
            mat = a["mat"] if a["mat"] == b["mat"] else 0
            f = bm.faces.new((a["t"], b["t"], b["s"], a["s"])); f.material_index = mat
            f2 = bm.faces.new((a["s"], b["s"], b["l"], a["l"])); f2.material_index = 1
            f3 = bm.faces.new((a["bt"], b["bt"], b["t"], a["t"])); f3.material_index = 0
            f4 = bm.faces.new((a["l"], b["l"], b["bl"], a["bl"])); f4.material_index = 0
            for ff in (f, f2):
                ff.smooth = False

    # Bijonlar: 5 adet, işlenmiş
    for s in range(5):
        a = (s + 0.5) / 5 * math.tau
        cy, cz = 0.040 * math.cos(a), 0.040 * math.sin(a)
        r = 0.0075
        vs = [bm.verts.new((face_x + 0.016, cy + r * math.cos(t / 8 * math.tau), cz + r * math.sin(t / 8 * math.tau))) for t in range(8)]
        f = bm.faces.new(vs); f.material_index = 1

    # Karbon için UV: düzlemsel (Y,Z) projeksiyon, 6 cm'de bir tekrar
    for f in bm.faces:
        for l in f.loops:
            l[uv_layer].uv = (l.vert.co.y / 0.06, l.vert.co.z / 0.06)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(me)
    bm.free()
    return ob
