package com.mapcontrol.launcher

import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 3D araçta dokunulan noktanın hangi cama geldiğini bulur (saf): cam dörtgenleri kamerayla ekrana izdüşürülür. Çizicinin
 * seçim sorgusu yerine bu kullanılır: saydam cam ve tek parça gövde yüzünden belirsiz kalmaz, sonuç hemen gelir.
 * Koordinatlar model uzayında (x sol +, y yukarı, z ileri), ekran sonucu piksel (sol üst köşe 0,0).
 */
internal object CarTapProjection {

    /** Köşeler sırayla ([x,y,z] dörtlüsü), [normal] yüzün dışa bakan yönü (arkası dönük yüz dokunulamaz). */
    class Face(val target: GlassTarget, val corners: Array<FloatArray>, val normal: FloatArray)

    class Camera(val eye: FloatArray, val center: FloatArray, val fovYDeg: Double, val width: Int, val height: Int)

    /** Nokta kameranın arkasındaysa null. */
    fun project(c: Camera, p: FloatArray): FloatArray? {
        val f = normalize(sub(c.center, c.eye))
        val r = normalize(cross(f, floatArrayOf(0f, 1f, 0f)))
        val u = cross(r, f)
        val d = sub(p, c.eye)
        val depth = dot(d, f)
        if (depth <= 0.1f) return null
        val t = tan(Math.toRadians(c.fovYDeg / 2.0)).toFloat()
        val aspect = c.width.toFloat() / c.height
        val nx = dot(d, r) / (depth * t * aspect)
        val ny = dot(d, u) / (depth * t)
        return floatArrayOf((nx + 1f) / 2f * c.width, (1f - ny) / 2f * c.height)
    }

    /** Yüzün ekrandaki köşeleri; arkası dönükse (ya da çok yan duruyorsa) null. */
    fun outline(c: Camera, face: Face): List<FloatArray>? {
        val mid = FloatArray(3) { k -> face.corners.sumOf { it[k].toDouble() }.toFloat() / face.corners.size }
        if (dot(normalize(sub(c.eye, mid)), normalize(face.normal)) < MIN_FACING) return null
        return face.corners.map { project(c, it) ?: return null }
    }

    /** (x, y) hangi yüze geliyor; birden çoksa kameraya en yakın olanı. */
    fun hit(c: Camera, faces: List<Face>, x: Float, y: Float): Face? = faces
        .filter { f -> outline(c, f)?.let { inside(it, x, y) } == true }
        .minByOrNull { f -> f.corners.minOf { len(sub(it, c.eye)) } }

    fun inside(poly: List<FloatArray>, x: Float, y: Float): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val (xi, yi) = poly[i][0] to poly[i][1]
            val (xj, yj) = poly[j][0] to poly[j][1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** Yan cam yüzü: kutunun altında dış kenar, üstünde iç kenar (cam içeri eğik). [lo] / [hi] model uzayında kutu. */
    fun windowFace(index: Int, lo: FloatArray, hi: FloatArray): Face {
        val left = (lo[0] + hi[0]) > 0f
        val outer = if (left) hi[0] else lo[0]
        val inner = if (left) lo[0] else hi[0]
        return Face(
            GlassTarget.Window(index),
            arrayOf(
                floatArrayOf(outer, lo[1], lo[2]), floatArrayOf(outer, lo[1], hi[2]),
                floatArrayOf(inner, hi[1], hi[2]), floatArrayOf(inner, hi[1], lo[2]),
            ),
            floatArrayOf(if (left) 1f else -1f, 0.35f, 0f),
        )
    }

    /** Panoramik tavan yüzü (yatay dikdörtgen). */
    fun roofFace(halfWidth: Float, y: Float, backZ: Float, frontZ: Float): Face = Face(
        GlassTarget.Roof,
        arrayOf(
            floatArrayOf(-halfWidth, y, backZ), floatArrayOf(halfWidth, y, backZ),
            floatArrayOf(halfWidth, y, frontZ), floatArrayOf(-halfWidth, y, frontZ),
        ),
        floatArrayOf(0f, 1f, 0f),
    )

    private const val MIN_FACING = 0.08f

    private fun sub(a: FloatArray, b: FloatArray) = floatArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun cross(a: FloatArray, b: FloatArray) =
        floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    private fun len(a: FloatArray) = sqrt(dot(a, a))
    private fun normalize(a: FloatArray): FloatArray {
        val l = len(a)
        return if (l == 0f) a else floatArrayOf(a[0] / l, a[1] / l, a[2] / l)
    }
}
