package com.mapcontrol.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarTapProjectionTest {

    private val center = floatArrayOf(0f, 0.8f, 0f)

    private fun camera(x: Float, y: Float, z: Float) =
        CarTapProjection.Camera(floatArrayOf(x, y, z), center, 28.0, 1000, 800)

    private val left = CarTapProjection.windowFace(0, floatArrayOf(0.63f, 1.11f, -0.02f), floatArrayOf(0.78f, 1.54f, 0.85f))
    private val right = CarTapProjection.windowFace(1, floatArrayOf(-0.78f, 1.11f, -0.02f), floatArrayOf(-0.63f, 1.54f, 0.85f))
    private val roof = CarTapProjection.roofFace(0.55f, 1.66f, -1.3f, 0.3f)
    private val faces = listOf(left, right, roof)

    private fun tapMiddle(c: CarTapProjection.Camera, f: CarTapProjection.Face): GlassTarget? {
        val o = CarTapProjection.outline(c, f) ?: return null
        val x = o.sumOf { it[0].toDouble() }.toFloat() / o.size
        val y = o.sumOf { it[1].toDouble() }.toFloat() / o.size
        return CarTapProjection.hit(c, faces, x, y)?.target
    }

    @Test fun centreProjectsToMiddle() {
        val p = CarTapProjection.project(camera(9f, 3f, 0f), center)!!
        assertEquals(500f, p[0], 0.5f)
        assertEquals(400f, p[1], 0.5f)
    }

    @Test fun onlyFacingSideIsTappable() {
        val fromLeft = camera(9f, 2.5f, 3f)
        assertEquals(GlassTarget.Window(0), tapMiddle(fromLeft, left))
        assertNull(CarTapProjection.outline(fromLeft, right))
        val fromRight = camera(-9f, 2.5f, 3f)
        assertEquals(GlassTarget.Window(1), tapMiddle(fromRight, right))
        assertNull(CarTapProjection.outline(fromRight, left))
    }

    @Test fun roofIsTappableFromAboveAndOutsideMisses() {
        val c = camera(7f, 4f, 6f)
        assertEquals(GlassTarget.Roof, tapMiddle(c, roof))
        assertNull(CarTapProjection.hit(c, faces, 5f, 790f))
    }

    @Test fun forwardWindowIsOnTheNoseSide() {
        // Sol yandan bakınca burun (+z) ekranda solda.
        val c = camera(10f, 2f, 0f)
        val front = CarTapProjection.project(c, floatArrayOf(0.7f, 1.3f, 0.8f))!!
        val rear = CarTapProjection.project(c, floatArrayOf(0.7f, 1.3f, -0.8f))!!
        assertEquals(true, front[0] < rear[0])
    }
}
