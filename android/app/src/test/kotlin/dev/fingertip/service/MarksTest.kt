package dev.fingertip.service

import org.junit.Assert.assertEquals
import org.junit.Test

class MarksTest {
    private val size = 20 to 10

    @Test
    fun labelGoesAboveTheBoxOutsideItsText() {
        val box = Bounds(50, 50, 150, 80)
        assertEquals(listOf(Bounds(50, 40, 70, 50)), Marks.place(listOf(box), listOf(size), listOf(box), 400, 400))
    }

    @Test
    fun labelsStayOnTheCanvasAndAvoidEachOther() {
        // At the top edge "above" clamps onto the box; two boxes with the same corner need two spots.
        val a = Bounds(0, 0, 100, 40)
        val b = Bounds(0, 0, 100, 60)
        val labels = Marks.place(listOf(a, b), listOf(size, size), emptyList(), 400, 400)
        assertEquals(Bounds(0, 0, 20, 10), labels[0])
        assertEquals(Bounds(0, 60, 20, 70), labels[1])
    }

    @Test
    fun labelAvoidsTextOfANeighbor() {
        val above = Bounds(50, 20, 150, 50)
        val box = Bounds(50, 50, 150, 80)
        // Above the box is the neighbor's text; inside the top-left corner is clear.
        assertEquals(Bounds(50, 50, 70, 60), Marks.place(listOf(box), listOf(size), listOf(above), 400, 400).single())
    }
}
