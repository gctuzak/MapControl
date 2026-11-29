"""
Sahne öğeleri (prepare_j7.py çağırır): döner platform (üst yüzde halkalar ve araç altı gölgesi, yan duvar, alt ışık
halesi) ve far huzmesi. Hepsi ışıktan etkilenmeyen (KHR_materials_unlit) düz dokulu parçalardır; kamera sabit dünyanın
çevresinde döndüğü için pişirilmiş gölge her bakış açısında doğru yerde kalır. Koordinatlar Blender (burun -Y, yukarı +Z).
"""
import json
import math
import struct

import bmesh
import bpy
import numpy as np

# Araç boyu değişmeden platform görünümün yan kenarlarına sığar (kamera yalnız araca göre kurulur).
RADIUS = 2.08
HEIGHT = 0.16
SEG = 128
TOP_PX = 1024
BEAM_SEG = 10


def _image(name, rgba):
    h, w = rgba.shape[:2]
    img = bpy.data.images.new(name, w, h, alpha=True)
    img.pixels.foreach_set(rgba.astype(np.float32).ravel())
    img.pack()
    return img


def _material(name, rgba, blend=False):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    nt = m.node_tree
    p = next(n for n in nt.nodes if n.type == "BSDF_PRINCIPLED")
    t = nt.nodes.new("ShaderNodeTexImage")
    t.image = _image(name, rgba)
    t.extension = "EXTEND"
    nt.links.new(t.outputs["Color"], p.inputs["Base Color"])
    p.inputs["Metallic"].default_value = 0.0
    p.inputs["Roughness"].default_value = 1.0
    if blend:
        nt.links.new(t.outputs["Alpha"], p.inputs["Alpha"])
        m.surface_render_method = "BLENDED"
        m.use_backface_culling = False
    else:
        m.use_backface_culling = True
    return m


def _object(sc, name, quads, mats):
    """quads: (köşeler, uv'ler, malzeme sırası) listesi."""
    bm = bmesh.new()
    uv = bm.loops.layers.uv.new("UVMap")
    for pts, uvs, slot in quads:
        f = bm.faces.new([bm.verts.new(p) for p in pts])
        f.material_index = slot
        for loop, c in zip(f.loops, uvs):
            loop[uv].uv = c
    me = bpy.data.meshes.new(name)
    bm.to_mesh(me)
    bm.free()
    for m in mats:
        me.materials.append(m)
    ob = bpy.data.objects.new(name, me)
    sc.collection.objects.link(ob)
    return ob


def _rgb(c):
    return np.array(c, dtype=np.float32) / 255.0


def _top_texture(car_y):
    n = TOP_PX
    g = (np.arange(n) + 0.5) / n * 2 - 1
    x, y = np.meshgrid(g, g)
    r = np.hypot(x, y)
    px = 2.0 / n
    # orta koyuca gri, kenara doğru hafif açılır
    t = np.clip(r, 0, 1)[..., None] ** 2
    col = _rgb((72, 71, 71)) * (1 - t) + _rgb((86, 85, 85)) * t
    # eş merkezli ince halkalar
    for rr, w, a in ((0.60, 0.004, 0.07), (0.76, 0.004, 0.09), (0.89, 0.006, 0.12), (0.985, 0.008, 0.20)):
        line = np.clip(1.0 - (np.abs(r - rr) - w) / px, 0.0, 1.0)
        col += (line * a)[..., None]
    # araç altı temas gölgesi: yuvarlak köşeli dikdörtgen, yumuşak kenar
    mx, my = x * RADIUS, y * RADIUS
    hx, hy, rad = 0.96, (car_y[1] - car_y[0]) / 2 - 0.30, 0.55
    qx = np.abs(mx) - (hx - rad)
    qy = np.abs(my) - (hy - rad)
    d = np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - rad
    soft = np.clip(0.5 - d / 0.9, 0.0, 1.0)
    core = np.clip(0.5 - (d + 0.18) / 0.35, 0.0, 1.0)
    col *= (1.0 - 0.38 * soft - 0.34 * core)[..., None]
    out = np.ones((n, n, 4), dtype=np.float32)
    out[..., :3] = np.clip(col, 0, 1)
    return out


def _side_texture():
    h, w = 64, 4
    v = (np.arange(h) + 0.5) / h  # 0 alt, 1 üst
    col = _rgb((22, 22, 23))[None, :] + (v[:, None] ** 1.5) * (_rgb((56, 55, 55)) - _rgb((22, 22, 23)))[None, :]
    col[v > 0.93] = _rgb((108, 107, 107))  # üst pah
    lip = np.exp(-((v - 0.10) / 0.05) ** 2)[:, None]
    col = col + lip * (_rgb((132, 130, 130)) - col)  # alt kenardaki ışık çizgisi
    out = np.ones((h, w, 4), dtype=np.float32)
    out[..., :3] = col[:, None, :]
    return out


def _glow_texture():
    h, w = 64, 4
    v = (np.arange(h) + 0.5) / h  # 0 iç, 1 dış
    out = np.ones((h, w, 4), dtype=np.float32)
    out[..., :3] = _rgb((160, 156, 156))
    out[..., 3] = (0.30 * (1.0 - v) ** 2)[:, None]
    return out


