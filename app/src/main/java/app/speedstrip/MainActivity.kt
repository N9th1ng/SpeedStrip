package app.speedstrip

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import app.speedstrip.car.BlindSpotSignals
import app.speedstrip.car.BsdLevel
import app.speedstrip.car.BsdSides
import app.speedstrip.car.CarAdb
import app.speedstrip.car.CarControl
import app.speedstrip.car.SignalLog
import app.speedstrip.car.TyreHide
import app.speedstrip.car.TyreHolder
import app.speedstrip.map.MapEngine
import app.speedstrip.map.MapGeometry
import app.speedstrip.map.MapPalette
import app.speedstrip.navi.NaviGeometry
import app.speedstrip.navi.NaviHint
import app.speedstrip.navi.NaviHints
import app.speedstrip.navi.NaviHistory
import app.speedstrip.navi.NaviListener
import app.speedstrip.navi.NaviLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Settings screen (runs on the center screen). Every change is saved immediately. */
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var io: ExecutorService

    private lateinit var switchEnabled: Switch
    private lateinit var textStatus: TextView
    private lateinit var buttonOverlayPermission: Button
    private lateinit var buttonLocationPermission: Button
    private lateinit var editLimit: EditText
    private lateinit var editCritical: EditText
    private lateinit var textThresholdError: TextView
    private lateinit var swatchNormal: GradientStripView
    private lateinit var swatchWarning: GradientStripView
    private lateinit var swatchCritical: GradientStripView
    private lateinit var labelNormal: TextView
    private lateinit var labelWarning: TextView
    private lateinit var labelCritical: TextView
    private lateinit var labelHeight: TextView
    private lateinit var seekHeight: SeekBar
    private lateinit var radioSource: RadioGroup
    private lateinit var labelSim: TextView
    private lateinit var seekSim: SeekBar
    private lateinit var switchUseAdb: Switch
    private lateinit var textAdb: TextView
    private lateinit var editFid: EditText
    private lateinit var radioOutput: RadioGroup
    private lateinit var spinnerDisplay: Spinner
    private lateinit var textDisplays: TextView
    private lateinit var labelX: TextView
    private lateinit var seekX: SeekBar
    private lateinit var labelY: TextView
    private lateinit var seekY: SeekBar
    private lateinit var labelWidth: TextView
    private lateinit var seekWidth: SeekBar
    private lateinit var switchCalibration: Switch
    private lateinit var switchAutoProjection: Switch
    private lateinit var switchBsdEdges: Switch
    private lateinit var labelBsdSlant: TextView
    private lateinit var seekBsdSlant: SeekBar
    private lateinit var labelBsdQuietWidth: TextView
    private lateinit var seekBsdQuietWidth: SeekBar
    private lateinit var labelBsdWidth: TextView
    private lateinit var seekBsdWidth: SeekBar
    private lateinit var labelBsdBrightDay: TextView
    private lateinit var seekBsdBrightDay: SeekBar
    private lateinit var labelBsdBrightNight: TextView
    private lateinit var seekBsdBrightNight: SeekBar
    private lateinit var switchBlindSpotDiag: Switch
    private lateinit var textBlindSpot: TextView
    private lateinit var textBlindSpotChanges: TextView
    private lateinit var switchNaviHints: Switch
    private lateinit var switchNaviStreet: Switch
    private lateinit var labelNaviX: TextView
    private lateinit var seekNaviX: SeekBar
    private lateinit var labelNaviY: TextView
    private lateinit var seekNaviY: SeekBar
    private lateinit var labelNaviSize: TextView
    private lateinit var seekNaviSize: SeekBar
    private lateinit var switchNaviDiag: Switch
    private lateinit var textNavi: TextView
    private lateinit var layoutNaviImages: LinearLayout
    private lateinit var textNaviNow: TextView
    private lateinit var textNaviHistory: TextView
    private lateinit var textEvents: TextView
    private lateinit var textMap: TextView
    private lateinit var textTyre: TextView
    private var mapCache = ""

    private var displayChoices: List<String?> = emptyList() // spinner position -> display name (null = auto)
    private var populatingDisplays = false
    // Navigator diagnostic: what is on screen now, so frequent status updates skip unchanged parts.
    private var naviShownVersion = -1
    private var naviShownImages = -1
    private var naviImagesAt = 0L
    private var naviAccess = false
    private var naviApps = ""
    private val liveListener: () -> Unit = { renderStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        io = Executors.newSingleThreadExecutor()
        bindViews()
        setupEnabled()
        setupThresholds()
        setupColors()
        setupHeight()
        setupSource()
        setupCar()
        setupOutput()
        setupDisplays()
        setupBlindSpot()
        setupNavi()
        setupMap()
    }

    override fun onResume() {
        super.onResume()
        LiveState.addListener(liveListener)
        updatePermissionButtons()
        refreshDisplayList()
        refreshNaviInfo()
        refreshMapCache()
        renderStatus()
        remindAutostartAfterUpdate()
        refreshAdbSystem()
    }

    /** Reads the head unit's ADB-related settings (getprop is slow-ish: off the main thread). */
    private fun refreshAdbSystem() {
        io.execute {
            LiveState.adbSystem = app.speedstrip.car.AdbSystemInfo.read(this).summary()
            LiveState.changed()
        }
    }

    override fun onPause() {
        LiveState.removeListener(liveListener)
        super.onPause()
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun bindViews() {
        switchEnabled = findViewById(R.id.switchEnabled)
        textStatus = findViewById(R.id.textStatus)
        buttonOverlayPermission = findViewById(R.id.buttonOverlayPermission)
        buttonLocationPermission = findViewById(R.id.buttonLocationPermission)
        editLimit = findViewById(R.id.editLimit)
        editCritical = findViewById(R.id.editCritical)
        textThresholdError = findViewById(R.id.textThresholdError)
        swatchNormal = findViewById(R.id.swatchNormal)
        swatchWarning = findViewById(R.id.swatchWarning)
        swatchCritical = findViewById(R.id.swatchCritical)
        labelNormal = findViewById(R.id.labelNormal)
        labelWarning = findViewById(R.id.labelWarning)
        labelCritical = findViewById(R.id.labelCritical)
        labelHeight = findViewById(R.id.labelHeight)
        seekHeight = findViewById(R.id.seekHeight)
        radioSource = findViewById(R.id.radioSource)
        labelSim = findViewById(R.id.labelSim)
        seekSim = findViewById(R.id.seekSim)
        switchUseAdb = findViewById(R.id.switchUseAdb)
        textAdb = findViewById(R.id.textAdb)
        editFid = findViewById(R.id.editFid)
        radioOutput = findViewById(R.id.radioOutput)
        spinnerDisplay = findViewById(R.id.spinnerDisplay)
        textDisplays = findViewById(R.id.textDisplays)
        labelX = findViewById(R.id.labelX)
        seekX = findViewById(R.id.seekX)
        labelY = findViewById(R.id.labelY)
        seekY = findViewById(R.id.seekY)
        labelWidth = findViewById(R.id.labelWidth)
        seekWidth = findViewById(R.id.seekWidth)
        switchCalibration = findViewById(R.id.switchCalibration)
        switchAutoProjection = findViewById(R.id.switchAutoProjection)
        switchBsdEdges = findViewById(R.id.switchBsdEdges)
        labelBsdSlant = findViewById(R.id.labelBsdSlant)
        seekBsdSlant = findViewById(R.id.seekBsdSlant)
        labelBsdQuietWidth = findViewById(R.id.labelBsdQuietWidth)
        seekBsdQuietWidth = findViewById(R.id.seekBsdQuietWidth)
        labelBsdWidth = findViewById(R.id.labelBsdWidth)
        seekBsdWidth = findViewById(R.id.seekBsdWidth)
        labelBsdBrightDay = findViewById(R.id.labelBsdBrightDay)
        seekBsdBrightDay = findViewById(R.id.seekBsdBrightDay)
        labelBsdBrightNight = findViewById(R.id.labelBsdBrightNight)
        seekBsdBrightNight = findViewById(R.id.seekBsdBrightNight)
        switchBlindSpotDiag = findViewById(R.id.switchBlindSpotDiag)
        textBlindSpot = findViewById(R.id.textBlindSpot)
        textBlindSpotChanges = findViewById(R.id.textBlindSpotChanges)
        switchNaviHints = findViewById(R.id.switchNaviHints)
        switchNaviStreet = findViewById(R.id.switchNaviStreet)
        labelNaviX = findViewById(R.id.labelNaviX)
        seekNaviX = findViewById(R.id.seekNaviX)
        labelNaviY = findViewById(R.id.labelNaviY)
        seekNaviY = findViewById(R.id.seekNaviY)
        labelNaviSize = findViewById(R.id.labelNaviSize)
        seekNaviSize = findViewById(R.id.seekNaviSize)
        switchNaviDiag = findViewById(R.id.switchNaviDiag)
        textNavi = findViewById(R.id.textNavi)
        layoutNaviImages = findViewById(R.id.layoutNaviImages)
        textNaviNow = findViewById(R.id.textNaviNow)
        textNaviHistory = findViewById(R.id.textNaviHistory)
        textEvents = findViewById(R.id.textEvents)
    }

    // ---- enable / permissions ----

    private fun setupEnabled() {
        switchEnabled.isChecked = prefs.enabled
        switchEnabled.setOnCheckedChangeListener { _, checked ->
            prefs.enabled = checked
            if (checked) OverlayService.start(this) else OverlayService.stop(this)
        }
        if (prefs.enabled) OverlayService.start(this)

        buttonOverlayPermission.setOnClickListener {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            try {
                startActivity(intent)
            } catch (e: Exception) {
                toast("Экран разрешения не найден. Нажмите «Подключить ADB и выдать разрешения».")
            }
        }
        buttonLocationPermission.setOnClickListener {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQUEST_LOCATION,
            )
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updatePermissionButtons()
        if (prefs.enabled) OverlayService.refresh(this)
    }

    private fun updatePermissionButtons() {
        buttonOverlayPermission.visibility = if (Settings.canDrawOverlays(this)) View.GONE else View.VISIBLE
        val hasLocation = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        buttonLocationPermission.visibility = if (hasLocation) View.GONE else View.VISIBLE
    }

    // ---- thresholds ----

    private fun setupThresholds() {
        editLimit.setText(prefs.limitKmh.toString())
        editCritical.setText(prefs.criticalKmh.toString())
        val watcher = object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = saveThresholds()
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        }
        editLimit.addTextChangedListener(watcher)
        editCritical.addTextChangedListener(watcher)
    }

    private fun saveThresholds() {
        val limit = editLimit.text.toString().toIntOrNull()
        val critical = editCritical.text.toString().toIntOrNull()
        val error = StripConfig.validate(limit, critical)
        textThresholdError.text = error.orEmpty()
        textThresholdError.visibility = if (error == null) View.GONE else View.VISIBLE
        if (error == null) {
            if (prefs.limitKmh != limit) prefs.limitKmh = limit!!
            if (prefs.criticalKmh != critical) prefs.criticalKmh = critical!!
            renderColors()
        }
    }

    // ---- colors ----

    private fun setupColors() {
        findViewById<View>(R.id.rowColorNormal).setOnClickListener {
            ColorPickerDialog.show(this, "Цвет: ниже ограничения", prefs.normalColor) {
                prefs.normalColor = it
                renderColors()
            }
        }
        findViewById<View>(R.id.rowColorWarning).setOnClickListener {
            ColorPickerDialog.show(this, "Цвет: от ограничения до критической", prefs.warningColor) {
                prefs.warningColor = it
                renderColors()
            }
        }
        findViewById<View>(R.id.rowColorCritical).setOnClickListener {
            ColorPickerDialog.show(this, "Цвет: критическая и выше", prefs.criticalColor) {
                prefs.criticalColor = it
                renderColors()
            }
        }
        findViewById<Button>(R.id.buttonResetColors).setOnClickListener {
            prefs.resetColors()
            renderColors()
        }
        renderColors()
    }

    private fun renderColors() {
        swatchNormal.setStripColor(prefs.normalColor, animate = false)
        swatchWarning.setStripColor(prefs.warningColor, animate = false)
        swatchCritical.setStripColor(prefs.criticalColor, animate = false)
        val l = prefs.limitKmh
        val c = prefs.criticalKmh
        labelNormal.text = "меньше $l км/ч"
        labelWarning.text = if (c > l) "$l–${c - 1} км/ч" else "(нет зоны: пороги равны)"
        labelCritical.text = "$c км/ч и больше"
    }

    // ---- height ----

    private fun setupHeight() {
        bindPercent(seekHeight, Prefs.MIN_HEIGHT_PERCENT, Prefs.MAX_HEIGHT_PERCENT, { prefs.heightPercent }) {
            prefs.heightPercent = it
        }
        bindPercent(seekY, 0, StripGeometry.MAX_OFFSET_PERCENT, { prefs.stripYPercent }) { prefs.stripYPercent = it }
        bindPercent(seekX, 0, StripGeometry.MAX_OFFSET_PERCENT, { prefs.stripXPercent }) { prefs.stripXPercent = it }
        bindPercent(seekWidth, StripGeometry.MIN_WIDTH_PERCENT, 100, { prefs.stripWidthPercent }) {
            prefs.stripWidthPercent = it
        }
        switchCalibration.isChecked = prefs.calibration
        switchCalibration.setOnCheckedChangeListener { _, checked -> prefs.calibration = checked }
        renderHeight()
    }

    /** A SeekBar for a percentage setting in [min]..[max]; saves on every move, then calls [render]. */
    private fun bindPercent(
        bar: SeekBar,
        min: Int,
        max: Int,
        get: () -> Int,
        render: () -> Unit = { renderHeight() },
        set: (Int) -> Unit,
    ) {
        bar.max = max - min
        bar.progress = get().coerceIn(min, max) - min
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                set(progress + min)
                render()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
    }

    private fun renderHeight() {
        labelHeight.text = "Высота полосы: ${prefs.heightPercent} % высоты экрана"
        labelY.text = "Отступ сверху: ${prefs.stripYPercent} %"
        labelX.text = "Отступ слева: ${prefs.stripXPercent} %"
        labelWidth.text = "Ширина полосы: ${prefs.stripWidthPercent} %"
    }

    // ---- speed source / simulation ----

    private fun setupSource() {
        radioSource.check(
            when (prefs.sourceMode) {
                SourceMode.AUTO -> R.id.sourceAuto
                SourceMode.BYD -> R.id.sourceByd
                SourceMode.GPS -> R.id.sourceGps
                SourceMode.SIMULATION -> R.id.sourceSim
            }
        )
        radioSource.setOnCheckedChangeListener { _, id ->
            prefs.sourceMode = when (id) {
                R.id.sourceByd -> SourceMode.BYD
                R.id.sourceGps -> SourceMode.GPS
                R.id.sourceSim -> SourceMode.SIMULATION
                else -> SourceMode.AUTO
            }
            renderSim()
        }

        seekSim.max = 200
        seekSim.progress = prefs.simulatedSpeed.roundToInt().coerceIn(0, 200)
        seekSim.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                prefs.simulatedSpeed = progress.toFloat()
                renderSim()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        renderSim()
    }

    private fun renderSim() {
        val hint = if (prefs.sourceMode == SourceMode.SIMULATION) "" else " (действует при источнике «Симуляция»)"
        labelSim.text = "Скорость симуляции: ${prefs.simulatedSpeed.roundToInt()} км/ч$hint"
    }

    // ---- car ADB ----

    private fun setupCar() {
        switchUseAdb.isChecked = prefs.useCarAdb
        switchUseAdb.setOnCheckedChangeListener { _, checked -> prefs.useCarAdb = checked }

        editFid.setText(prefs.forcedFid?.toString().orEmpty())
        // Saved when editing ends (Done / focus lost): each change restarts the speed helper.
        fun saveFid() {
            val text = editFid.text.toString().trim()
            val value = text.toIntOrNull()
            if (text.isEmpty() && prefs.forcedFid != null) prefs.forcedFid = null
            else if (value != null && value != prefs.forcedFid) prefs.forcedFid = value
        }
        editFid.setOnEditorActionListener { _, _, _ ->
            saveFid()
            false
        }
        editFid.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) saveFid() }

        findViewById<Button>(R.id.buttonAdbConnect).setOnClickListener {
            toast("Подключаюсь к ADB машины… Если появится запрос отладки — отметьте «Всегда» и нажмите «Разрешить».")
            runCar("Подключение ADB") {
                CarAdb.connection(this, userInitiated = true)
                val grants = CarControl.grantMissing(this)
                LiveState.shellDisplays = CarControl.displays(this)
                LiveState.carInfo = CarControl.systemInfo(this)
                "ADB подключён, разрешения в порядке." + if (grants.isNotBlank()) "\n$grants" else ""
            }
        }
        findViewById<Button>(R.id.buttonProjectionOn).setOnClickListener {
            runCar("Проекция: ВКЛ") { CarControl.projectionOn(this) }
        }
        findViewById<Button>(R.id.buttonProjectionOff).setOnClickListener {
            runCar("Проекция: ВЫКЛ") { CarControl.projectionOff(this, "кнопка") }
        }
        switchAutoProjection.isChecked = prefs.autoProjection
        switchAutoProjection.setOnCheckedChangeListener { _, checked -> prefs.autoProjection = checked }

        val devTools = findViewById<Button>(R.id.buttonDevTools)
        val devToolsIntent = findDevTools()
        if (devToolsIntent == null) devTools.visibility = View.GONE
        devTools.setOnClickListener {
            try {
                startActivity(devToolsIntent)
                toast("Включите «Debug Mode when USB is Connected» и «Wireless adb debug switch».")
            } catch (e: Exception) {
                toast("Не удалось открыть BydDevelopmentTools")
            }
        }

        val autostart = findViewById<Button>(R.id.buttonAutostart)
        val hint = findViewById<TextView>(R.id.textAutostartHint)
        val bydScreen = bydAutostartIntent()
        if (bydScreen == null) {
            autostart.visibility = View.GONE
            hint.visibility = View.GONE
        }
        autostart.setOnClickListener { openAutostartSettings() }
    }

    /** A launcher entry of BYD's engineering app (BydDevelopmentTools), if it has one. */
    private fun findDevTools(): Intent? {
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val hit = runCatching { packageManager.queryIntentActivities(main, 0) }.getOrDefault(emptyList())
            .firstOrNull { ri ->
                val pkg = ri.activityInfo.packageName
                val label = ri.loadLabel(packageManager).toString()
                pkg != packageName && (pkg.contains("develop", true) || label.contains("develop", true))
            } ?: return null
        return Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(hit.activityInfo.packageName, hit.activityInfo.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** BYD's app-start management screen, or null when this is not a BYD head unit. */
    private fun bydAutostartIntent(): Intent? {
        val intent = Intent().setClassName(
            "com.byd.appstartmanagement", "com.byd.appstartmanagement.frame.AppStartManagement",
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (packageManager.resolveActivity(intent, 0) != null) intent else null
    }

    private fun openAutostartSettings() {
        val intent = bydAutostartIntent()
            ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        try {
            startActivity(intent)
            toast("Найдите «Полоса скорости»: переключатель должен быть ВЫКЛЮЧЕН (это список запретов).")
        } catch (e: Exception) {
            toast("Не удалось открыть настройки автозапуска")
        }
    }

    /** After each update, remind about BYD's autostart list (firmware updates can reset it). */
    private fun remindAutostartAfterUpdate() {
        val version = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionCode
        }.getOrDefault(0)
        if (prefs.lastSeenVersion == version) return
        prefs.lastSeenVersion = version
        if (bydAutostartIntent() == null) return
        AlertDialog.Builder(this)
            .setTitle("Проверьте автозапуск")
            .setMessage(
                "Чтобы полоса появлялась сама при включении машины, в «Управлении запуском приложений» BYD " +
                    "переключатель «Полоса скорости» должен быть ВЫКЛЮЧЕН (это список запретов). " +
                    "Проверяйте это после обновлений приложения и прошивки."
            )
            .setPositiveButton("Открыть") { _, _ -> openAutostartSettings() }
            .setNegativeButton("Позже", null)
            .show()
    }

    /** Runs a blocking car action off the main thread and shows its result. */
    private fun runCar(title: String, action: () -> String) {
        io.execute {
            val result = try {
                action()
            } catch (e: Exception) {
                "Ошибка: " + CarAdb.describe(e)
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                AlertDialog.Builder(this).setTitle(title).setMessage(result.ifBlank { "Готово" })
                    .setPositiveButton("OK", null).show()
                updatePermissionButtons()
                refreshDisplayList()
                refreshAdbSystem()
                if (prefs.enabled) OverlayService.refresh(this)
            }
        }
    }

    // ---- output / displays ----

    private fun setupOutput() {
        radioOutput.check(
            when (prefs.outputMode) {
                OutputMode.AUTO -> R.id.outputAuto
                OutputMode.OVERLAY -> R.id.outputOverlay
                OutputMode.ACTIVITY -> R.id.outputActivity
            }
        )
        radioOutput.setOnCheckedChangeListener { _, id ->
            prefs.outputMode = when (id) {
                R.id.outputOverlay -> OutputMode.OVERLAY
                R.id.outputActivity -> OutputMode.ACTIVITY
                else -> OutputMode.AUTO
            }
        }
    }

    private fun setupDisplays() {
        findViewById<Button>(R.id.buttonRefreshDisplays).setOnClickListener {
            if (prefs.useCarAdb) {
                io.execute {
                    runCatching { LiveState.shellDisplays = CarControl.displays(this) }
                    runOnUiThread { refreshDisplayList() }
                }
            }
            refreshDisplayList()
        }
        spinnerDisplay.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (populatingDisplays || position !in displayChoices.indices) return
                val chosen = displayChoices[position]
                if (chosen != prefs.displayName) prefs.displayName = chosen
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun refreshDisplayList() {
        val appDisplays = DisplayTargets.all(this)
        val appNames = appDisplays.map { it.name }.toSet()
        val shell = LiveState.shellDisplays

        val names = ArrayList<String?>()
        val labels = ArrayList<String>()
        names += null
        labels += "Авто (приборная панель)"
        appDisplays.forEach {
            names += it.name
            labels += DisplayTargets.describe(it)
        }
        shell.filter { it.name !in appNames }.forEach {
            names += it.name
            labels += "#${it.id} «${it.name}» ${it.width}×${it.height} — только через ADB"
        }
        val saved = prefs.displayName
        if (saved != null && saved !in names) {
            names += saved
            labels += "«$saved» (сейчас не найден)"
        }

        populatingDisplays = true
        displayChoices = names
        spinnerDisplay.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        spinnerDisplay.setSelection(names.indexOf(saved).coerceAtLeast(0), false)
        spinnerDisplay.post { populatingDisplays = false }

        val text = StringBuilder()
        text.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT)
            .append("), ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        text.append("Видит приложение:\n")
        appDisplays.forEach { text.append("  ").append(DisplayTargets.describe(it)).append('\n') }
        if (shell.isNotEmpty()) {
            text.append("Видит ADB (shell):\n")
            shell.forEach {
                text.append("  #${it.id} «${it.name}» ${it.width}×${it.height} uid=${it.ownerUid} ")
                    .append(it.flags.sorted().joinToString(",")).append('\n')
            }
        } else if (prefs.useCarAdb) {
            text.append("ADB-список дисплеев пока пуст (нажмите «Подключить ADB…»)\n")
        }
        textDisplays.text = text.toString().trim()
    }

    // ---- blind spots (diagnostic) ----

    private fun setupBlindSpot() {
        switchBsdEdges.isChecked = prefs.bsdEdges
        switchBsdEdges.setOnCheckedChangeListener { _, checked ->
            prefs.bsdEdges = checked
            renderStatus()
        }
        val renderBsd = { renderBsdLabels() }
        bindPercent(seekBsdSlant, EdgeGeometry.MIN_SLANT, EdgeGeometry.MAX_SLANT, { prefs.bsdSlantPercent }, renderBsd) {
            prefs.bsdSlantPercent = it
        }
        bindPercent(
            seekBsdQuietWidth, EdgeGeometry.MIN_QUIET_WIDTH, EdgeGeometry.MAX_QUIET_WIDTH,
            { prefs.bsdQuietWidthPercent }, renderBsd,
        ) { prefs.bsdQuietWidthPercent = it }
        bindPercent(
            seekBsdWidth, EdgeGeometry.MIN_ALARM_WIDTH, EdgeGeometry.MAX_ALARM_WIDTH,
            { prefs.bsdAlarmWidthPercent }, renderBsd,
        ) { prefs.bsdAlarmWidthPercent = it }
        bindPercent(
            seekBsdBrightDay, EdgeGeometry.MIN_BRIGHTNESS, EdgeGeometry.MAX_BRIGHTNESS,
            { prefs.bsdBrightnessDay }, renderBsd,
        ) { prefs.bsdBrightnessDay = it }
        bindPercent(
            seekBsdBrightNight, EdgeGeometry.MIN_BRIGHTNESS, EdgeGeometry.MAX_BRIGHTNESS,
            { prefs.bsdBrightnessNight }, renderBsd,
        ) { prefs.bsdBrightnessNight = it }
        renderBsdLabels()
        findViewById<Button>(R.id.buttonBsdPreviewQuiet).setOnClickListener {
            previewBsd(BsdSides(BsdLevel.QUIET, BsdLevel.NONE))
        }
        findViewById<Button>(R.id.buttonBsdPreviewAlarm).setOnClickListener {
            previewBsd(BsdSides(BsdLevel.NONE, BsdLevel.ALARM))
        }

        switchBlindSpotDiag.isChecked = prefs.blindSpotDiag
        switchBlindSpotDiag.setOnCheckedChangeListener { _, checked ->
            prefs.blindSpotDiag = checked
            renderStatus()
        }
        findViewById<Button>(R.id.buttonBlindSpotClear).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Очистить записи датчиков?")
                .setMessage("Текущие значения останутся, история изменений удалится.")
                .setPositiveButton("Очистить") { _, _ ->
                    SignalLog.clear(this)
                    renderStatus()
                }
                .setNegativeButton("Отмена", null)
                .show()
        }
    }

    private fun renderBsdLabels() {
        labelBsdSlant.text = "Наклон края: ${prefs.bsdSlantPercent} % ширины экрана"
        labelBsdQuietWidth.text = "Ширина жёлтого маркера: ${prefs.bsdQuietWidthPercent} % ширины экрана"
        labelBsdWidth.text = "Ширина красного маркера: ${prefs.bsdAlarmWidthPercent} % ширины экрана"
        val night = NightMode.isNight(resources.configuration)
        labelBsdBrightDay.text = "Яркость днём: ${prefs.bsdBrightnessDay} %" + (if (!night) " (действует сейчас)" else "")
        labelBsdBrightNight.text = "Яркость ночью: ${prefs.bsdBrightnessNight} %" + (if (night) " (действует сейчас)" else "")
    }

    /** Shows [sides] on the cluster for a few seconds (the service draws it). */
    private fun previewBsd(sides: BsdSides) {
        when {
            !prefs.bsdEdges -> toast("Сначала включите подсветку края приборки.")
            LiveState.overlayDisplay == null ->
                toast("Подсветка работает только при способе вывода «Оверлей», когда полоса на приборке.")
            else -> {
                LiveState.bsdPreview = sides
                LiveState.bsdPreviewUntil = SystemClock.elapsedRealtime() + BSD_PREVIEW_MS
                LiveState.changed()
            }
        }
    }

    private fun bsdText(level: BsdLevel): String = when (level) {
        BsdLevel.NONE -> "пусто"
        BsdLevel.QUIET -> "машина"
        BsdLevel.ALARM -> "тревога"
    }

    private fun renderBlindSpot() {
        val stats = SignalLog.stats(this)
        val summary = stats.summary(BlindSpotSignals::meaning)
        textBlindSpot.text = when {
            !prefs.blindSpotDiag && summary.isBlank() -> "Выключено."
            !prefs.blindSpotDiag -> "Выключено. Последние данные:\n$summary"
            summary.isBlank() ->
                "Пока нет данных. Нужен ADB машины и источник скорости «Авто» или «Только автомобиль»."
            else -> summary
        }
        textBlindSpotChanges.text = stats.recentText(RECENT_CHANGES, BlindSpotSignals::meaning)
            .ifBlank { "изменений пока не было" }
    }

    // ---- navigator card on the cluster, and its diagnostic ----

    private fun setupNavi() {
        switchNaviHints.isChecked = prefs.naviHints
        switchNaviHints.setOnCheckedChangeListener { _, checked ->
            prefs.naviHints = checked
            if (checked && !NaviListener.accessGranted(this)) grantNaviAccess()
            renderStatus()
        }
        switchNaviStreet.isChecked = prefs.naviStreet
        switchNaviStreet.setOnCheckedChangeListener { _, checked -> prefs.naviStreet = checked }
        findViewById<Switch>(R.id.switchNaviArrival).apply {
            isChecked = prefs.naviArrival
            setOnCheckedChangeListener { _, checked -> prefs.naviArrival = checked }
        }
        val relabel = { renderNaviLabels() }
        bindPercent(seekNaviX, 0, 100, { prefs.naviXPercent }, relabel) { prefs.naviXPercent = it }
        bindPercent(seekNaviY, 0, 100, { prefs.naviYPercent }, relabel) { prefs.naviYPercent = it }
        bindPercent(seekNaviSize, NaviGeometry.MIN_SIZE, NaviGeometry.MAX_SIZE, { prefs.naviSizePercent }, relabel) {
            prefs.naviSizePercent = it
        }
        renderNaviLabels()
        findViewById<Button>(R.id.buttonNaviPreview).setOnClickListener { previewNavi() }

        switchNaviDiag.isChecked = prefs.naviDiag
        switchNaviDiag.setOnCheckedChangeListener { _, checked ->
            prefs.naviDiag = checked
            renderStatus()
        }
        findViewById<Button>(R.id.buttonNaviAccess).setOnClickListener { grantNaviAccess() }
        findViewById<Button>(R.id.buttonNaviClear).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Очистить записи Навигатора?")
                .setMessage("Удалятся записанные уведомления и картинки.")
                .setPositiveButton("Очистить") { _, _ -> NaviLog.clear(this) }
                .setNegativeButton("Отмена", null)
                .show()
        }
    }

    private fun renderNaviLabels() {
        labelNaviX.text = "Карточка по горизонтали: ${prefs.naviXPercent} % (0 — у левого края, 100 — у правого)"
        labelNaviY.text = "Карточка по вертикали: ${prefs.naviYPercent} % (0 — вверху, 100 — внизу)"
        labelNaviSize.text = "Высота карточки: ${prefs.naviSizePercent} % высоты экрана"
    }

    /** Shows a sample card on the cluster for a few seconds (the service draws it). */
    private fun previewNavi() {
        when {
            !prefs.naviHints -> toast("Сначала включите стрелку Навигатора на приборке.")
            LiveState.overlayDisplay == null ->
                toast("Карточка работает только при способе вывода «Оверлей», когда полоса на приборке.")
            else -> {
                LiveState.naviPreview = NaviHint(
                    NaviHints.sampleArrow(), alert = false, distance = "350 м", street = "улица Примерная",
                    arrival = "14:32", source = "preview", remainingTime = "18 мин",
                )
                LiveState.naviPreviewUntil = SystemClock.elapsedRealtime() + NAVI_PREVIEW_MS
                LiveState.changed()
            }
        }
    }

    private fun naviStatus(): String = when {
        !prefs.naviHints -> "стрелка выключена"
        !naviAccess -> "нет доступа к уведомлениям"
        !NaviLog.connected -> "ждёт подключения к уведомлениям"
        else -> LiveState.naviHint?.let { h ->
            listOfNotNull(
                when {
                    h.alert -> "предупреждение"
                    h.icon != null -> "стрелка"
                    else -> "без стрелки"
                },
                h.distance,
                h.street,
            ).joinToString(", ")
        } ?: "маршрута нет"
    }

    /** Notification access over the car's ADB; failing that, the system screen (if the firmware has it). */
    private fun grantNaviAccess() {
        if (NaviListener.accessGranted(this)) {
            NaviListener.rebind(this)
            toast("Доступ к уведомлениям уже есть.")
            return
        }
        toast("Выдаю доступ к уведомлениям через ADB машины…")
        CarAdb.allowAutoRetry()
        io.execute {
            val problem = try {
                val out = CarControl.allowNotificationListener(this)
                if (NaviListener.accessGranted(this)) null
                else "Команда выполнена, но доступа нет." + if (out.isNotBlank()) "\n$out" else ""
            } catch (e: Exception) {
                "Ошибка: " + CarAdb.describe(e)
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                refreshNaviInfo()
                renderStatus()
                if (problem == null) {
                    toast("Доступ к уведомлениям выдан.")
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Доступ к уведомлениям")
                        .setMessage("$problem\n\nМожно попробовать выдать его вручную, если в прошивке есть этот экран.")
                        .setPositiveButton("Открыть экран") { _, _ -> openNotificationAccessScreen() }
                        .setNegativeButton("Закрыть", null)
                        .show()
                }
            }
        }
    }

    private fun openNotificationAccessScreen() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            toast("Экрана доступа к уведомлениям в прошивке нет. Подключите ADB машины и нажмите кнопку ещё раз.")
        }
    }

    /** Navigator versions and notification access (package manager calls: not on every status update). */
    private fun refreshNaviInfo() {
        naviAccess = NaviListener.accessGranted(this)
        val navi = appVersion(NaviHistory.NAVIGATOR)
        val maps = appVersion(NaviHistory.MAPS)
        naviApps = "Яндекс Навигатор: " + (navi?.let { "$it (стрелку отдаёт с 31.0.2)" } ?: "не найден") +
            "\nЯндекс Карты: " + (maps ?: "не найдены")
    }

    private fun appVersion(pkg: String): String? = runCatching {
        packageManager.getPackageInfo(pkg, 0).versionName ?: "?"
    }.getOrNull()

    private fun renderNavi() {
        val st = StringBuilder(naviApps)
        st.append("\nДоступ к уведомлениям: ")
            .append(if (naviAccess) "есть" else "нет (нажмите «Дать доступ к уведомлениям»)")
        st.append("\nСлушатель уведомлений: ").append(if (NaviLog.connected) "подключён" else "не подключён")
        st.append("\nДля приборки сейчас: ").append(naviStatus())
        st.append("\nПоследнее уведомление Навигатора: ").append(
            NaviLog.lastPostAt.takeIf { it > 0 }?.let { naviTime.format(Date(it)) } ?: "в этом запуске не было"
        )
        if (!prefs.naviDiag) st.append("\nЗапись выключена.")
        NaviLog.othersText().takeIf { it.isNotBlank() }?.let {
            st.append("\nУведомления других приложений (только названия): ").append(it)
        }
        textNavi.text = st.toString()

        val history = NaviLog.history(this)
        if (history.version != naviShownVersion) {
            naviShownVersion = history.version
            textNaviNow.text = history.currentText().ifBlank { "уведомлений Навигатора сейчас нет" }
            textNaviHistory.text = history.recent().joinToString("\n").ifBlank { "записей пока нет" }
        }
        // At most every 2 s: a navigator that draws the distance into its picture makes a new one each update.
        val now = SystemClock.elapsedRealtime()
        if (NaviLog.imagesVersion != naviShownImages && now - naviImagesAt >= NAVI_IMAGES_EVERY_MS) {
            naviShownImages = NaviLog.imagesVersion
            naviImagesAt = now
            renderNaviImages()
        }
    }

    /** Every saved picture with its hash, to match the "img:<hash>" references in the records. */
    private fun renderNaviImages() {
        layoutNaviImages.removeAllViews()
        val files = NaviLog.images(this).take(MAX_NAVI_IMAGES)
        if (files.isEmpty()) {
            layoutNaviImages.addView(TextView(this).apply {
                text = "картинок пока нет"
                setTextColor(Color.WHITE)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            })
            return
        }
        for (f in files) {
            val bmp = runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() ?: continue
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(6), dp(6), dp(6), dp(6))
            }
            cell.addView(ImageView(this).apply {
                setImageBitmap(bmp)
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                maxWidth = dp(240)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(72))
            })
            cell.addView(TextView(this).apply {
                text = "${f.name.removePrefix("img-").removeSuffix(".png")}\n${bmp.width}×${bmp.height}"
                textSize = 10f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            })
            layoutNaviImages.addView(cell)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    // ---- mini-map on the cluster, and the tyre panel diagnostic ----

    private fun setupMap() {
        textMap = findViewById(R.id.textMap)
        textTyre = findViewById(R.id.textTyre)
        fun switch(id: Int, get: () -> Boolean, set: (Boolean) -> Unit) = findViewById<Switch>(id).apply {
            isChecked = get()
            setOnCheckedChangeListener { _, checked ->
                set(checked)
                renderStatus()
            }
        }
        switch(R.id.switchMiniMap, { prefs.miniMap }) { prefs.miniMap = it }
        switch(R.id.switchMapHideTyres, { prefs.mapHideTyres }) { prefs.mapHideTyres = it }
        switch(R.id.switchTyreDiag, { prefs.tyreDiag }) { prefs.tyreDiag = it }
        switch(R.id.switchTyreScreen, { prefs.tyreExtra(TyreHide.KEY_SCREEN) }) { prefs.setTyreExtra(TyreHide.KEY_SCREEN, it) }
        switch(R.id.switchTyreCan, { prefs.tyreExtra(TyreHide.KEY_CAN) }) { prefs.setTyreExtra(TyreHide.KEY_CAN, it) }
        switch(R.id.switchTyreIsa, { prefs.tyreExtra(TyreHide.KEY_ISA) }) { prefs.setTyreExtra(TyreHide.KEY_ISA, it) }
        switch(R.id.switchTyreFallback, { prefs.tyreAllowFallback }) { prefs.tyreAllowFallback = it }

        val labelX = findViewById<TextView>(R.id.labelMapX)
        val labelY = findViewById<TextView>(R.id.labelMapY)
        val labelSize = findViewById<TextView>(R.id.labelMapSize)
        val labelRange = findViewById<TextView>(R.id.labelMapRange)
        val labelDay = findViewById<TextView>(R.id.labelMapBrightDay)
        val labelNight = findViewById<TextView>(R.id.labelMapBrightNight)
        val relabel = {
            labelX.text = "Карта по горизонтали: ${prefs.mapXPercent} % (0 — у левого края, 100 — у правого)"
            labelY.text = "Карта по вертикали: ${prefs.mapYPercent} % (0 — вверху, 100 — внизу)"
            labelSize.text = "Размер карты: ${prefs.mapSizePercent} % высоты экрана"
            labelRange.text = "Масштаб: ${prefs.mapRangeM} м от машины до края карты " +
                "(на трассе карта сама отдаляется)"
            val night = NightMode.isNight(resources.configuration)
            labelDay.text = "Яркость днём: ${prefs.mapBrightnessDay} %" + (if (!night) " (действует сейчас)" else "")
            labelNight.text = "Яркость ночью: ${prefs.mapBrightnessNight} %" + (if (night) " (действует сейчас)" else "")
        }
        bindPercent(findViewById(R.id.seekMapX), 0, 100, { prefs.mapXPercent }, relabel) { prefs.mapXPercent = it }
        bindPercent(findViewById(R.id.seekMapY), 0, 100, { prefs.mapYPercent }, relabel) { prefs.mapYPercent = it }
        bindPercent(findViewById(R.id.seekMapSize), MapGeometry.MIN_SIZE, MapGeometry.MAX_SIZE, { prefs.mapSizePercent }, relabel) {
            prefs.mapSizePercent = it
        }
        // The range slider moves in steps of RANGE_STEP_M metres.
        bindPercent(
            findViewById(R.id.seekMapRange), MapGeometry.MIN_RANGE_M / RANGE_STEP_M, MapGeometry.MAX_RANGE_M / RANGE_STEP_M,
            { prefs.mapRangeM / RANGE_STEP_M }, relabel,
        ) { prefs.mapRangeM = it * RANGE_STEP_M }
        bindPercent(
            findViewById(R.id.seekMapBrightDay), MapGeometry.MIN_BRIGHTNESS, MapGeometry.MAX_BRIGHTNESS,
            { prefs.mapBrightnessDay }, relabel,
        ) { prefs.mapBrightnessDay = it }
        bindPercent(
            findViewById(R.id.seekMapBrightNight), MapGeometry.MIN_BRIGHTNESS, MapGeometry.MAX_BRIGHTNESS,
            { prefs.mapBrightnessNight }, relabel,
        ) { prefs.mapBrightnessNight = it }
        relabel()

        switch(R.id.switchMapRoute, { prefs.mapRoute }) { prefs.mapRoute = it }
        switch(R.id.switchMapStreetName, { prefs.mapStreetName }) { prefs.mapStreetName = it }
        switch(R.id.switchMapLand, { prefs.mapLand }) { prefs.mapLand = it }
        switch(R.id.switchMapBuildings, { prefs.mapBuildings }) { prefs.mapBuildings = it }
        switch(R.id.switchMapYards, { prefs.mapYards }) { prefs.mapYards = it }
        switch(R.id.switchMapOneWay, { prefs.mapOneWay }) { prefs.mapOneWay = it }
        switch(R.id.switchMapCircle, { prefs.mapCircle }) { prefs.mapCircle = it }
        switch(R.id.switchMapNorthUp, { prefs.mapNorthUp }) { prefs.mapNorthUp = it }
        switch(R.id.switchMapAutoZoom, { prefs.mapAutoZoom }) { prefs.mapAutoZoom = it }
        val labelTilt = findViewById<TextView>(R.id.labelMapTilt)
        val labelThickness = findViewById<TextView>(R.id.labelMapThickness)
        val labelRoadColor = findViewById<TextView>(R.id.labelMapRoadColor)
        val labelRouteColor = findViewById<TextView>(R.id.labelMapRouteColor)
        val relook = {
            labelTilt.text = "Наклон карты: ${prefs.mapTilt}°" +
                (if (prefs.mapTilt == 0) " (вид сверху)" else " (в перспективе; при «север вверху» не действует)")
            labelThickness.text = "Толщина линий: ${prefs.mapThickness} %"
            labelRoadColor.text = "Цвет дорог: " + MapPalette.ROAD_NAMES[prefs.mapRoadColor.coerceIn(0, MapPalette.ROAD_NAMES.size - 1)]
            labelRouteColor.text = "Цвет маршрута: " + MapPalette.ROUTE_NAMES[prefs.mapRouteColor.coerceIn(0, MapPalette.ROUTE_NAMES.size - 1)]
        }
        // The tilt moves in steps of 5 degrees, the thickness in steps of 10 %.
        bindPercent(findViewById(R.id.seekMapTilt), 0, MapGeometry.MAX_TILT / 5, { prefs.mapTilt / 5 }, relook) { prefs.mapTilt = it * 5 }
        bindPercent(
            findViewById(R.id.seekMapThickness), MapGeometry.MIN_THICKNESS / 10, MapGeometry.MAX_THICKNESS / 10,
            { prefs.mapThickness / 10 }, relook,
        ) { prefs.mapThickness = it * 10 }
        bindPercent(findViewById(R.id.seekMapRoadColor), 0, MapPalette.ROAD_NAMES.size - 1, { prefs.mapRoadColor }, relook) { prefs.mapRoadColor = it }
        bindPercent(findViewById(R.id.seekMapRouteColor), 0, MapPalette.ROUTE_NAMES.size - 1, { prefs.mapRouteColor }, relook) { prefs.mapRouteColor = it }
        relook()

        fun area(buttonId: Int, km: Int) = findViewById<Button>(buttonId).setOnClickListener {
            val engine = MapEngine.current
            val plan = engine?.areaPlan(km)
            when {
                engine == null -> toast("Загрузка идёт вместе с картой: включите мини-карту и полосу.")
                plan == null -> toast("Координат машины ещё нет: дождитесь GPS.")
                else -> AlertDialog.Builder(this)
                    .setTitle("Скачать область $km км вокруг машины?")
                    .setMessage(
                        "Участков: ${plan.first}, запросов к серверу: ${plan.second} (по одному на каждый включённый слой). " +
                            "По 8–12 секунд на запрос — около ${(plan.second * 12 + 59) / 60} мин, если сервер не занят. " +
                            "Уже скачанное пропускается; загрузку можно остановить, она продолжится с того же места.",
                    )
                    .setPositiveButton("Скачать") { _, _ ->
                        engine.startArea(km)?.let { toast(it) }
                        renderStatus()
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
            }
        }
        area(R.id.buttonMapArea5, 5)
        area(R.id.buttonMapArea10, 10)
        area(R.id.buttonMapArea20, 20)
        findViewById<Button>(R.id.buttonMapAreaStop).setOnClickListener {
            MapEngine.current?.stopArea() ?: run { prefs.mapArea = "" }
            renderStatus()
        }

        findViewById<Button>(R.id.buttonMapPreview).setOnClickListener {
            when {
                !prefs.miniMap -> toast("Сначала включите мини-карту.")
                LiveState.overlayDisplay == null ->
                    toast("Карта работает только при способе вывода «Оверлей», когда полоса на приборке.")
                else -> {
                    LiveState.mapPreviewUntil = SystemClock.elapsedRealtime() + MAP_PREVIEW_MS
                    LiveState.changed()
                }
            }
        }
        findViewById<Button>(R.id.buttonMapClear).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Очистить сохранённые дороги?")
                .setMessage("Дороги скачаются заново, когда будет связь.")
                .setPositiveButton("Очистить") { _, _ ->
                    io.execute {
                        runCatching { MapEngine.clearCache(this) }
                        refreshMapCache()
                    }
                }
                .setNegativeButton("Отмена", null)
                .show()
        }

        findViewById<Button>(R.id.buttonTyreOpen).setOnClickListener {
            runCar("Режим навигации: открыть") { TyreHolder.probe(this, open = true) }
        }
        findViewById<Button>(R.id.buttonTyreClose).setOnClickListener {
            LiveState.tyreHoldUntil = 0L
            runCar("Режим навигации: закрыть") { TyreHolder.probe(this, open = false) }
        }
        findViewById<Button>(R.id.buttonTyreHold).setOnClickListener {
            when {
                !LiveState.serviceRunning -> toast("Сначала включите полосу: статус держит служба.")
                !prefs.miniMap && !prefs.tyreDiag ->
                    toast("Сначала включите «Читать режим навигации машины» в этом блоке.")
                else -> {
                    LiveState.tyreProbeUntil = 0L
                    LiveState.tyreHoldUntil = SystemClock.elapsedRealtime() + TYRE_HOLD_MS
                    LiveState.changed()
                    toast("Держу статус навигации 30 секунд: смотрите на приборку.")
                }
            }
        }
    }

    /** Size of the saved roads (a walk over the files: off the main thread). */
    private fun refreshMapCache() {
        io.execute {
            val (tiles, bytes) = runCatching { MapEngine.cacheUse(this) }.getOrDefault(0 to 0L)
            mapCache = "Сохранено участков дорог: $tiles (${bytes / 1024} КБ)"
            runOnUiThread { if (!isFinishing) renderMap() }
        }
    }

    private fun gearText(now: Long): String = when (LiveState.gear.rawValue(now)) {
        1 -> "P"
        2 -> "R"
        3 -> "N"
        4 -> "D"
        null -> "неизвестна"
        else -> "?"
    }

    private fun renderMap() {
        val now = SystemClock.elapsedRealtime()
        textMap.text = "Карта: ${LiveState.mapStatus}\nПередача: ${gearText(now)}\n" +
            "Шины: ${LiveState.tyreNote}\n$mapCache"

        val sb = StringBuilder()
        for (flag in TyreHide.FLAGS) {
            val key = flag.def.key
            val where = LiveState.naviFlags.where(key)
            val value = LiveState.naviFlags.value(key, now)
            sb.append(flag.def.label).append(": ").append(value?.toString() ?: "нет данных")
            if (key == TyreHide.KEY_NAVI) {
                sb.append(
                    when (value) {
                        TyreHide.NAVI_OPEN -> " (открыт)"
                        TyreHide.NAVI_CLOSED -> " (закрыт)"
                        else -> ""
                    }
                )
            }
            sb.append(
                when {
                    where == null -> ""
                    where.fromFirmware -> "  [${where.device}/${where.fid}, из прошивки]"
                    else -> "  [${where.device}/${where.fid}, запасной номер]"
                }
            ).append('\n')
        }
        sb.append("Передача: ").append(gearText(now)).append('\n')
        sb.append("Сейчас: ").append(
            when {
                LiveState.tyresWanted -> "держу статус открытым"
                now < LiveState.tyreProbeUntil -> "разовая проверка, закрою через ${(LiveState.tyreProbeUntil - now) / 1000} с"
                prefs.tyreMarker != null -> "возвращаю значения машины"
                else -> "ничего не записано"
            }
        ).append('\n')
        sb.append("Последнее действие: ").append(LiveState.tyreNote).append('\n')
        val drops = LiveState.naviFlags.drops
        sb.append("Машина сама сбрасывала статус: ").append(drops).append(" раз")
        if (drops > 0) sb.append(", в последний раз через ${LiveState.naviFlags.lastHeldMs / 100 / 10f} с после открытия")
        if (!prefs.miniMap && !prefs.tyreDiag) sb.append("\nЧтение выключено.")
        textTyre.text = sb.toString()
    }

    // ---- live status ----

    private fun renderStatus() {
        val sb = StringBuilder()
        sb.append("Служба: ").append(if (LiveState.serviceRunning) "работает" else "остановлена").append('\n')
        val speed = LiveState.speedKmh
        sb.append("Скорость: ").append(speed?.let { "${it.roundToInt()} км/ч" } ?: "нет данных")
            .append(" (источник: ").append(LiveState.sourceLabel).append(")\n")
        if (speed != null) {
            val zone = prefs.stripConfig().zoneFor(speed)
            sb.append("Зона: ").append(
                when (zone) {
                    Zone.NORMAL -> "ниже ограничения"
                    Zone.WARNING -> "ограничение"
                    Zone.CRITICAL -> "критическая"
                }
            ).append('\n')
        }
        sb.append("Вывод: ").append(LiveState.outputLabel)
        LiveState.clusterActivityWanted?.let { wanted ->
            sb.append(if (LiveState.clusterActivityDisplay == wanted) " (окно открыто)" else " (окно ещё не открыто)")
        }
        if (prefs.calibration) sb.append("\nНа приборке сейчас калибровочная сетка")
        LiveState.problem?.let { sb.append("\n⚠ ").append(it) }
        textStatus.text = sb.toString()

        val car = StringBuilder()
        car.append("ADB: ").append(CarAdb.status).append('\n')
        car.append("Скорость из машины: ").append(LiveState.carNote).append('\n')
        car.append("Проекция приборки: ").append(
            when {
                LiveState.projectionOnHere -> "включена"
                prefs.projectionMarker -> "была включена — будет выключена при подключении ADB"
                else -> "выключена"
            }
        )
        car.append("\nСлепые зоны: ").append(
            if (!prefs.bsdEdges) {
                "подсветка выключена"
            } else {
                val bsd = LiveState.blindSpot.current(SystemClock.elapsedRealtime())
                "слева ${bsdText(bsd.left)}, справа ${bsdText(bsd.right)}"
            }
        )
        car.append("\nНавигатор: ").append(naviStatus())
        if (LiveState.carInfo.isNotBlank()) car.append("\nГоловное устройство: ").append(LiveState.carInfo)
        if (LiveState.adbSystem.isNotBlank()) car.append("\nСистема: ").append(LiveState.adbSystem)
        textAdb.text = car.toString()

        renderBlindSpot()
        renderNavi()
        renderMap()
        textEvents.text = EventLog.read(this).ifBlank { "пока пусто" }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQUEST_LOCATION = 1
        private const val RECENT_CHANGES = 60
        private const val BSD_PREVIEW_MS = 3_000L
        private const val MAX_NAVI_IMAGES = 40
        private const val NAVI_IMAGES_EVERY_MS = 2_000L
        private const val NAVI_PREVIEW_MS = 5_000L
        private const val MAP_PREVIEW_MS = 20_000L
        private const val TYRE_HOLD_MS = 30_000L
        private const val RANGE_STEP_M = 10
        private val naviTime = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US)
    }
}
