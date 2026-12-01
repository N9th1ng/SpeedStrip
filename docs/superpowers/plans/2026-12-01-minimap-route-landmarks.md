# Mini-map 0.8 (route to the maneuver, street name, landmarks, view, area download) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The cluster mini-map highlights the road up to Yandex Navigator's next maneuver, names the current street, draws water/parks/buildings/yards/one-way arrows, gets view options, and can download an area in advance.

**Architecture:** Road tiles become layered (`ROADS`, `YARDS`, `LAND`, `BUILDINGS`), each with its own Overpass query and cache file. Roads are kept as whole polylines with names, so a graph (`RoadNet`) can be built over the loaded tiles; `RoadMatcher` snaps the car to it and `RoutePreview` walks it by the Navigator hint. Lines stay vector per frame in the one existing View; fills are baked into a bitmap off the main thread; tilt is a projective matrix inside that same View.

**Tech Stack:** Kotlin, Android SDK only (no new dependencies), JUnit 4, `org.json` (test dependency already present).

**Spec:** `docs/superpowers/specs/2026-12-01-minimap-route-landmarks-design.md`

## Global Constraints

- Package `app.speedstrip.map` (and `navi` for the arrow side); everything that can be is pure Kotlin with unit tests in `app/src/test/java/app/speedstrip/…`.
- Build and test: `. D:\Android\env.ps1; cmd /c ".\gradlew.bat testDebugUnitTest assembleDebug --console=plain -q"` from `D:\BYD`.
- No phone or emulator: nothing in the plan depends on one.
- `MapEngine.ready()` (tyre hiding depends on it) counts only the `ROADS` layer.
- With tilt 0 and the fade shape the frame is drawn exactly as in 0.7.1 (one View, one `saveLayer`).
- Requests go one at a time, at least 1 s apart (2 s for the area download); server rest/backoff as now.
- BYDMate is PolyForm Noncommercial: facts only, no code.
- User-visible text is Russian; code comments English, as in the rest of the code.
- Defaults: land on, buildings off, yards off, one-way arrows on, route on, street name on, tilt 0, shape fade, north-up off, auto-zoom on, thickness 100 %, route colour #C95CFF.
- One commit per task on `feature/minimap-route`; version 0.8 (versionCode 9) in the last task.

## Review Focus

1. A way that leaves a tile and comes back, or runs along the border: pieces must still join the neighbour tile's pieces at identical points (Task 1 test `piecesMeetAcrossTheBorder`).
2. Two parallel carriageways / a slip road next to the main road: the match must not flip between them, and must lose `confident` rather than guess (Task 3 tests).
3. A Navigator hint whose street is not in OSM, or a fork with near-equal branches: the line stops at the fork, no marker (Task 4 tests `namedStreetNotFound…`, `stopsAtADoubtfulFork`).
4. Overpass answers cut short or with a multipolygon whose rings do not close: rejected or the ring dropped, never a crash or a half-filled tile in the cache (Task 5 tests).
5. Old v1 cache files and a cache directory over the limit: read as "no tile", deleted at prune, the newest downloads survive (Task 1 test `oldFilesAreNotTiles`, Task 7 test for pruning order).

## File Structure

| File (under `app/src/main/java/app/speedstrip/`) | Responsibility |
|---|---|
| `map/RoadTile.kt` (rewrite) | `Layer`, `TileData`, `RoadWay`, `RoadTile` (polylines + names, derived draw segments and chevrons), `ShapeTile` (rings per kind + lines), `TileCodec` v2 |
| `map/Overpass.kt` (rewrite) | per-layer `query`/`parse` |
| `map/Polygons.kt` (new, pure) | ring clipping to a box, stitching multipolygon parts, orientation |
| `map/RoadNet.kt` (new, pure) | graph + grid index over loaded road tiles |
| `map/RoadMatcher.kt` (new, pure) | snapping the car to a road |
| `map/StreetNames.kt` (new, pure) | name comparison; `NaviDistance` (distance text → metres) lives here too |
| `map/RoutePreview.kt` (new, pure) | walk to the maneuver, anchor, outcome |
| `navi/ArrowSide.kt` (new, pure) | left/right from the arrow's pixel mask |
| `map/MapGeometry.kt` | `RoadSelect` additions (`Scene`), `MapLook`, `Tilt` (projected corners), float segment clipping |
| `map/LandBaker.kt` (new, Android) | fills → bitmap |
| `map/MiniMapView.kt`, `map/MapWindow.kt` | drawing of the new layers, look options |
| `map/RoadCache.kt`, `map/RoadFetcher.kt`, `map/MapEngine.kt` | layered cache, needs queue, area job, matcher/route wiring, status |
| `Prefs.kt`, `LiveState.kt`, `MainActivity.kt`, `res/layout/activity_main.xml`, `SimulationReceiver.kt`, `OverlayService.kt` | settings, status, simulation, pref reactions |

