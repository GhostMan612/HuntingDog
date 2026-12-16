// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CyberdeckShapesTest {

    @Test fun outlineHasEightPointsTwoPerCorner() {
        val points = CyberdeckShapes.chamferedOutlinePoints(100f, 50f, 10f)
        assertEquals(8, points.size)
    }

    @Test fun topEdgePointsAreChamfered() {
        val points = CyberdeckShapes.chamferedOutlinePoints(100f, 50f, 10f)
        assertEquals(Offset(10f, 0f), points[0])
        assertEquals(Offset(90f, 0f), points[1])
        assertEquals(Offset(100f, 10f), points[2])
        assertEquals(Offset(100f, 40f), points[3])
        assertEquals(Offset(90f, 50f), points[4])
        assertEquals(Offset(10f, 50f), points[5])
        assertEquals(Offset(0f, 40f), points[6])
        assertEquals(Offset(0f, 10f), points[7])
    }

    @Test fun outlineIsSymmetricUnderHalfTurn() {
        val points = CyberdeckShapes.chamferedOutlinePoints(100f, 100f, 10f)
        for (i in 0 until 4) {
            val a = points[i]
            val b = points[i + 4]
            assertEquals(100f, a.x + b.x, 0.001f)
            assertEquals(100f, a.y + b.y, 0.001f)
        }
    }

    @Test fun chamferClampsToHalfTheShortSide() {
        val points = CyberdeckShapes.chamferedOutlinePoints(40f, 100f, 30f)
        // Half the short side (40 / 2 = 20) is the largest valid chamfer.
        assertEquals(Offset(20f, 0f), points[0])
        assertEquals(Offset(20f, 100f), points[5])
    }

    @Test fun zeroChamferIsTheBareRectangle() {
        val points = CyberdeckShapes.chamferedOutlinePoints(100f, 50f, 0f)
        assertEquals(Offset(0f, 0f), points[0])
        assertEquals(Offset(100f, 0f), points[1])
        assertEquals(Offset(100f, 50f), points[3])
        assertEquals(Offset(0f, 50f), points[5])
        // Every point lies on the rectangle boundary.
        assertTrue(points.all { it.x in 0f..100f && it.y in 0f..50f })
    }

    @Test fun houseChamfersArePositiveAndOrdered() {
        assertTrue(CyberdeckShapes.COMPACT_CHAMFER.value < CyberdeckShapes.CHAMFER.value)
        assertTrue(CyberdeckShapes.CHAMFER.value < CyberdeckShapes.DIAL_CHAMFER.value)
    }
    // HD-35 device pass: a control narrower than the chrome inset used to
    // throw from coerceIn with an empty range; NaN must not leak into points.
    @Test fun tinyNegativeAndNonFiniteSizesYieldFiniteGeometry() {
        for ((w, h) in listOf(0f to 0f, 10f to 4f, -5f to 50f, Float.NaN to 50f)) {
            val points = CyberdeckShapes.chamferedOutlinePoints(w, h, 10f)
            assertEquals(8, points.size)
            assertTrue("size $w x $h produced non-finite points", points.all { it.x.isFinite() && it.y.isFinite() })
        }
    }}
