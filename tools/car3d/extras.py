"""jaecoo7.glb son işlemi (Blender gerekmez): havadaki huzme yerine yumuşak yatay ışık yelpazesi, ön ve arka plaka yüzeyi.

    python3 tools/car3d/extras.py <prepare_j7 çıktısı.glb> <çıktı.glb>

Plaka dokusu uygulamada çizilir (LicensePlate); buradaki doku yer tutucudur. Koordinatlar glTF: burun +Z, sol +X.
"""
import json
import struct
import sys
import zlib

BEAM_Y, BEAM_Z0, BEAM_Z1, BEAM_W0, BEAM_W1 = 0.64, 2.16, 3.75, 0.80, 1.15
# Modeldeki siyah plaka yuvaları (düz ön/arka görünümde iki açıdan ölçüldü): merkez, genişlik, yükseklik. Yuvayı örtsün diye
# her kenardan 2 mm taşar ve yüzeyin 5 mm önünde durur.
FRONT = ((0.0, 0.5305, 2.419), 0.519, 0.145)
REAR = ((0.0, 0.990, -2.021), 0.487, 0.156)


def png(w, h, pixel):
    raw = b"".join(b"\x00" + b"".join(bytes(pixel(x, y)) for x in range(w)) for y in range(h))
    chunk = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


def smooth(t):
    t = max(0.0, min(1.0, t))
    return t * t * (3 - 2 * t)


def beam_pixel(x, y):
    u = x / 127 * 2 - 1          # yan
    t = y / 127                  # farlardan uzaklık
    a = 0.42 * smooth(t / 0.10) * (1 - t) ** 1.6 * smooth((1 - abs(u)) / 0.55)
    return (224, 240, 255, int(a * 255 + 0.5))


def main(src, dst):
    data = open(src, "rb").read()
    jlen = struct.unpack("<I", data[12:16])[0]
    doc = json.loads(data[20:20 + jlen])
    binary = bytearray(data[20 + jlen + 8:])
    binary = binary[:doc["buffers"][0]["byteLength"]]

    def view(blob, target=None):
        while len(binary) % 4:
            binary.append(0)
        v = {"buffer": 0, "byteOffset": len(binary), "byteLength": len(blob)}
        if target:
            v["target"] = target
        binary.extend(blob)
        doc["bufferViews"].append(v)
        return len(doc["bufferViews"]) - 1

    def accessor(values, kind, comp, fmt, target, bounds=False):
        flat = [c for v in values for c in (v if isinstance(v, (tuple, list)) else (v,))]
        a = {"bufferView": view(struct.pack("<%d%s" % (len(flat), fmt), *flat), target), "componentType": comp,
             "count": len(values), "type": kind}
        if bounds:
            a["min"] = [min(v[i] for v in values) for i in range(3)]
            a["max"] = [max(v[i] for v in values) for i in range(3)]
        doc["accessors"].append(a)
        return len(doc["accessors"]) - 1

    def quad(corners, uvs, normal, material):
        return {"attributes": {"POSITION": accessor(corners, "VEC3", 5126, "f", 34962, True),
                               "NORMAL": accessor([normal] * 4, "VEC3", 5126, "f", 34962),
                               "TEXCOORD_0": accessor(uvs, "VEC2", 5126, "f", 34962)},
                "indices": accessor([0, 2, 1, 1, 2, 3], "SCALAR", 5123, "H", 34963), "material": material}

    def texture(blob):
        doc["images"].append({"bufferView": view(blob), "mimeType": "image/png"})
        doc["samplers"].append({"minFilter": 9987, "magFilter": 9729, "wrapS": 33071, "wrapT": 33071})
        doc["textures"].append({"source": len(doc["images"]) - 1, "sampler": len(doc["samplers"]) - 1})
        return len(doc["textures"]) - 1

    doc.setdefault("samplers", [])
    uvs = [(0, 0), (1, 0), (0, 1), (1, 1)]  # sol üst, sağ üst, sol alt, sağ alt

    # Huzme: tek yatay yelpaze, dokunun üstü farlarda
    beam_mat = next(i for i, m in enumerate(doc["materials"]) if m["name"] == "Beam_Air")
    doc["materials"][beam_mat]["pbrMetallicRoughness"]["baseColorTexture"] = {"index": texture(png(128, 128, beam_pixel))}
    beam_node = next(n for n in doc["nodes"] if n.get("name") == "Beam")
    doc["meshes"][beam_node["mesh"]]["primitives"] = [quad(
        [(-BEAM_W0, BEAM_Y, BEAM_Z0), (BEAM_W0, BEAM_Y, BEAM_Z0), (-BEAM_W1, BEAM_Y, BEAM_Z1), (BEAM_W1, BEAM_Y, BEAM_Z1)],
        uvs, (0.0, 1.0, 0.0), beam_mat)]

    # Plakalar
    doc["materials"].append({"name": "NumberPlate", "doubleSided": True, "extensions": {"KHR_materials_unlit": {}},
                             "pbrMetallicRoughness": {"baseColorFactor": [1, 1, 1, 1], "metallicFactor": 0,
                                                      "baseColorTexture": {"index": texture(png(4, 4, lambda x, y: (250, 250, 248, 255)))}}})
    plate_mat = len(doc["materials"]) - 1

    def plate(name, slot, facing, parent):
        (cx, cy, cz), width, height = slot
        origin = parent.get("translation", [0, 0, 0])
        x, y, z = cx - origin[0], cy - origin[1], cz - origin[2]
        left, right = x - facing * width / 2, x + facing * width / 2
        top, bottom = y + height / 2, y - height / 2
        doc["meshes"].append({"name": name, "primitives": [quad(
            [(left, top, z), (right, top, z), (left, bottom, z), (right, bottom, z)], uvs, (0.0, 0.0, float(facing)), plate_mat)]})
        doc["nodes"].append({"name": name, "mesh": len(doc["meshes"]) - 1})
        parent.setdefault("children", []).append(len(doc["nodes"]) - 1)

    plate("PlateFront", FRONT, 1, doc["nodes"][doc["scenes"][0]["nodes"][0]])
    plate("PlateRear", REAR, -1, next(n for n in doc["nodes"] if n.get("name") == "Tailgate"))  # bagajla birlikte kalkar

    doc["buffers"][0]["byteLength"] = len(binary)
    js = json.dumps(doc, separators=(",", ":")).encode()
    js += b" " * (-len(js) % 4)
    binary.extend(b"\x00" * (-len(binary) % 4))
    out = (b"glTF" + struct.pack("<II", 2, 12 + 8 + len(js) + 8 + len(binary))
           + struct.pack("<I", len(js)) + b"JSON" + js + struct.pack("<I", len(binary)) + b"BIN\x00" + bytes(binary))
    open(dst, "wb").write(out)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