---

### Task 1: Layered tiles, roads with names (data v2)

**Files:** rewrite `map/RoadTile.kt`, `map/Overpass.kt`; modify `map/RoadCache.kt`, `map/RoadFetcher.kt`, `map/MapEngine.kt`, `map/MapGeometry.kt` (only what no longer compiles); tests `map/RoadTileCodecTest.kt`, `map/OverpassTest.kt`, `map/MapGeometryTest.kt`, `map/LiveRenderCheck.kt`.

**Produces:**
```kotlin
enum class Layer(val id: Int, val ext: String) { ROADS(0, "r2"), YARDS(1, "y2"), LAND(2, "l2"), BUILDINGS(3, "b2") }
sealed interface TileData { val tile: Tile; val fetchedAtMs: Long; val layer: Layer }
class RoadWay(val id: Long, val cls: Int, val flags: Int, val name: Int, val ref: Int, val pts: IntArray) // pts: lat,lon in 1e-7°, ≥2 points; name/ref index into RoadTile.names or -1
//   flags: RoadWay.ONEWAY = 1 (only along the point order; a `oneway=-1` way is stored reversed), ROUNDABOUT = 2 (implies ONEWAY), LINK = 4
class RoadTile(override val tile: Tile, override val fetchedAtMs: Long, val names: Array<String>, val ways: Array<RoadWay>) : TileData {
    val classes: Array<IntArray>   // lazy: draw segments per class, as in v1 (MINOR, MIDDLE, MAJOR)
    val chevrons: IntArray         // lazy: segments (2 per arrow, 7 m arms) every 90 m, first at 45 m, along ONEWAY non-ROUNDABOUT ways of class MINOR and MIDDLE
    val segments: Int
    fun nameOf(w: RoadWay): String? // name, else ref, else null
}
class ShapeTile(override val tile: Tile, override val fetchedAtMs: Long, override val layer: Layer, val rings: Array<Array<IntArray>>, val lines: IntArray) : TileData
//   LAND: rings[ShapeTile.GREEN = 0], rings[ShapeTile.WATER = 1], lines = river/canal/stream segments; BUILDINGS: rings[0]; YARDS: rings empty, lines = segments
object TileCodec { fun encode(t: TileData): ByteArray; fun decode(bytes: ByteArray): TileData? } // magic "SSRT", body length, VERSION = 2, layer id
object Overpass { fun query(layer: Layer, box: Bbox): String; fun parse(layer: Layer, json: String, tile: Tile, nowMs: Long): Result } // Result.Ok(val data: TileData) | Rejected(why)
class RoadCache { fun inMemory(layer: Layer, tile: Tile): TileData?; fun roads(tile: Tile): RoadTile?; fun load(layer, tile): TileData?; fun onDisk(layer, tile): Boolean; fun put(t: TileData, keepInMemory: Boolean = true); … }
```

Decisions:
- `ROADS` query: `[out:json][timeout:25];way[highway~"^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street)(_link)?$"](S,W,N,E);out count;convert w ::id=id(),::geom=geom(),h=t["highway"],n=t["name"],o=t["oneway"],j=t["junction"],r=t["ref"];out geom;`. Reply elements: one `{"type":"count","tags":{"ways":"N"}}`, then `{"type":"w","id":…,"geometry":{"type":"LineString","coordinates":[[lon,lat],…]},"tags":{"h":…,"n":…,"o":"yes"|"no"|"-1"|"","j":"roundabout"|"","r":…}}` (absent tags come as `""`). Number of `w` elements must equal the count, else `Rejected("ответ неполный …")`; no count → `Rejected("ответ оборван …")`; unknown `h` → way skipped; non-LineString geometry → way skipped.
- Road points are not thinned. A way is cut at the tile box into pieces (consecutive clipped segments that share a point stay one piece); each piece is its own `RoadWay` with the same `id`.
- Cache files `roads/13/<x>_<y>.<ext>`; `*.bin` (v1) are deleted in `prune`; `MAX_IN_MEMORY = 48` entries over all layers; `MAX_DISK_BYTES = 500 MB`; `diskUse()` counts `.r2` files as tiles.
- `RoadFetcher.want(needs: List<Need>)` with `data class Need(val layer: Layer, val tile: Tile)`; in this task the engine asks only for `ROADS`.

