package dev.fingertip.service

/** Where to draw the id label of each node on a marked screenshot. All values are screenshot pixels. */
object Marks {
    /** Dark, saturated colors: white text reads on each, and neighbors differ. */
    val colors = intArrayOf(
        0xFFD32F2F.toInt(),
        0xFF1565C0.toInt(),
        0xFF2E7D32.toInt(),
        0xFF6A1B9A.toInt(),
        0xFFE65100.toInt(),
    )

    fun color(id: Int): Int = colors[id % colors.size]

    /**
     * Returns one label rectangle for each box in [boxes], of the size in [sizes]. Each label goes
     * at a corner of its box, outside first, where it covers the least: other labels count four
     * times more than the [text] boxes. Labels stay inside the [width] x [height] canvas.
     */
    fun place(boxes: List<Bounds>, sizes: List<Pair<Int, Int>>, text: List<Bounds>, width: Int, height: Int): List<Bounds> {
        require(boxes.size == sizes.size) { "boxes and sizes differ in length" }
        val placed = ArrayList<Bounds>(boxes.size)
        for ((b, size) in boxes.zip(sizes)) {
            val (w, h) = size
            val corners = listOf(
                b.left to b.top - h,
                b.left to b.top,
                b.left to b.bottom,
                b.right - w to b.top - h,
                b.right - w to b.top,
                b.left to b.bottom - h,
            )
            val best = corners
                .map { (x, y) ->
                    val left = x.coerceIn(0, maxOf(0, width - w))
                    val top = y.coerceIn(0, maxOf(0, height - h))
                    Bounds(left, top, left + w, top + h)
                }
                .minBy { label -> 4 * placed.sumOf { overlap(label, it) } + text.sumOf { overlap(label, it) } }
            placed.add(best)
        }
        return placed
    }

    private fun overlap(a: Bounds, b: Bounds): Long =
        Bounds(maxOf(a.left, b.left), maxOf(a.top, b.top), minOf(a.right, b.right), minOf(a.bottom, b.bottom)).area
}
