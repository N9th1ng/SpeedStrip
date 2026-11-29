# Blind-Spot Edges Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Light the left/right edge of the instrument cluster when the car reports a vehicle in that blind spot: quiet amber line for LCA level 1, wide red blinking band for level 2.

**Architecture:** The shell helper already reads `LCA_L`/`LCA_R` (ADAS 1038, getInt) in `SignalPoller`; a new `--bsd` mode reads only those two. `CarSpeedSource` feeds the values into a pure `BlindSpotTracker` (levels + staleness) held by `LiveState`. `OverlayService` keeps two extra overlay windows (`EdgeWindows`) on the strip's display and pushes levels into two `BlindSpotEdgeView`s, re-checking every 500 ms so a silent helper or an expired preview turns them off.

**Tech Stack:** Kotlin, Android Views/WindowManager overlays, JUnit 4 (pure-Kotlin unit tests), Gradle (`.\gradlew.bat testDebugUnitTest assembleDebug`).

**Spec:** `docs/superpowers/specs/2026-11-29-blind-spot-edges-design.md`

## Global Constraints

- Levels: raw `1` = quiet, raw `2` = alarm, anything else (0, `?…`, 65535, other numbers) = nothing.
- Quiet: amber `#FFB020` ~55 % alpha, band ~1.2 % of display width solid (plus soft fade), not blinking.
- Alarm: red `#FF1744` ~90 % alpha, band width = "Ширина тревоги" (default 6 % of display width), blinks 2 Hz.
- Edge slant: horizontal shift at the bottom = "Наклон края" % of display width (default 7 %).
- Fade in/out ~150 ms.
- Stale data (no helper line for > 1.5 s, source stopped) ⇒ both edges off.
- Overlay output mode only; edge windows are touchable on non-default displays (same rule as `OverlayWindow`: avoids Android 12's 80 % opacity cap).
- A blind-spot read failure must never stop the speed or the strip.
- Preview buttons «Тихо слева» / «Тревога справа» show for 3 s.
- Settings: «Показывать слепые зоны на приборке» (default on), «Наклон края» (0–15 %, default 7), «Ширина тревоги» (3–12 %, default 6). Diagnostic switch stays separate.

## Review Focus

1. Helper goes silent / ADB drops while an alarm is lit → edges must go dark within ~1.5 s (tracker staleness test; service 500 ms re-check).
2. Failed or odd raw values (`?status=-1`, `65535`, `3`) → no edge at all (`BsdLevel.fromRaw` test).
3. Diagnostic switched off but edges on → helper still reads LCA (`--bsd` mode tests in HelperArgs and SignalPoller).
4. Output leaves overlay mode (ADB window, no display, strip disabled) → edge windows removed (manual check in `updateOutput`).
5. Preview pressed while no helper runs → preview still ends after 3 s (service re-check uses the preview deadline, not helper data).

---

### Task 1: Levels and staleness (pure)

**Files:**
- Create: `app/src/main/java/app/speedstrip/car/BlindSpotTracker.kt`
- Test: `app/src/test/java/app/speedstrip/car/BlindSpotTrackerTest.kt`

**Interfaces:**
- Produces: `enum class BsdLevel { NONE, QUIET, ALARM }` with `companion fun fromRaw(value: String?): BsdLevel`; `data class BsdSides(val left: BsdLevel, val right: BsdLevel)` with `companion val OFF`; `class BlindSpotTracker(staleAfterMs: Long = STALE_MS)` with `fun onLine(nowMs: Long)`, `fun onSignal(key: String, value: String): Boolean` (true when a side changed; keys `"LCA_L"`, `"LCA_R"`, others ignored), `fun current(nowMs: Long): BsdSides`, `fun reset()`, `companion const val STALE_MS = 1_500L`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun rawValuesMapToLevels() {
    assertEquals(BsdLevel.NONE, BsdLevel.fromRaw("0"))
    assertEquals(BsdLevel.QUIET, BsdLevel.fromRaw("1"))
    assertEquals(BsdLevel.ALARM, BsdLevel.fromRaw("2"))
    for (odd in listOf("3", "65535", "?status=-1", "", null)) assertEquals(BsdLevel.NONE, BsdLevel.fromRaw(odd))
}
@Test fun signalsSetTheirSideAndReportChanges() // onSignal("LCA_R","1") -> true; again -> false; current(now) == BsdSides(NONE, QUIET); onSignal("BSD","2") -> false
@Test fun silenceTurnsEverythingOff() // onLine(1000); onSignal("LCA_L","2"); current(2400) left ALARM; current(2501) == BsdSides.OFF
@Test fun resetClears() // after reset(), current(now) == OFF even right after onLine
```

- [ ] **Step 2: Run** `.\gradlew.bat testDebugUnitTest --tests app.speedstrip.car.BlindSpotTrackerTest` — expected: compilation FAIL (types missing).
- [ ] **Step 3: Implement** in `BlindSpotTracker.kt` (volatile fields; written by the speed reader thread, read on the main thread).
- [ ] **Step 4: Run** the same command — expected: PASS.

### Task 2: Edge geometry (pure)

**Files:**
- Create: `app/src/main/java/app/speedstrip/EdgeGeometry.kt`
- Test: `app/src/test/java/app/speedstrip/EdgeGeometryTest.kt`

**Interfaces:**
- Produces: `enum class EdgeSide { LEFT, RIGHT }`; `data class EdgeRect(val left: Int, val top: Int, val width: Int, val height: Int)`; `object EdgeGeometry` with `const val DEFAULT_SLANT = 7`, `MIN_SLANT = 0`, `MAX_SLANT = 15`, `DEFAULT_ALARM_WIDTH = 6`, `MIN_ALARM_WIDTH = 3`, `MAX_ALARM_WIDTH = 12`, `const val QUIET_WIDTH_PERCENT = 2.4f`, `fun windowRect(side: EdgeSide, displayW: Int, displayH: Int, slantPercent: Int, alarmWidthPercent: Int): EdgeRect`, `fun skew(displayW: Int, displayH: Int, slantPercent: Int): Float`, `fun bandWidthPx(level: BsdLevel, displayW: Int, alarmWidthPercent: Int): Float`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun windowCoversSlantPlusWidestBand() {
    // 1920 x 720, slant 7 %, alarm 6 %: 134.4 + 115.2 = 249.6 -> 250 px wide, full height
    assertEquals(EdgeRect(0, 0, 250, 720), EdgeGeometry.windowRect(EdgeSide.LEFT, 1920, 720, 7, 6))
    assertEquals(EdgeRect(1670, 0, 250, 720), EdgeGeometry.windowRect(EdgeSide.RIGHT, 1920, 720, 7, 6))
}
@Test fun skewShiftsTheBottomBySlant() = assertEquals(0.18667f, EdgeGeometry.skew(1920, 720, 7), 1e-4f)
@Test fun bandWidthDependsOnLevel() // NONE 0f; QUIET 46.08f (2.4 % of 1920); ALARM 115.2f
@Test fun zeroSlantStillLeavesRoomForTheBand() // windowRect(LEFT,1920,720,0,6).width == 116 (ceil of 115.2)
```

- [ ] **Step 2: Run** `.\gradlew.bat testDebugUnitTest --tests app.speedstrip.EdgeGeometryTest` — expected FAIL.
- [ ] **Step 3: Implement** `EdgeGeometry.kt` (width = ceil(slant px + alarm px), right rect starts at `displayW - width`).
- [ ] **Step 4: Run** — expected PASS.

### Task 3: Helper `--bsd` mode

**Files:**
- Modify: `app/src/main/java/app/speedstrip/helper/HelperArgs.kt`, `helper/SignalPoller.kt`, `helper/SpeedHelper.kt` (`startSignals`)
- Test: `app/src/test/java/app/speedstrip/helper/HelperArgsTest.kt`, `helper/SignalPollerTest.kt`

**Interfaces:**
- Produces: `enum class HelperSignals { NONE, BSD, ALL }`; `HelperArgs(periodMs: Long, forcedFid: Int?, signals: HelperSignals)`; `const val BSD_FLAG = "--bsd"` next to `SIGNALS_FLAG` (`--signals` wins when both are given); `SignalPoller(emit: (String) -> Unit, only: Set<String>? = null)` — with `only` it defines/reads just those core keys and skips extras and the extras SIGINFO; `const val` set `SignalPoller.BSD_KEYS = setOf("LCA_L", "LCA_R")`.

- [ ] **Step 1: Update/extend tests**

```kotlin
// HelperArgsTest
assertEquals(HelperArgs(200, null, HelperSignals.BSD), HelperArgs.parse(arrayOf("200", "--bsd")))
assertEquals(HelperArgs(200, 5, HelperSignals.ALL), HelperArgs.parse(arrayOf("200", "5", "--bsd", "--signals")))
assertEquals(HelperArgs(200, null, HelperSignals.NONE), HelperArgs.parse(arrayOf("200")))
// SignalPollerTest
@Test fun bsdModeReadsOnlyTheTwoLcaSignals() // SignalPoller(emit, SignalPoller.BSD_KEYS): exactly 2 SIGDEF lines (LCA_L, LCA_R); poll reads only fids 1098907664/1098907666
```
(Existing tests switch from `signals = true/false` to `HelperSignals.ALL/NONE`.)

- [ ] **Step 2: Run** `.\gradlew.bat testDebugUnitTest --tests "app.speedstrip.helper.*"` — expected FAIL.
- [ ] **Step 3: Implement**; `SpeedHelper.loop` starts the poller for `BSD` with `SignalPoller.BSD_KEYS`, for `ALL` without a filter.
- [ ] **Step 4: Run** — expected PASS.

### Task 4: Feed levels from the speed source

**Files:**
- Modify: `app/src/main/java/app/speedstrip/LiveState.kt`, `speed/CarSpeedSource.kt`, `OverlayService.kt` (`startSource`), `Prefs.kt`

**Interfaces:**
- Consumes: `BlindSpotTracker`, `HelperSignals`.
- Produces: `LiveState.blindSpot: BlindSpotTracker` (single instance); `LiveState.bsdPreview: BsdSides?` and `LiveState.bsdPreviewUntil: Long`; `CarSpeedSource(context, forcedFid: Int?, signals: HelperSignals = NONE, logSignals: Boolean = false)`; `Prefs.bsdEdges` (default true, key `bsd_edges`), `Prefs.bsdSlantPercent` (default 7, key `bsd_slant`), `Prefs.bsdAlarmWidthPercent` (default 6, key `bsd_alarm_width`).

- [ ] **Step 1:** `CarSpeedSource`: every helper line → `LiveState.blindSpot.onLine(now)`; `SIG` lines → `blindSpot.onSignal(key, value)` (on change → `LiveState.changed()`), and to `SignalLog` only when `logSignals`; `stop()` → `blindSpot.reset()` + `LiveState.changed()`. Helper flag from `signals` (`--signals` / `--bsd` / none).
- [ ] **Step 2:** `OverlayService.startSource`: `signals = ALL` if `prefs.blindSpotDiag`, else `BSD` if `prefs.bsdEdges`, else `NONE`; `logSignals = prefs.blindSpotDiag`. Restart the source when `KEY_BSD_EDGES` changes.
- [ ] **Step 3:** Run all unit tests — expected PASS (no behaviour change for the speed path).

### Task 5: Edge view and windows on the cluster

**Files:**
- Create: `app/src/main/java/app/speedstrip/BlindSpotEdgeView.kt`, `app/src/main/java/app/speedstrip/EdgeWindows.kt`
- Modify: `OverlayWindow.kt` (share window context + layout params), `OverlayService.kt` (`updateOutput`, 500 ms re-check, listener)

**Interfaces:**
- Consumes: `EdgeGeometry`, `EdgeSide`, `BsdLevel`, `BsdSides`, `LiveState.blindSpot`, `LiveState.bsdPreview*`.
- Produces: `BlindSpotEdgeView(context, side: EdgeSide, displayW: Int, displayH: Int, slantPercent: Int, alarmWidthPercent: Int)` with `var level: BsdLevel`; `data class EdgeSpec(val displayW: Int, val displayH: Int, val slantPercent: Int, val alarmWidthPercent: Int)`; `EdgeWindows.specFor(display, prefs): EdgeSpec`, `EdgeWindows.attach(context, display, spec): EdgeWindows` (throws on failure), `fun show(sides: BsdSides)`, `fun remove()`, `val displayId`, `val spec`; `OverlayWindow.windowContext(context, display)` and `OverlayWindow.layoutParams(display, x, y, w, h, title)`.

- [ ] **Step 1:** View: draws in a canvas skewed by `EdgeGeometry.skew` (right side mirrored with `scale(-1, 1)`), a rect from the outer edge with a horizontal `LinearGradient` (solid half, then fade to transparent) of width `bandWidthPx`; quiet amber `0x8CFFB020`, alarm red `0xE6FF1744`; level changes fade 150 ms; alarm blinks by animating alpha 1 → 0.15 every 250 ms.
- [ ] **Step 2:** `EdgeWindows`: two windows from `OverlayWindow.layoutParams` at `EdgeGeometry.windowRect`, titled `SpeedStrip edge L/R`.
- [ ] **Step 3:** `OverlayService.updateOutput`: in the Overlay branch attach/replace edges when `prefs.bsdEdges` (same display, spec changed → re-attach), remove otherwise and in the other branches/`removeOverlay`. `applyBsd()` shows the preview while `now < bsdPreviewUntil`, else `blindSpot.current(now)`; called from a `LiveState` listener and every 500 ms while edges exist. Prefs `KEY_BSD_SLANT`/`KEY_BSD_ALARM_WIDTH`/`KEY_BSD_EDGES` → `updateOutput()`.
- [ ] **Step 4:** `.\gradlew.bat testDebugUnitTest assembleDebug` — expected PASS and an APK.

### Task 6: Settings, preview buttons, docs, version

**Files:**
- Modify: `res/layout/activity_main.xml`, `MainActivity.kt`, `README.md`, `app/build.gradle.kts`

- [ ] **Step 1:** New section «Слепые зоны на приборке» above the diagnostic: switch, «Наклон края: N %» seek (0–15), «Ширина тревоги: N %» seek (3–12), buttons «Тихо слева» / «Тревога справа» (set `LiveState.bsdPreview` + `bsdPreviewUntil = now + 3000`, `LiveState.changed()`), a 13sp hint on what each level means and that it works only with output «Оверлей». Status line «Слепые зоны: слева …, справа …» in the car block.
- [ ] **Step 2:** README: feature in «Как это устроено», checklist block, code table rows. Version 0.3 (`versionCode = 3`).
- [ ] **Step 3:** `.\gradlew.bat testDebugUnitTest assembleDebug` — expected PASS; commit on `diag/blind-spot`.