- [ ] Tests first: codec round trip for a `RoadTile` (names, flags, two ways) and a `ShapeTile`; damaged/v1 bytes → null (`oldFilesAreNotTiles`); Overpass `ROADS`: query text, parse of a reply in the format above (class from `h`, `oneway=-1` reversed, roundabout flag, name/ref indices, empty name → -1), cut at the border into pieces, `piecesMeetAcrossTheBorder` (the same way parsed for two neighbouring tiles ends/starts at the identical integer point), rejections (remark, count mismatch, not JSON, no count); `chevrons` on a 200 m one-way (2 arrows = 4 segments) and none on a two-way.
- [ ] Implement; keep `RoadSelect.near` working on `RoadTile.classes`; `LiveRenderCheck` uses the new API and prints sizes.
- [ ] Run the build command: all tests pass, APK builds.
- [ ] Commit `Мини-карта: данные v2 — дороги с названиями, слои участка`.

### Task 2: Road graph

**Files:** create `map/RoadNet.kt`, test `map/RoadNetTest.kt`.

**Produces:**
```kotlin
class RoadNet(val tiles: List<RoadTile>) {
    val size: Int                                  // segments
    // A half-edge h = 2 * segment + dir (0 = along the way's point order, 1 = against). Against is not allowed on ONEWAY ways.
    fun allowed(h: Int): Boolean
    fun way(h: Int): RoadWay; fun tileOf(h: Int): RoadTile; fun name(h: Int): String?
    fun fromLat(h: Int): Int; fun fromLon(h: Int): Int; fun toLat(h: Int): Int; fun toLon(h: Int): Int   // 1e-7°
    fun lengthM(h: Int): Float; fun bearing(h: Int): Float     // 0 = north, clockwise, 0..360
    fun out(h: Int): IntArray                      // allowed half-edges leaving h's end node, without h's own reverse
    fun near(lat: Double, lon: Double, radiusM: Float): IntArray // segments (not half-edges) whose distance to the point is within radius
    companion object { fun turn(fromBearing: Float, toBearing: Float): Float } // -180..180, positive = to the right
}
```
Nodes are exact integer points (`lat.toLong() shl 32 or (lon.toLong() and 0xffffffffL)`); grid cells of about 100 m.

- [ ] Tests: a T-junction of three ways (out-edges, one-way respected, no own reverse), two tiles joined at a border point, `near` finds a segment 20 m away and not one 200 m away, `turn(350, 10) == 20`, `turn(10, 350) == -20`.
- [ ] Implement, run tests, commit `Мини-карта: граф дорог`.

### Task 3: Snapping to the road and the street name

**Files:** create `map/RoadMatcher.kt`; modify `map/MapEngine.kt`, `map/MapGeometry.kt`, `map/MiniMapView.kt`, `map/MapWindow.kt`, `Prefs.kt`, `OverlayService.kt`; tests `map/RoadMatcherTest.kt`.

**Produces:**
```kotlin
data class RoadMatch(val half: Int, val alongM: Float, val lat: Double, val lon: Double, val confident: Boolean, val name: String?, val wayId: Long)
class RoadMatcher { fun update(net: RoadNet, fix: MapFix, inReverse: Boolean): RoadMatch?; fun reset() }
class Scene(val anchorLat: Double, val anchorLon: Double, val classes: Array<FloatArray>, val yards: FloatArray, val chevrons: FloatArray,
            val route: FloatArray, val onto: FloatArray, val marker: FloatArray?, val street: String?) // metres east/north of the anchor; replaces RoadSelect.Roads
```
Rules (thresholds are starting values): candidates within 35 m; cost = distance + 0.35 × course difference in degrees (direction allowed by one-way, the better of the two on a two-way) − 12 when it is the previous way id, − 6 when it touches the previous segment; rejected above 70° while faster than 3 m/s; below 1.5 m/s or in reverse the previous match is returned unchanged; `confident` = cost ≤ 30 and the best candidate with another name is at least 8 worse. The name shown changes after two consecutive matches with the new name; no match → no name.

