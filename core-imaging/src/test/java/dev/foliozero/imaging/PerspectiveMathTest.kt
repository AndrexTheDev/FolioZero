package dev.foliozero.imaging

import dev.foliozero.model.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerspectiveMathTest {

    @Test
    fun identityHomographyMapsPointsUnchanged() {
        val quad = listOf(Point(0, 0), Point(100, 0), Point(100, 80), Point(0, 80))
        val h = PerspectiveMath.homography(quad, quad)
        quad.forEach { assertEquals(it, h.map(it)) }
        assertEquals(Point(50, 40), h.map(Point(50, 40)))
    }

    @Test
    fun translationHomography() {
        val src = listOf(Point(0, 0), Point(10, 0), Point(10, 10), Point(0, 10))
        val dst = src.map { Point(it.x + 5, it.y + 7) }
        val h = PerspectiveMath.homography(src, dst)
        assertEquals(Point(15, 17), h.map(Point(10, 10)))
        assertEquals(Point(5, 7), h.map(Point(0, 0)))
    }

    @Test
    fun scalingHomography() {
        val src = listOf(Point(0, 0), Point(10, 0), Point(10, 10), Point(0, 10))
        val dst = listOf(Point(0, 0), Point(20, 0), Point(20, 20), Point(0, 20))
        val h = PerspectiveMath.homography(src, dst)
        assertEquals(Point(10, 14), h.map(Point(5, 7)))
    }

    @Test
    fun rectifiedSizeUsesLongerEdges() {
        val quad = listOf(Point(10, 10), Point(210, 15), Point(200, 310), Point(5, 305))
        val (w, h) = PerspectiveMath.rectifiedSize(quad)
        assertTrue(w in 195..205)
        assertTrue(h in 290..305)
    }

    @Test
    fun spreadDetectionAndCenterSearch() {
        assertTrue(PerspectiveMath.looksLikeSpread(3000, 2000))
        assertFalse(PerspectiveMath.looksLikeSpread(2000, 3000))
        // Dunkelste Spalte exakt in der Mitte (255 überall, 0 bei 1500)
        val center = PerspectiveMath.findSpreadCenter(3000) { x -> if (x == 1500) 0 else 255 }
        assertEquals(1500, center)
        val left = PerspectiveMath.cropForSpread(3000, 2000, center, PerspectiveMath.SpreadPart.LEFT)
        assertEquals(1500, left.right)
        val right = PerspectiveMath.cropForSpread(3000, 2000, center, PerspectiveMath.SpreadPart.RIGHT)
        assertEquals(1500, right.left)
        assertEquals(3000, right.right)
    }

    @Test
    fun degenerateQuadRejected() {
        var threw = false
        try {
            PerspectiveMath.homography(
                listOf(Point(0, 0), Point(10, 0), Point(20, 0), Point(30, 0)),
                listOf(Point(0, 0), Point(10, 0), Point(10, 10), Point(0, 10)),
            )
        } catch (expected: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }
}
