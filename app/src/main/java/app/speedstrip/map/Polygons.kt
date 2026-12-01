package app.speedstrip.map

/**
 * Outlines of areas (parks, water, buildings): rings of lat, lon pairs, the closing point not
 * repeated. Pure Kotlin (unit-tested).
 */
object Polygons {
    /** The ring without a repeated closing point. */
    fun open(ring: DoubleArray): DoubleArray {
        val n = ring.size
        return if (n >= 4 && ring[0] == ring[n - 2] && ring[1] == ring[n - 1]) ring.copyOf(n - 2) else ring
    }

    fun isClosed(line: DoubleArray): Boolean {
        val n = line.size
        return n >= 8 && line[0] == line[n - 2] && line[1] == line[n - 1]
    }

    /**
     * The part of the ring inside [box] (Sutherland–Hodgman, one side of the box after another), or
     * null when nothing is left. A big park or a river is cut at the tile border like the roads, so
     * no tile stores it whole and no two tiles draw it twice.
     */
    fun clip(ring: DoubleArray, box: Bbox): DoubleArray? {
        var pts = ring
        // (which coordinate, the limit, keep the side above it)
        val sides = arrayOf(
            Triple(0, box.south, true), Triple(0, box.north, false),
            Triple(1, box.west, true), Triple(1, box.east, false),
        )
        for ((axis, limit, above) in sides) {
            val n = pts.size / 2
            if (n < 3) return null
            val out = ArrayList<Double>(pts.size + 8)
            fun inside(i: Int): Boolean = if (above) pts[2 * i + axis] >= limit else pts[2 * i + axis] <= limit
            for (i in 0 until n) {
                val j = (i + 1) % n
                val a = inside(i)
                val b = inside(j)
                if (a) {
                    out += pts[2 * i]
                    out += pts[2 * i + 1]
                }
                if (a != b) {
                    val t = (limit - pts[2 * i + axis]) / (pts[2 * j + axis] - pts[2 * i + axis])
                    val lat = if (axis == 0) limit else pts[2 * i] + t * (pts[2 * j] - pts[2 * i])
                    val lon = if (axis == 1) limit else pts[2 * i + 1] + t * (pts[2 * j + 1] - pts[2 * i + 1])
                    out += lat
                    out += lon
                }
            }
            pts = out.toDoubleArray()
        }
        return if (pts.size >= 6) pts else null
    }

    /**
     * Closed rings out of the pieces of a multipolygon's outline: pieces are joined where one ends
     * in the very point another starts or ends in. A chain that never closes is dropped.
     */
    fun stitch(parts: List<DoubleArray>): List<DoubleArray> {
        val rings = ArrayList<DoubleArray>()
        val left = parts.filter { it.size >= 4 }.toMutableList()
        while (left.isNotEmpty()) {
            val chain = ArrayList<Double>()
            for (v in left.removeAt(0)) chain += v
            while (true) {
                val n = chain.size
                if (n >= 8 && chain[0] == chain[n - 2] && chain[1] == chain[n - 1]) {
                    rings += chain.subList(0, n - 2).toDoubleArray()
                    break
                }
                val lat = chain[n - 2]
                val lon = chain[n - 1]
                val next = left.indexOfFirst { p ->
                    p[0] == lat && p[1] == lon || p[p.size - 2] == lat && p[p.size - 1] == lon
                }
                if (next < 0) break
                val p = left.removeAt(next)
                if (p[0] == lat && p[1] == lon) {
                    for (i in 2 until p.size) chain += p[i]
                } else {
                    for (i in p.size / 2 - 2 downTo 0) {
                        chain += p[2 * i]
                        chain += p[2 * i + 1]
                    }
                }
            }
        }
        return rings
    }

    /** The area in square metres: positive when the ring runs counter-clockwise (east right, north up). */
    fun area(ring: DoubleArray): Double {
        val n = ring.size / 2
        if (n < 3) return 0.0
        val kx = GeoMath.metersPerDegLon(ring[0])
        val ky = GeoMath.METERS_PER_DEG_LAT
        var sum = 0.0
        for (i in 0 until n) {
            val j = (i + 1) % n
            val x0 = (ring[2 * i + 1] - ring[1]) * kx
            val y0 = (ring[2 * i] - ring[0]) * ky
            val x1 = (ring[2 * j + 1] - ring[1]) * kx
            val y1 = (ring[2 * j] - ring[0]) * ky
            sum += x0 * y1 - x1 * y0
        }
        return sum / 2.0
    }

    /** The ring running counter-clockwise ([ccw]) or clockwise. */
    fun oriented(ring: DoubleArray, ccw: Boolean): DoubleArray {
        if ((area(ring) >= 0.0) == ccw) return ring
        val n = ring.size / 2
        return DoubleArray(ring.size) { i -> ring[2 * (n - 1 - i / 2) + i % 2] }
    }
}