- [ ] Tests: on a straight street; two parallel carriageways (one-way each): picks the one along the course and keeps it when GPS drifts 6 m towards the other; side street crossing at 90° is not taken while driving straight; slip road branching at 15° → not confident near the split; standing still keeps the match; no roads within 35 m → null.
- [ ] Engine: `RoadNet` rebuilt only when the set of loaded road tiles changes; matcher runs on the selector thread per fix; `Scene.street` filled when `prefs.mapStreetName`; the view draws it at the bottom (white, dark shadow, ellipsis, text size ≈ 5.5 % of the side). `Prefs.mapStreetName` (default true), `Prefs.mapOneWay` (default true) with keys `KEY_MAP_STREET_NAME`, `KEY_MAP_ONEWAY`; chevrons drawn (colour 0xFF3D4A66, thin) while the range is ≤ 450 m.
- [ ] Build, commit `Мини-карта: привязка к дороге, название улицы, стрелки односторонних`.

### Task 4: Highlight up to the maneuver

**Files:** create `map/StreetNames.kt`, `map/RoutePreview.kt`, `navi/ArrowSide.kt`; modify `navi/NaviHint.kt`, `map/MapEngine.kt`, `map/MiniMapView.kt`, `Prefs.kt`; tests `map/StreetNamesTest.kt`, `map/RoutePreviewTest.kt`, `navi/ArrowSideTest.kt`.

**Produces:**
```kotlin
object StreetNames { fun key(text: String): Set<String>; fun matches(osmName: String, hint: String): Boolean }
object NaviDistance { fun metres(text: String?): Float? }            // "350 м" → 350, "1,2 км" → 1200, "1.2 km" → 1200, else null
enum class Side { LEFT, RIGHT, UNKNOWN }
object ArrowSide { fun of(opaque: BooleanArray, width: Int, height: Int): Side }
// NaviHint gets `val side: Side = Side.UNKNOWN`, set in NaviHints.onPosted from the arrow bitmap (alpha > 127), UNKNOWN for alerts.
data class RouteHint(val distanceM: Float?, val street: String?, val alert: Boolean, val side: Side) // distanceM = what is left now (text minus driven since it arrived)
class RouteShape(val line: IntArray, val onto: List<IntArray>, val marker: IntArray?, val outcome: Outcome) // polylines lat,lon 1e-7°, line starts at the car
enum class Outcome { ANCHOR, AHEAD_MARK, AHEAD_ONLY, FORK }
class RoutePreview { fun update(net: RoadNet, match: RoadMatch?, hint: RouteHint?, maxM: Float): RouteShape?; val note: String }
```
Rules, from the spec §4 (thresholds are starting values): tolerance = max(40 m, 25 % of D). At a node: same name/ref continuation if exactly one; with two or more of them, or none, take the straightest only when within 45° and at least 25° straighter than the next one; nothing within 45° and no same-name continuation → the road ends (unambiguous end); otherwise a doubtful fork → stop. Anchor = walked node nearest to D within the tolerance with an out-edge whose name matches the hint street and differs from the name of the road walked in on; onto = 150 m along it (80 m each when the side is unknown and it leaves both ways; `Side` picks by the sign of `RoadNet.turn`). A kept anchor survives while the hint names the same street (or shows an alert) and the walk still passes it. Outcomes exactly as the table in the spec. `ArrowSide`: bounding box of the opaque pixels; x-centroid of its top 35 % of rows minus x-centroid of its bottom 25 %; beyond ±15 % of the box width → RIGHT/LEFT.
`StreetNames.key`: lower case, ё→е, punctuation to spaces, drop status words and abbreviations (улица ул проспект пр-т просп пр-кт переулок пер проезд пр-д шоссе ш бульвар б-р бул набережная наб площадь пл тупик туп аллея ал линия тракт дорога) and hint words (на в к по съезд поворот), ordinals `1-й/1-я/1-ая/1-ый/1-го` → `1`; `matches` = OSM key not empty and a subset of the hint key.