def platform(sc, car_y, ground):
    cy = (car_y[0] + car_y[1]) / 2
    top_z, bot_z = ground - 0.004, ground - 0.004 - HEIGHT
    mats = [
        _material("Platform_Top", _top_texture(car_y)),
        _material("Platform_Side", _side_texture()),
        _material("Platform_Glow", _glow_texture(), blend=True),
    ]
    ring = [(math.cos(2 * math.pi * i / SEG), math.sin(2 * math.pi * i / SEG)) for i in range(SEG)]

    def at(c, r, z):
        return (c[0] * r, cy + c[1] * r, z)

    def uv(c, r):
        return (c[0] * r / RADIUS * 0.5 + 0.5, c[1] * r / RADIUS * 0.5 + 0.5)

    quads = []
    for i in range(SEG):
        a, b = ring[i], ring[(i + 1) % SEG]
        quads.append(([(0, cy, top_z), at(a, RADIUS, top_z), at(b, RADIUS, top_z)],
                      [(0.5, 0.5), uv(a, RADIUS), uv(b, RADIUS)], 0))
        quads.append(([at(a, RADIUS, bot_z), at(b, RADIUS, bot_z), at(b, RADIUS, top_z), at(a, RADIUS, top_z)],
                      [(0, 0), (1, 0), (1, 1), (0, 1)], 1))
        r1 = RADIUS * 1.06
        quads.append(([at(a, RADIUS, bot_z), at(a, r1, bot_z), at(b, r1, bot_z), at(b, RADIUS, bot_z)],
                      [(0, 0), (0, 1), (1, 1), (1, 0)], 2))
    return _object(sc, "Platform", quads, mats)


def _beam_texture(strength, core):
    """u: huzmenin eni (0..1), v: farın ağzı (0) -> uç (1)."""
    h, w = 128, 64
    u = (np.arange(w) + 0.5) / w * 2 - 1
    v = (np.arange(h) + 0.5) / h
    across = np.clip(1.0 - u ** 2, 0, 1) ** core
    # iki uçta da sıfıra iner: farın ağzında kısa, uçta uzun yumuşak geçiş (sert kenar kalmaz)
    a0, a1 = np.clip(v / 0.18, 0, 1), np.clip((1.0 - v) / 0.75, 0, 1)
    along = (a0 * a0 * (3 - 2 * a0)) * (a1 * a1 * (3 - 2 * a1))
    out = np.ones((h, w, 4), dtype=np.float32)
    out[..., :3] = _rgb((225, 234, 255))
    out[..., 3] = strength * along[:, None] * across[None, :]
    return out


def beams(sc):
    """
    Havadaki huzme: her farın ağzından açılan, uzunlamasına kesişen yapraklar. Yapraklar boyunca dilimlenir (tek yamuk
    iki üçgende dokuyu büker). Zemine ayrı ışık yaprağı konmaz: huzme platformun dışına taştığı için havada leke kalır.
    """
    mats = [_material("Beam_Air", _beam_texture(0.24, 1.8), blend=True)]
    quads = []
    for side in (1, -1):
        start = np.array((side * 0.72, -2.30, 0.68))
        end = np.array((side * 0.90, -3.60, 0.36))
        for k in range(4):
            a = math.pi * k / 4
            d = np.array((math.cos(a), 0.0, math.sin(a)))
            w0, w1 = d * (0.10, 0, 0.05), d * (0.46, 0, 0.24)

            def row(t):
                c, w = start + (end - start) * t, w0 + (w1 - w0) * t
                return tuple(c - w), tuple(c + w)

            for i in range(BEAM_SEG):
                t0, t1 = i / BEAM_SEG, (i + 1) / BEAM_SEG
                (l0, r0), (l1, r1) = row(t0), row(t1)
                quads.append(([l0, r0, r1, l1], [(0, t0), (1, t0), (1, t1), (0, t1)], 0))
    return _object(sc, "Beam", quads, mats)


def make_unlit(path, prefixes):
    """Dışa aktarılan GLB'de adı [prefixes] ile başlayan malzemelere KHR_materials_unlit ekler."""
    data = open(path, "rb").read()
    jlen = struct.unpack_from("<I", data, 12)[0]
    doc = json.loads(data[20:20 + jlen])
    rest = data[20 + jlen:]
    n = 0
    for m in doc["materials"]:
        if m["name"].startswith(prefixes):
            m.setdefault("extensions", {})["KHR_materials_unlit"] = {}
            n += 1
    assert n == 4, n
    used = doc.setdefault("extensionsUsed", [])
    if "KHR_materials_unlit" not in used:
        used.append("KHR_materials_unlit")
    js = json.dumps(doc, separators=(",", ":")).encode()
    js += b" " * (-len(js) % 4)
    with open(path, "wb") as f:
        f.write(struct.pack("<III", 0x46546C67, 2, 12 + 8 + len(js) + len(rest)))
        f.write(struct.pack("<II", len(js), 0x4E4F534A) + js + rest)
