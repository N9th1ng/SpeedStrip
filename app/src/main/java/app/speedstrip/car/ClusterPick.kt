package app.speedstrip.car

/** Chooses the instrument-cluster display by its name (pure Kotlin, unit-tested). */
object ClusterPick {
    private val WEAK_HINTS = listOf("cluster", "instrument", "meter", "dashboard", "仪表")

    /**
     * BYD projects onto virtual displays named like `fission_bg_XDJAScreenProjection_1`
     * (DiLink 4: `fission_bg_xdjaVirtualSurface`). Order of preference:
     * the `_1` projection surface (the one the cluster composites on most firmware), then `_0`,
     * then any other xdja/fission surface, then a name containing a cluster word.
     * Display 0 (the center screen) is never returned.
     */
    fun <T> pick(items: List<T>, id: (T) -> Int, name: (T) -> String): T? {
        val candidates = items.filter { id(it) != 0 }
        fun T.has(part: String) = name(this).contains(part, ignoreCase = true)
        val projection = candidates.filter { it.has("XDJAScreenProjection") }
        return projection.firstOrNull { name(it).endsWith("_1") }
            ?: projection.firstOrNull { name(it).endsWith("_0") }
            ?: projection.firstOrNull()
            ?: candidates.firstOrNull { it.has("xdja") || it.has("fission") }
            ?: candidates.firstOrNull { item -> WEAK_HINTS.any { item.has(it) } }
    }
}