- [ ] Tests: names («ул. Покровка» ~ «улица Покровка», «на Б. Спасоглинищевский пер.» vs «Большой Спасоглинищевский переулок» → document the result and add «б»→«большой», «м»→«малый» expansions so it matches; «1-й Тверской-Ямской пер.» ~ «1-й Тверской-Ямской переулок»; «Покровка» does not match «улица Маросейка»); distances; arrow masks drawn in the test (right turn, its mirror, straight); route: anchor found on a grid of named streets with the marker at the junction and onto on the hinted side; `namedStreetNotFoundDrawsAheadWithoutMarker`; no street in the hint → marker at D; `stopsAtADoubtfulFork`; D beyond `maxM` → no marker; alert keeps the anchor and finds no new one; not confident → null; anchor dropped after the car passed it.
- [ ] Engine: driven metres since the hint's (distance, street, alert) changed are integrated from the car speed; hint source `LiveState.naviPreview ?: LiveState.naviHint` only when `prefs.naviHints && prefs.mapRoute`; `Prefs.mapRoute` (default true, `KEY_MAP_ROUTE`). View: route and onto drawn over the roads (width = major road width × 1.15), marker = filled circle with a white edge.
- [ ] Build, commit `Мини-карта: подсветка до манёвра Навигатора`.

### Task 5: Landmark layers

**Files:** create `map/Polygons.kt`, `map/LandBaker.kt`; modify `map/Overpass.kt`, `map/RoadFetcher.kt`, `map/MapEngine.kt`, `map/MiniMapView.kt`, `Prefs.kt`, `OverlayService.kt`; tests `map/PolygonsTest.kt`, `map/OverpassTest.kt`.

**Produces:**
```kotlin
object Polygons {
    fun clip(ring: DoubleArray, box: Bbox): DoubleArray?        // lat,lon pairs, closed implicitly; null when nothing is left
    fun stitch(parts: List<DoubleArray>): List<DoubleArray>     // closed rings out of way pieces joined at equal end points; unclosed chains dropped
    fun area(ring: DoubleArray): Double                         // signed, m²; positive = counter-clockwise
    fun oriented(ring: DoubleArray, ccw: Boolean): DoubleArray
}
class LandPicture(val bitmap: Bitmap, val anchorLat: Double, val anchorLon: Double, val metresPerPx: Float) // north up, the anchor in the middle
```
Queries (each section followed by `out count;`): `YARDS`: `way[highway=service][service!~"^(parking_aisle|driveway)$"](b);out ids geom;`. `BUILDINGS`: `way[building](b);out ids geom;`. `LAND`, five sections in this order: green ways (`leisure~"^(park|garden|nature_reserve)$"`, `landuse~"^(forest|cemetery|grass|meadow)$"`, `natural~"^(wood|scrub)$"`), green relations (same tags), water ways (`natural=water`, `waterway=riverbank`), water relations, water lines (`way[waterway~"^(river|canal|stream)$"]`). Outer rings stored counter-clockwise, inner clockwise (drawn with the non-zero rule, so overlaps do not punch holes); land rings clipped to the tile; a building belongs to the tile holding its first point, is dropped under 30 m², points thinned at 1.5 m.
`Prefs.mapLand` (true), `mapBuildings` (false), `mapYards` (false) with keys; the fetcher's needs: `ROADS` of every wanted tile first, then the enabled layers. The picture is rebaked on the selector thread when the car is more than 100 m from its anchor, data arrived or a switch/colour changed; colours: green 0x6B2F8F5B, water 0x993A86D6, buildings 0x339FB0CC, water lines 5 px wide, yards 0xFF7D8AA5 thin lines (vector, in the Scene).

- [ ] Tests: clip of a square crossing a tile corner; ring wholly inside/outside; stitch of three parts given in mixed directions; unclosed chain dropped; orientation; `LAND` reply with a way, a relation with outer+inner members and a river line → the expected rings and lines; `BUILDINGS` ownership by first point; rejections as for roads.
- [ ] Implement, build, extend `LiveRenderCheck` to draw the fills, commit `Мини-карта: вода, парки, здания, дворовые проезды`.

### Task 6: View options

**Files:** modify `map/MapGeometry.kt`, `map/MiniMapView.kt`, `map/MapWindow.kt`, `Prefs.kt`, `OverlayService.kt`; test `map/MapGeometryTest.kt`.

**Produces:**
```kotlin
data class MapLook(val brightness: Float, val rangeM: Int, val autoZoom: Boolean, val northUp: Boolean, val circle: Boolean,
                   val roadColor: Int, val routeColor: Int, val thickness: Float, val tiltDeg: Int, val showName: Boolean)
object MapPalette { val ROADS: IntArray; val ROUTE: IntArray; val NAMES: Array<String> } // 6 colours each; index 0 = today's white / #C95CFF
object Tilt {
    /** Window-pixel corners (x,y × 4: far-left, far-right, near-right, near-left) of the ground rectangle seen at [tiltDeg]; the car sits at 70 % of the window height. */
    fun corners(side: Float, groundW: Float, groundAhead: Float, groundBehind: Float, tiltDeg: Int): FloatArray
}
object SegClip { fun into(src: FloatArray, count: Int, left: Float, top: Float, right: Float, bottom: Float, out: FloatArray): Int } // Liang–Barsky on x0,y0,x1,y1 quadruples; returns floats written
```
With `tiltDeg > 0` (and not north-up): roads are mapped into flat ground space, cut to the ground rectangle with `SegClip`, and drawn under `canvas.concat(Matrix.setPolyToPoly(ground corners → Tilt.corners))`; the fills go through a `BitmapShader` on that rectangle. Mask, ring, car arrow and street name are drawn after it, untilted. Minor/middle classes are the road colour at 68 % / 86 % brightness of the major one. `Prefs`: `mapTilt` (0–60, default 0), `mapCircle`, `mapNorthUp`, `mapRoadColor`, `mapRouteColor` (indices), `mapThickness` (60–200, default 100), `mapAutoZoom` (default true).

- [ ] Tests: `Tilt.corners` at 0° is the plain rectangle around the car point, at 50° the far edge is narrower than the near one and above it, all four inside sane bounds; `SegClip` keeps an inner segment, cuts a crossing one, drops an outer one; `MapGeometry.rangeM` with auto-zoom off stays at the base.
- [ ] Implement, build, commit `Мини-карта: наклон, круг, север вверху, цвета, толщина`.

### Task 7: Area download

**Files:** modify `map/GeoMath.kt`, `map/RoadFetcher.kt`, `map/RoadCache.kt`, `map/MapEngine.kt`, `Prefs.kt`; tests `map/GeoMathTest.kt`, `map/RoadCacheTest.kt` (new, uses a temp dir).

**Produces:**
```kotlin
fun GeoMath.tilesWithin(lat: Double, lon: Double, radiusM: Double): List<Tile> // tiles whose box reaches into the circle, nearest first
class RoadFetcher { fun setArea(tiles: List<Tile>, layers: List<Layer>); val areaTotal: Int; val areaDone: Int; val areaEtaS: Int? }
// Prefs.mapArea: String ("lat,lon,radiusKm" or ""), Prefs.mapAreaRadiusKm: Int (5, 10, 20; default 10)
// MapEngine.companion: startArea(context), stopArea(context), areaStatus(): String?
```
The area job runs after the tiles the map needs now; `ROADS` over the whole area first, then the other enabled layers; a need already on disk is skipped without loading it into memory; downloads are stored on disk only; 2 s gap; finished job clears `Prefs.mapArea`. Pruning deletes least recently used first, so a fresh download outlives old tiles.

- [ ] Tests: `tilesWithin` at 20 km around Moscow returns 170–230 tiles, nearest first, the centre tile first; pruning keeps the newest files; `onDisk` true after `put(keepInMemory = false)` while `inMemory` stays null.
- [ ] Implement, build, commit `Мини-карта: загрузка области заранее`.

### Task 8: Settings, simulation, docs, version

**Files:** `MainActivity.kt`, `res/layout/activity_main.xml`, `SimulationReceiver.kt`, `map/MapEngine.kt` (status), `README.md`, `tools/phone-test.ps1`, `app/build.gradle.kts`, the spec (tilt wording).

- [ ] Settings groups in the «Мини-карта» block as in the spec §7; the area row shows the estimate in a confirmation dialog before starting; status line adds: matched street, hardware acceleration yes/no, what was read from the hint (metres, street, side) and `RoutePreview.note`.
- [ ] `SimulationReceiver`: `navi_distance`, `navi_street`, `navi_side` build a `LiveState.naviPreview`; `map_tilt`, `map_circle`, `map_north`, `map_land`, `map_buildings`, `map_yards`.
- [ ] `LiveRenderCheck` with route and fills → PNG looked at by a person; README section and car checklist; versionCode 9, versionName "0.8".
- [ ] Full build; copy the APK to `D:\BYD\speedstrip-0.8.apk`; commit `Мини-карта 0.8: настройки, симуляция, описание`.
