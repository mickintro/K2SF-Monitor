package com.k2sf.flashtool

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private val actionUsbPermission = "com.k2sf.flashtool.USB_PERMISSION"
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private lateinit var usbManager: UsbManager
    private var serialPort: UsbSerialPort? = null
    private var kline: HondaKline? = null

    private val isPolling = AtomicBoolean(false)
    private val isRecording = AtomicBoolean(false)
    private var isConnected = false
    private var activeTableId = 0x17
    private var logTrafficEnabled = true

    private var peakRpm = 0
    private var peakSpeed = 0
    private var peakTps = 0.0

    private var csvWriter: BufferedWriter? = null
    private var logStartTimeMs = 0L

    private val fuelMapTracker = FuelMapTracker()
    private var currentMapMode = FuelMapMode.INJ_AVG
    private val commLogLines = mutableListOf<String>()

    // Drawer & Navigation State
    private var isDrawerOpen = false
    private var drawerWidthPx = 0
    private var currentPageIndex = 0
    private lateinit var drawerScrim: View
    private lateinit var drawerPanel: ScrollView
    private val drawerItems = mutableListOf<Pair<LinearLayout, TextView>>()
    private val pageContainers = mutableListOf<LinearLayout>()

    // Top Header
    private lateinit var tvHeaderTitle: TextView
    private lateinit var tvHeaderSub: TextView
    private lateinit var tvConnBadge: TextView
    private lateinit var btnTableBadge: Button
    private lateinit var btnPowerToggle: Button
    private lateinit var btnLiveToggle: Button
    private lateinit var btnRecToggle: Button

    // Dashboard (Dasbor) Views
    private lateinit var rpmGauge: TachometerView
    private lateinit var tvDashTps: TextView
    private lateinit var barDashTps: MiniBarView
    private lateinit var tvDashSpeed: TextView
    private lateinit var tvDashStft: TextView
    private lateinit var barDashStft: MiniBarView
    private lateinit var tvDashLtft: TextView
    private lateinit var barDashLtft: MiniBarView
    private lateinit var tvDashEct: TextView
    private lateinit var tvDashBatt: TextView

    // Live Data Views
    private lateinit var tvLiveRpm: TextView
    private lateinit var tvLiveRate: TextView
    private lateinit var tvTps: TextView
    private lateinit var barTps: MiniBarView
    private lateinit var tvSpeed: TextView
    private lateinit var tvIgn: TextView
    private lateinit var tvInj: TextView
    private lateinit var tvEct: TextView
    private lateinit var tvIat: TextView
    private lateinit var tvBatt: TextView
    private lateinit var tvO2: TextView
    private lateinit var barO2: MiniBarView
    private lateinit var tvStft: TextView
    private lateinit var barStft: MiniBarView
    private lateinit var tvLtft: TextView
    private lateinit var barLtft: MiniBarView
    private lateinit var tvMap: TextView

    // Live Map Views
    private lateinit var tvMapLiveSummary: TextView
    private lateinit var fuelMapGridView: FuelMapGridView
    private val mapModeButtons = mutableListOf<Pair<FuelMapMode, Button>>()

    // Diagnostik / Info ECU / Tuning / Log / Settings
    private lateinit var tvDtcLog: TextView
    private lateinit var tvEcuInfo: TextView
    private lateinit var tvBinInfo: TextView
    private lateinit var tvBinHexPreview: TextView
    private lateinit var tvRawInspector: TextView
    private lateinit var tvCommLog: TextView
    private lateinit var tvSettingsInfo: TextView
    private var loadedBin: ByteArray? = null

    private val pageTitles = listOf(
        "แดชบอร์ด (Dasbor)",
        "ค่าสด (Live Data)",
        "ตารางฉีดสด (Live Map)",
        "อ่าน/ลบโค้ด (Diagnostik)",
        "ข้อมูลกล่อง (Info ECU)",
        "จูน & แฟลช (Tuning)",
        "Log การสื่อสาร",
        "ตั้งค่า (Pengaturan)"
    )

    private val pickBinLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri?.let { loadBinFile(it) }
        }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == actionUsbPermission) {
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                @Suppress("DEPRECATION")
                val device: UsbDevice? = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                if (granted && device != null) {
                    openDevice(device)
                } else {
                    setStatus("ไม่ได้รับสิทธิ์ USB", "#F87171", false)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.parseColor("#0A1118")
        window.navigationBarColor = Color.parseColor("#0A1118")

        drawerWidthPx = dp(275)
        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        buildUi()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isDrawerOpen) {
                    closeDrawer()
                } else if (currentPageIndex != 0) {
                    selectPage(0)
                } else {
                    finish()
                }
            }
        })

        val filter = IntentFilter(actionUsbPermission)
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun pillBg(fillHex: String, strokeHex: String? = null, radiusDp: Int = 12): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun gradBg(
        topHex: String,
        bottomHex: String,
        strokeHex: String? = null,
        radiusDp: Int = 14
    ): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor(topHex), Color.parseColor(bottomHex))
        ).apply {
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun styledBtn(
        text: String,
        topHex: String,
        bottomHex: String,
        strokeHex: String = "#1E2E3E",
        radiusDp: Int = 12,
        textSp: Float = 12f,
        textColorHex: String = "#FFFFFF",
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            this.text = text
            setTextColor(Color.parseColor(textColorHex))
            textSize = textSp
            setTypeface(null, Typeface.BOLD)
            isAllCaps = false
            stateListAnimator = null
            background = gradBg(topHex, bottomHex, strokeHex, radiusDp)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            minHeight = dp(38)
            minimumHeight = dp(38)
            setOnClickListener { onClick() }
        }
    }

    private fun buildUi() {
        val rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0A1118"))
        }

        // --- 1. Main Screen Container ---
        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Top App Bar (RevCore style: Hamburger + Title + Status Badge + Table + Power)
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg("#0F1822", "#1B2A38", 14)
            setPadding(dp(6), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        val btnMenu = styledBtn("☰", "#132230", "#0E1A26", "#23384B", 10, 17f, "#2DD4BF") {
            openDrawer()
        }
        topBar.addView(btnMenu, LinearLayout.LayoutParams(dp(42), dp(38)).apply { rightMargin = dp(8) })

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvHeaderTitle = TextView(this).apply {
            text = pageTitles[0]
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
        }
        tvHeaderSub = TextView(this).apply {
            text = "เสียบสาย FTDI OTG แล้วกดเชื่อมต่อ"
            setTextColor(Color.parseColor("#64748B"))
            textSize = 10.5f
        }
        titleCol.addView(tvHeaderTitle)
        titleCol.addView(tvHeaderSub)
        topBar.addView(titleCol)

        tvConnBadge = TextView(this).apply {
            text = "OFFLINE"
            setTextColor(Color.parseColor("#F87171"))
            textSize = 10f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            background = pillBg("#2A1215", "#7F1D1D", 10)
            setPadding(dp(7), dp(4), dp(7), dp(4))
        }
        topBar.addView(tvConnBadge, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(5) })

        btnTableBadge = styledBtn("0x17", "#162433", "#111C28", "#2B4157", 10, 10.5f, "#38BDF8") {
            toggleActiveTable()
        }
        topBar.addView(btnTableBadge, LinearLayout.LayoutParams(dp(46), dp(34)).apply { rightMargin = dp(5) })

        btnPowerToggle = styledBtn("⏻", "#113838", "#0B2929", "#2DD4BF", 10, 15f, "#2DD4BF") {
            if (isConnected) disconnectPort() else connectAndInit()
        }
        topBar.addView(btnPowerToggle, LinearLayout.LayoutParams(dp(38), dp(34)))
        mainCol.addView(topBar)

        // Content Scroll Host
        val contentScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val contentHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        pageContainers.clear()
        pageContainers.add(buildDashboardPage())   // 0
        pageContainers.add(buildLiveDataPage())    // 1
        pageContainers.add(buildLiveMapPage())     // 2
        pageContainers.add(buildDiagnostikPage())  // 3
        pageContainers.add(buildInfoEcuPage())     // 4
        pageContainers.add(buildTuningPage())      // 5
        pageContainers.add(buildCommLogPage())     // 6
        pageContainers.add(buildSettingsPage())    // 7

        pageContainers.forEach { contentHost.addView(it) }
        contentScroll.addView(contentHost)
        mainCol.addView(contentScroll)

        // Bottom Floating Control Dock
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pillBg("#0F1822", "#1B2A38", 14)
            setPadding(dp(5), dp(5), dp(5), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val dockLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(3), 0, dp(3), 0)
        }
        btnLiveToggle = styledBtn("▶ START LIVE", "#0D9488", "#0F766E", "#2DD4BF", 10, 11.5f) { toggleLivePolling() }
        btnRecToggle = styledBtn("● REC CSV", "#DC2626", "#991B1B", "#F87171", 10, 11.5f) { toggleRecording() }
        val btnResetPeak = styledBtn("↺ PEAK", "#1E293B", "#0F172A", "#334155", 10, 11.5f, "#CBD5E1") {
            peakRpm = 0; peakSpeed = 0; peakTps = 0.0
            rpmGauge.update(0, 0, 0)
        }
        dock.addView(btnLiveToggle, dockLp)
        dock.addView(btnRecToggle, dockLp)
        dock.addView(btnResetPeak, dockLp)
        mainCol.addView(dock)

        rootFrame.addView(mainCol)

        // --- 2. Drawer Scrim Overlay ---
        drawerScrim = View(this).apply {
            setBackgroundColor(Color.parseColor("#B3000000"))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { closeDrawer() }
        }
        rootFrame.addView(drawerScrim)

        // --- 3. RevCore-Style Slide-Out Drawer ---
        drawerPanel = buildDrawerPanel()
        rootFrame.addView(drawerPanel)

        selectPage(0)
        setContentView(rootFrame)
    }

    private fun buildDrawerPanel(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0D151E"))
            isVerticalScrollBarEnabled = false
            visibility = View.GONE
            translationX = -drawerWidthPx.toFloat()
            elevation = dp(16).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                drawerWidthPx,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.START
            )
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(22), dp(16), dp(20))
        }

        // Brand Header (RevCore Style)
        col.addView(TextView(this).apply {
            text = "K2SF Core"
            setTextColor(Color.parseColor("#2DD4BF"))
            textSize = 23f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = "v2.0 (Click 160 ECU Diagnostics & Tuning)"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(4), 0, dp(16))
        })

        // Divider
        col.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#1B2A38"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { bottomMargin = dp(12) }
        })

        val menuSpec = listOf(
            "▦" to "แดชบอร์ด (Dasbor)",
            "▶" to "ค่าสด (Live Data)",
            "⊞" to "ตารางฉีดสด (Live Map)",
            "▲" to "อ่าน/ลบโค้ด (Diagnostik)",
            "ⓘ" to "ข้อมูลกล่อง (Info ECU)",
            "⚒" to "จูน & แฟลช (Tuning)",
            ">_" to "Log การสื่อสาร",
            "⚙" to "ตั้งค่า (Pengaturan)"
        )

        drawerItems.clear()
        menuSpec.forEachIndexed { idx, (icon, label) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
                setOnClickListener {
                    selectPage(idx)
                    closeDrawer()
                }
            }
            val tvIcon = TextView(this).apply {
                text = icon
                textSize = 14f
                setTextColor(Color.parseColor("#94A3B8"))
                typeface = Typeface.MONOSPACE
                layoutParams = LinearLayout.LayoutParams(dp(28), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val tvLabel = TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(Color.parseColor("#CBD5E1"))
                typeface = Typeface.DEFAULT_BOLD
            }
            row.addView(tvIcon)
            row.addView(tvLabel)
            col.addView(row)
            drawerItems.add(row to tvLabel)
        }

        // Bottom Divider & Exit (Keluar)
        col.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#1B2A38"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { topMargin = dp(14); bottomMargin = dp(12) }
        })

        val exitRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener { finish() }
        }
        exitRow.addView(TextView(this).apply {
            text = "↪"
            textSize = 15f
            setTextColor(Color.parseColor("#F87171"))
            layoutParams = LinearLayout.LayoutParams(dp(28), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        exitRow.addView(TextView(this).apply {
            text = "ออกจากแอป (Keluar)"
            textSize = 14f
            setTextColor(Color.parseColor("#F87171"))
            typeface = Typeface.DEFAULT_BOLD
        })
        col.addView(exitRow)

        scroll.addView(col)
        return scroll
    }

    private fun openDrawer() {
        isDrawerOpen = true
        drawerScrim.visibility = View.VISIBLE
        drawerScrim.alpha = 0f
        drawerScrim.animate().alpha(1f).setDuration(180).start()
        drawerPanel.visibility = View.VISIBLE
        drawerPanel.animate().translationX(0f).setDuration(200).start()
    }

    private fun closeDrawer() {
        isDrawerOpen = false
        drawerScrim.animate().alpha(0f).setDuration(150).withEndAction {
            drawerScrim.visibility = View.GONE
        }.start()
        drawerPanel.animate().translationX(-drawerWidthPx.toFloat()).setDuration(180).withEndAction {
            drawerPanel.visibility = View.GONE
        }.start()
    }

    private fun selectPage(index: Int) {
        currentPageIndex = index
        tvHeaderTitle.text = pageTitles[index]
        pageContainers.forEachIndexed { i, v ->
            v.visibility = if (i == index) View.VISIBLE else View.GONE
        }
        drawerItems.forEachIndexed { i, (row, tvLabel) ->
            val tvIcon = row.getChildAt(0) as TextView
            if (i == index) {
                row.background = pillBg("#123D47", "#1F5B68", 12)
                tvLabel.setTextColor(Color.parseColor("#2DD4BF"))
                tvIcon.setTextColor(Color.parseColor("#2DD4BF"))
            } else {
                row.background = null
                tvLabel.setTextColor(Color.parseColor("#CBD5E1"))
                tvIcon.setTextColor(Color.parseColor("#64748B"))
            }
        }
        if (index == 2 && ::fuelMapGridView.isInitialized) {
            fuelMapGridView.invalidate()
        }
        if (index == 6 && ::tvCommLog.isInitialized) {
            refreshCommLogView()
        }
    }

    private fun toggleActiveTable() {
        activeTableId = if (activeTableId == 0x17) 0x11 else 0x17
        val label = if (activeTableId == 0x17) "0x17" else "0x11"
        btnTableBadge.text = label
        if (::tvSettingsInfo.isInitialized) refreshSettingsInfo()
    }

    // =========================================================================
    // Helper Cards
    // =========================================================================
    private fun makeTelemetryCard(
        label: String,
        initial: String,
        accentHex: String,
        barMode: Int = 0
    ): Triple<LinearLayout, TextView, MiniBarView?> {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pillBg("#111B27", "#1C2C3D", 14)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
        }
        val strip = View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor(accentHex))
                cornerRadii = floatArrayOf(
                    dp(14).toFloat(), dp(14).toFloat(), 0f, 0f,
                    0f, 0f, dp(14).toFloat(), dp(14).toFloat()
                )
            }
            layoutParams = LinearLayout.LayoutParams(dp(4), LinearLayout.LayoutParams.MATCH_PARENT)
        }
        outer.addView(strip)

        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), dp(9), dp(11), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        inner.addView(TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
        })
        val valView = TextView(this).apply {
            text = initial
            setTextColor(Color.parseColor(accentHex))
            textSize = 20.5f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(0, dp(2), 0, 0)
        }
        inner.addView(valView)

        val bar: MiniBarView? = if (barMode != 0) {
            MiniBarView(this, centered = (barMode == 2), defaultColor = Color.parseColor(accentHex)).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(6)
                ).apply { topMargin = dp(6) }
            }.also { inner.addView(it) }
        } else null

        outer.addView(inner)
        return Triple(outer, valView, bar)
    }

    private fun addRow(parent: LinearLayout, left: View, right: View) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(left)
            addView(right)
        }
        parent.addView(row)
    }

    // =========================================================================
    // Page 0: Dashboard (Dasbor)
    // =========================================================================
    private fun buildDashboardPage(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val gaugeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradBg("#111D2B", "#0C1520", "#1C3548", 16)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), dp(2), dp(4), dp(6)) }
        }
        rpmGauge = TachometerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(215)
            )
        }
        gaugeCard.addView(rpmGauge)
        layout.addView(gaugeCard)

        val (cTps, vTps, bTps) = makeTelemetryCard("TPS คันเร่ง", "0.0 %", "#38BDF8", barMode = 1)
        val (cSpd, vSpd, _) = makeTelemetryCard("SPEED ความเร็ว", "0 km/h", "#2DD4BF")
        tvDashTps = vTps; barDashTps = bTps!!; tvDashSpeed = vSpd
        addRow(layout, cTps, cSpd)

        val (cStft, vStft, bStft) = makeTelemetryCard("STFT ชดเชยสั้น", "+0.0 %", "#38BDF8", barMode = 2)
        val (cLtft, vLtft, bLtft) = makeTelemetryCard("LTFT ชดเชยยาว", "+0.0 %", "#FB923C", barMode = 2)
        tvDashStft = vStft; barDashStft = bStft!!; tvDashLtft = vLtft; barDashLtft = bLtft!!
        addRow(layout, cStft, cLtft)

        val (cEct, vEct, _) = makeTelemetryCard("ECT ความร้อนน้ำ", "0 °C", "#4ADE80")
        val (cBatt, vBatt, _) = makeTelemetryCard("BATTERY ไฟแบต", "0.0 V", "#FDE047")
        tvDashEct = vEct; tvDashBatt = vBatt
        addRow(layout, cEct, cBatt)

        // Quick Shortcut Row
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(2), dp(8), dp(2), dp(4))
        }
        val qlp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(3), 0, dp(3), 0)
        }
        quickRow.addView(styledBtn("⊞ ตารางฉีดสด", "#123D47", "#0D2B33", "#2DD4BF", 10, 11.5f, "#2DD4BF") {
            selectPage(2)
        }, qlp)
        quickRow.addView(styledBtn("ⓘ สแกน Info ECU", "#152538", "#0F1B29", "#38BDF8", 10, 11.5f, "#38BDF8") {
            selectPage(4)
        }, qlp)
        quickRow.addView(styledBtn(">_ ดู Log TX/RX", "#1E293B", "#0F172A", "#475569", 10, 11.5f, "#CBD5E1") {
            selectPage(6)
        }, qlp)
        layout.addView(quickRow)

        return layout
    }

    // =========================================================================
    // Page 1: Live Data (ค่าสดละเอียดครบทุกเซ็นเซอร์)
    // =========================================================================
    private fun buildLiveDataPage(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val (cRpm, vRpm, _) = makeTelemetryCard("RPM รอบเครื่อง", "0 RPM", "#2DD4BF")
        val (cRate, vRate, _) = makeTelemetryCard("POLL RATE", "0.0 Hz", "#94A3B8")
        tvLiveRpm = vRpm; tvLiveRate = vRate
        addRow(layout, cRpm, cRate)

        val (cTps, vTps, bTps) = makeTelemetryCard("TPS คันเร่ง", "0.0 %", "#38BDF8", barMode = 1)
        val (cSpd, vSpd, _) = makeTelemetryCard("SPEED ความเร็ว", "0 km/h", "#22D3EE")
        tvTps = vTps; barTps = bTps!!; tvSpeed = vSpd
        addRow(layout, cTps, cSpd)

        val (cIgn, vIgn, _) = makeTelemetryCard("IGN องศาไฟ", "0.0 °", "#FBBF24")
        val (cInj, vInj, _) = makeTelemetryCard("INJ เวลาฉีด", "0.00 ms", "#C084FC")
        tvIgn = vIgn; tvInj = vInj
        addRow(layout, cIgn, cInj)

        val (cStft, vStft, bStft) = makeTelemetryCard("STFT ชดเชยสั้น", "+0.0 %", "#38BDF8", barMode = 2)
        val (cLtft, vLtft, bLtft) = makeTelemetryCard("LTFT ชดเชยยาว", "+0.0 %", "#FB923C", barMode = 2)
        tvStft = vStft; barStft = bStft!!; tvLtft = vLtft; barLtft = bLtft!!
        addRow(layout, cStft, cLtft)

        val (cO2, vO2, bO2) = makeTelemetryCard("O2 SENSOR", "0.00 V", "#FB7185", barMode = 1)
        val (cBatt, vBatt, _) = makeTelemetryCard("BATTERY ไฟแบต", "0.0 V", "#FDE047")
        tvO2 = vO2; barO2 = bO2!!; tvBatt = vBatt
        addRow(layout, cO2, cBatt)

        val (cEct, vEct, _) = makeTelemetryCard("ECT ความร้อนน้ำ", "0 °C", "#4ADE80")
        val (cIat, vIat, _) = makeTelemetryCard("IAT อากาศเข้า", "0 °C", "#2DD4BF")
        tvEct = vEct; tvIat = vIat
        addRow(layout, cEct, cIat)

        val (cMap, vMap, _) = makeTelemetryCard("MAP แรงดูดไอดี", "0 kPa", "#60A5FA")
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
        }
        tvMap = vMap
        addRow(layout, cMap, spacer)

        return layout
    }

    // =========================================================================
    // Page 2: Live Fuel Injection Map (20x13 Heatmap)
    // =========================================================================
    private fun buildLiveMapPage(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        tvMapLiveSummary = TextView(this).apply {
            text = "RPM: 0 | TPS: 0.0% | INJ: 0.00 ms | เก็บแล้ว: 0 จุด"
            setTextColor(Color.parseColor("#2DD4BF"))
            background = pillBg("#111B27", "#1F5B68", 12)
            textSize = 11.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(2), dp(2), dp(2), dp(6)) }
        }
        layout.addView(tvMapLiveSummary)

        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }
        val modeLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(2), 0, dp(2), 0)
        }
        mapModeButtons.clear()
        FuelMapMode.values().forEach { mode ->
            val btn = styledBtn(mode.shortLabel, "#111B27", "#0C1520", "#1C2C3D", 8, 10f, "#94A3B8") {
                selectMapMode(mode)
            }
            mapModeButtons.add(mode to btn)
            modeRow.addView(btn, modeLp)
        }
        layout.addView(modeRow)
        selectMapMode(FuelMapMode.INJ_AVG)

        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }
        val actLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(3), 0, dp(3), 0)
        }
        actRow.addView(styledBtn("💾 บันทึกตาราง CSV", "#0D9488", "#0F766E", "#2DD4BF", 10, 11.5f) {
            saveFuelMapCsv()
        }, actLp)
        actRow.addView(styledBtn("🗑 ล้างตาราง", "#334155", "#1E293B", "#475569", 10, 11.5f) {
            fuelMapTracker.clear()
            fuelMapGridView.invalidate()
            tvMapLiveSummary.text = "ล้างตารางแล้ว • พร้อมเก็บค่าใหม่ (เริ่มเก็บที่รอบ ≥ 400 RPM)"
        }, actLp)
        layout.addView(actRow)

        layout.addView(TextView(this).apply {
            text = "แกนตั้ง = RPM (1,000–10,500)  |  แกนนอน = TPS (%)  •  เลื่อนซ้าย-ขวาได้"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 10.5f
            setPadding(dp(4), 0, dp(4), dp(4))
        })

        fuelMapGridView = FuelMapGridView(this, fuelMapTracker)
        val hScroll = HorizontalScrollView(this).apply {
            background = pillBg("#0B111B", "#1B2A38", 10)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            addView(fuelMapGridView)
        }
        layout.addView(hScroll)
        return layout
    }

    private fun selectMapMode(mode: FuelMapMode) {
        currentMapMode = mode
        if (::fuelMapGridView.isInitialized) {
            fuelMapGridView.mode = mode
            fuelMapGridView.invalidate()
        }
        mapModeButtons.forEach { (m, btn) ->
            if (m == mode) {
                btn.background = pillBg("#123D47", "#2DD4BF", 8)
                btn.setTextColor(Color.parseColor("#2DD4BF"))
            } else {
                btn.background = pillBg("#111B27", "#1C2C3D", 8)
                btn.setTextColor(Color.parseColor("#94A3B8"))
            }
        }
    }

    // =========================================================================
    // Page 3: Diagnostik (DTC)
    // =========================================================================
    private fun buildDiagnostikPage(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(8))
        }
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(4), 0, dp(4), 0)
        }
        btnRow.addView(styledBtn("อ่านโค้ด DTC", "#123D47", "#0D2B33", "#2DD4BF", 10, 12f, "#2DD4BF") {
            runReadDtc()
        }, lp)
        btnRow.addView(styledBtn("ลบโค้ด / รีเซ็ต ECM", "#7F1D1D", "#450A0A", "#F87171", 10, 12f, "#FECACA") {
            runClearDtc()
        }, lp)
        layout.addView(btnRow)

        tvDtcLog = TextView(this).apply {
            text = "กด 'อ่านโค้ด DTC' เพื่อตรวจเช็กโค้ดไฟโชว์ปัจจุบันและประวัติที่ค้างในกล่อง K2SF-T01"
            setTextColor(Color.parseColor("#E2E8F0"))
            background = pillBg("#111B27", "#1C2C3D", 12)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        layout.addView(tvDtcLog)
        return layout
    }

    // =========================================================================
    // Page 4: Info ECU
    // =========================================================================
    private fun buildInfoEcuPage(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        layout.addView(styledBtn("🔍 สแกนข้อมูลกล่อง & ตารางทั้งหมด (Read-Only)", "#123D47", "#0D2B33", "#2DD4BF", 10, 12f, "#2DD4BF") {
            runProbeEcu()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(2), dp(2), dp(2), dp(8)) }
        })

        tvEcuInfo = TextView(this).apply {
            text = """
                รุ่นรถเป้าหมาย: Honda Click 160 (30400-K2SF-T01)
                โปรโตคอล: K-Line Fast Init (70ms LOW / 120ms HIGH, 10400 bps)
                ขนาด ROM: 256 KB (262,144 ไบต์)
                
                กดปุ่มด้านบนขณะเสียบสายและเปิดกุญแจ ON เพื่อสแกนดูว่ากล่องตอบกลับตารางใดบ้าง (0x00, 0x10, 0x11, 0x17, 0x20, 0x21)
            """.trimIndent()
            setTextColor(Color.parseColor("#E2E8F0"))
            background = pillBg("#111B27", "#1C2C3D", 12)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        layout.addView(tvEcuInfo)
        return layout
    }

    // =========================================================================
    // Page 5: Tuning / Flash .BIN (Safe Preview)
    // =========================================================================
    private fun buildTuningPage(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        layout.addView(styledBtn("📂 เลือกไฟล์ .bin (256 KB Click 160)", "#123D47", "#0D2B33", "#2DD4BF", 10, 12f, "#2DD4BF") {
            pickBinLauncher.launch(arrayOf("*/*"))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(2), dp(2), dp(2), dp(8)) }
        })

        tvBinInfo = TextView(this).apply {
            text = "ยังไม่ได้เลือกไฟล์ .bin\n\nสถานะความปลอดภัย: โหมดตรวจสอบไฟล์ (Read-Only)\n• ตรวจขนาด 262,144 ไบต์ + ผลรวมไบต์เบื้องต้น\n• ฟังก์ชันจูนตารางน้ำมัน/ไฟ/ปลดรอบ + แก้ Checksum และอัดลงกล่อง จะเปิดใช้งานหลังใส่ Address จาก .xdf และ Serial Log ที่ยืนยันแล้วเท่านั้น"
            setTextColor(Color.parseColor("#E2E8F0"))
            background = pillBg("#111B27", "#1C2C3D", 12)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        layout.addView(tvBinInfo)

        // Quick Hex Inspector buttons for K2SF-T01 zones
        val inspectRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val ilp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(2), 0, dp(2), 0)
        }
        inspectRow.addView(styledBtn("0x030000", "#1E293B", "#0F172A", "#334155", 8, 11f, "#38BDF8") {
            inspectBinRange(0x030000, 64)
        }, ilp)
        inspectRow.addView(styledBtn("0x039190", "#1E293B", "#0F172A", "#334155", 8, 11f, "#38BDF8") {
            inspectBinRange(0x039190, 64)
        }, ilp)
        inspectRow.addView(styledBtn("ท้ายไฟล์", "#1E293B", "#0F172A", "#334155", 8, 11f, "#FBBF24") {
            inspectBinRange(HondaKline.EXPECTED_BIN_SIZE - 64, 64)
        }, ilp)
        layout.addView(inspectRow)

        tvBinHexPreview = TextView(this).apply {
            text = "เลือกไฟล์ .bin แล้วกดปุ่มช่วง Address ด้านบนเพื่อส่องข้อมูล Hex"
            setTextColor(Color.parseColor("#4ADE80"))
            background = pillBg("#0B111B", "#1B2A38", 12)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        layout.addView(tvBinHexPreview)

        return layout
    }

    // =========================================================================
    // Page 6: Log Komunikasi (TX/RX + Raw Byte Inspector)
    // =========================================================================
    private fun buildCommLogPage(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(8))
        }
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(3), 0, dp(3), 0)
        }
        actRow.addView(styledBtn("💾 เซฟ Log .txt", "#0D9488", "#0F766E", "#2DD4BF", 10, 11.5f) {
            saveCommLogTxt()
        }, lp)
        actRow.addView(styledBtn("🗑 ล้าง Log", "#334155", "#1E293B", "#475569", 10, 11.5f) {
            synchronized(commLogLines) { commLogLines.clear() }
            refreshCommLogView()
        }, lp)
        layout.addView(actRow)

        layout.addView(TextView(this).apply {
            text = "LIVE RAW BYTE INSPECTOR (ใช้คาลิเบรตตำแหน่งไบต์ K2SF-T01)"
            setTextColor(Color.parseColor("#2DD4BF"))
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(4), dp(2), dp(4), dp(4))
        })

        tvRawInspector = TextView(this).apply {
            text = "กด ▶ START LIVE เพื่อดูตำแหน่งไบต์สดของ Table 0x17 / 0x11 และ Table 0x20"
            setTextColor(Color.parseColor("#4ADE80"))
            background = pillBg("#0F1822", "#1C2C3D", 12)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        layout.addView(tvRawInspector)

        layout.addView(TextView(this).apply {
            text = "TX / RX COMMUNICATION LOG (ล่าสุด 120 บรรทัด)"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(4), dp(12), dp(4), dp(4))
        })

        tvCommLog = TextView(this).apply {
            text = "รอรับ-ส่งข้อมูลผ่านสาย FTDI..."
            setTextColor(Color.parseColor("#CBD5E1"))
            background = pillBg("#0B111B", "#1B2A38", 12)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        layout.addView(tvCommLog)
        return layout
    }

    // =========================================================================
    // Page 7: Settings (Pengaturan)
    // =========================================================================
    private fun buildSettingsPage(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        tvSettingsInfo = TextView(this).apply {
            setTextColor(Color.parseColor("#E2E8F0"))
            background = pillBg("#111B27", "#1C2C3D", 12)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        layout.addView(tvSettingsInfo)

        val btnLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }

        layout.addView(styledBtn("สลับตารางหลัก (0x17 <-> 0x11)", "#123D47", "#0D2B33", "#2DD4BF", 10, 12f, "#2DD4BF") {
            toggleActiveTable()
        }, btnLp)

        layout.addView(styledBtn("สลับไฟเตือน Shift Light (9,000 / 9,400 / 9,800 RPM)", "#1E293B", "#0F172A", "#38BDF8", 10, 12f, "#38BDF8") {
            rpmGauge.shiftLightRpm = when (rpmGauge.shiftLightRpm) {
                9000 -> 9400
                9400 -> 9800
                else -> 9000
            }
            rpmGauge.invalidate()
            refreshSettingsInfo()
        }, btnLp)

        layout.addView(styledBtn("เปิด/ปิด เก็บ Log TX-RX อัตโนมัติ", "#1E293B", "#0F172A", "#475569", 10, 12f, "#E2E8F0") {
            logTrafficEnabled = !logTrafficEnabled
            refreshSettingsInfo()
        }, btnLp)

        refreshSettingsInfo()
        return layout
    }

    private fun refreshSettingsInfo() {
        tvSettingsInfo.text = """
            การตั้งค่าปัจจุบัน (K2SF Core v2.0)
            • ตารางอ่านค่าหลัก: Table ${if (activeTableId == 0x17) "0x17" else "0x11"}
            • ตาราง O2 / Trim: Table 0x20 (อ่านอัตโนมัติ)
            • รอบไฟเตือน Shift Light: ${rpmGauge.shiftLightRpm} RPM
            • บันทึก Log TX/RX: ${if (logTrafficEnabled) "เปิดใช้งาน" else "ปิด"}
            • โฟลเดอร์เก็บไฟล์: Downloads/K2SF_Monitor
        """.trimIndent()
    }

    // =========================================================================
    // USB & K-Line Logic
    // =========================================================================
    private fun connectAndInit() {
        stopLivePolling()
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
        if (drivers.isEmpty()) {
            setStatus("ไม่พบสาย FTDI / USB Serial", "#F87171", false)
            return
        }
        val device = drivers[0].device
        if (!usbManager.hasPermission(device)) {
            val permIntent = Intent(actionUsbPermission).apply { setPackage(packageName) }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            usbManager.requestPermission(device, PendingIntent.getBroadcast(this, 0, permIntent, flags))
            setStatus("กำลังขอสิทธิ์ USB...", "#FBBF24", false)
            return
        }
        openDevice(device)
    }

    private fun disconnectPort() {
        stopLivePolling()
        try {
            serialPort?.close()
        } catch (_: Exception) {
        }
        serialPort = null
        kline = null
        setStatus("ตัดการเชื่อมต่อแล้ว", "#94A3B8", false)
    }

    private fun openDevice(device: UsbDevice) {
        val driver = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
            .firstOrNull { it.device.deviceId == device.deviceId } ?: return
        val conn = usbManager.openDevice(driver.device) ?: run {
            setStatus("เปิดพอร์ต USB ไม่สำเร็จ", "#F87171", false)
            return
        }
        try {
            serialPort?.close()
            val port = driver.ports[0]
            port.open(conn)
            serialPort = port
            kline = HondaKline(port).apply {
                onTraffic = { line ->
                    if (logTrafficEnabled) addCommLog(line)
                }
            }
            setStatus("กำลังปลุกกล่อง K-Line...", "#FBBF24", false)

            ioExecutor.execute {
                try {
                    val ok = kline?.fastInit { appendDtcLog(it) } ?: false
                    if (ok) {
                        setStatus("เชื่อมต่อ ECU สำเร็จ • พร้อมใช้งาน", "#2DD4BF", true)
                    } else {
                        setStatus("เปิดพอร์ตแล้ว • กล่องไม่ตอบกลับ (เช็กกุญแจ ON)", "#FBBF24", true)
                    }
                } catch (e: Exception) {
                    setStatus("Init Error: ${e.message}", "#F87171", false)
                }
            }
        } catch (e: Exception) {
            setStatus("Open Error: ${e.message}", "#F87171", false)
        }
    }

    private fun toggleLivePolling() {
        if (isPolling.get()) {
            stopLivePolling()
            return
        }
        val k = kline ?: run {
            setStatus("กรุณากดปุ่ม ⏻ มุมขวาบนเพื่อเชื่อมต่อก่อน", "#F87171", false)
            return
        }
        isPolling.set(true)
        btnLiveToggle.text = "■ STOP LIVE"
        btnLiveToggle.background = gradBg("#EF4444", "#B91C1C", "#FCA5A5", 10)

        ioExecutor.execute {
            var frames = 0
            var rateStart = System.currentTimeMillis()
            var currentHz = 0.0

            while (isPolling.get()) {
                try {
                    val data = k.pollSensors(activeTableId)
                    if (data != null) {
                        frames++
                        val now = System.currentTimeMillis()
                        if (now - rateStart >= 1000L) {
                            currentHz = frames * 1000.0 / (now - rateStart)
                            frames = 0
                            rateStart = now
                        }
                        fuelMapTracker.record(data)
                        if (isRecording.get()) writeCsvRow(data)
                        updateDashboard(data, currentHz)
                    }
                    Thread.sleep(15)
                } catch (e: Exception) {
                    appendDtcLog("Poll Error: ${e.message}")
                    Thread.sleep(200)
                }
            }
        }
    }

    private fun stopLivePolling() {
        isPolling.set(false)
        stopRecording()
        runOnUiThread {
            btnLiveToggle.text = "▶ START LIVE"
            btnLiveToggle.background = gradBg("#0D9488", "#0F766E", "#2DD4BF", 10)
        }
    }

    private fun updateDashboard(d: SensorData, hz: Double) {
        peakRpm = max(peakRpm, d.rpm)
        peakSpeed = max(peakSpeed, d.speedKmh)
        peakTps = max(peakTps, d.tpsPercent)

        runOnUiThread {
            val tpsTxt = String.format(Locale.US, "%.1f %%", d.tpsPercent)
            val spdTxt = "${d.speedKmh} km/h"
            val stftTxt = String.format(Locale.US, "%+.1f %%", d.stftPercent)
            val ltftTxt = String.format(Locale.US, "%+.1f %%", d.ltftPercent)
            val ectTxt = "${d.ectC} °C"
            val battTxt = String.format(Locale.US, "%.1f V", d.batteryV)

            val ectColor = Color.parseColor(if (d.ectC >= 100) "#F87171" else "#4ADE80")
            val battColor = Color.parseColor(if (d.batteryV < 12.2) "#F87171" else "#FDE047")
            val stftColor = Color.parseColor(if (abs(d.stftPercent) >= 10.0) "#F87171" else "#38BDF8")
            val ltftColor = Color.parseColor(if (abs(d.ltftPercent) >= 10.0) "#F87171" else "#FB923C")
            val o2Color = when {
                d.o2Volt < 0.45 -> Color.parseColor("#FB923C")
                d.o2Volt <= 0.85 -> Color.parseColor("#4ADE80")
                else -> Color.parseColor("#38BDF8")
            }

            // Dashboard Page
            rpmGauge.update(d.rpm, peakRpm, peakSpeed)
            tvDashTps.text = tpsTxt
            barDashTps.setProgress((d.tpsPercent / 100.0).toFloat(), Color.parseColor("#38BDF8"))
            tvDashSpeed.text = spdTxt
            tvDashStft.text = stftTxt; tvDashStft.setTextColor(stftColor)
            barDashStft.setProgress((d.stftPercent / 25.0).toFloat(), stftColor)
            tvDashLtft.text = ltftTxt; tvDashLtft.setTextColor(ltftColor)
            barDashLtft.setProgress((d.ltftPercent / 25.0).toFloat(), ltftColor)
            tvDashEct.text = ectTxt; tvDashEct.setTextColor(ectColor)
            tvDashBatt.text = battTxt; tvDashBatt.setTextColor(battColor)

            // Live Data Page
            tvLiveRpm.text = "${d.rpm} RPM"
            tvLiveRate.text = String.format(Locale.US, "%.1f Hz", hz)
            tvTps.text = tpsTxt
            barTps.setProgress((d.tpsPercent / 100.0).toFloat(), Color.parseColor("#38BDF8"))
            tvSpeed.text = spdTxt
            tvIgn.text = String.format(Locale.US, "%.1f °", d.ignAdvDeg)
            tvInj.text = String.format(Locale.US, "%.2f ms", d.injectorMs)
            tvStft.text = stftTxt; tvStft.setTextColor(stftColor)
            barStft.setProgress((d.stftPercent / 25.0).toFloat(), stftColor)
            tvLtft.text = ltftTxt; tvLtft.setTextColor(ltftColor)
            barLtft.setProgress((d.ltftPercent / 25.0).toFloat(), ltftColor)
            tvO2.text = String.format(Locale.US, "%.2f V", d.o2Volt); tvO2.setTextColor(o2Color)
            barO2.setProgress((d.o2Volt / 1.0).toFloat(), o2Color)
            tvBatt.text = battTxt; tvBatt.setTextColor(battColor)
            tvEct.text = ectTxt; tvEct.setTextColor(ectColor)
            tvIat.text = "${d.iatC} °C"
            tvMap.text = "${d.mapKpa} kPa"

            // Live Map Page
            tvMapLiveSummary.text = String.format(
                Locale.US,
                "RPM: %d | TPS: %.1f%% | INJ: %.2f ms | เก็บแล้ว: %d จุด",
                d.rpm, d.tpsPercent, d.injectorMs, fuelMapTracker.getTotalSamples()
            )
            if (currentPageIndex == 2) {
                fuelMapGridView.invalidate()
            }

            // Raw Inspector & Comm Log
            if (currentPageIndex == 6) {
                val mainHex = HondaKline.formatIndexedBytes(d.rawPayload)
                val t20Hex = HondaKline.formatIndexedBytes(d.rawTable20)
                tvRawInspector.text = String.format(
                    Locale.US,
                    "=== TABLE 0x%02X ===\n%s\n\n=== TABLE 0x20 (O2/STFT/LTFT) ===\n%s",
                    activeTableId, mainHex, t20Hex
                )
                refreshCommLogView()
            }
        }
    }

    // =========================================================================
    // File Exports (CSV / TXT)
    // =========================================================================
    private fun saveTextToDownloads(fileName: String, content: String, mimeType: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/K2SF_Monitor")
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("สร้างไฟล์ไม่ได้")
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
            }
        } else {
            val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "K2SF_Monitor")
            dir.mkdirs()
            File(dir, fileName).writeText(content, Charsets.UTF_8)
        }
    }

    private fun saveFuelMapCsv() {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "K2SF_FuelMap_$stamp.csv"
        try {
            saveTextToDownloads(fileName, fuelMapTracker.exportCsv(), "text/csv")
            setStatus("บันทึกตาราง: $fileName แล้ว", "#2DD4BF", isConnected)
            tvMapLiveSummary.text = "บันทึกสำเร็จ -> Downloads/K2SF_Monitor/$fileName"
        } catch (e: Exception) {
            setStatus("บันทึกตารางไม่สำเร็จ: ${e.message}", "#F87171", isConnected)
        }
    }

    private fun saveCommLogTxt() {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "K2SF_CommLog_$stamp.txt"
        val body = synchronized(commLogLines) {
            "=== RAW INSPECTOR ===\n${tvRawInspector.text}\n\n=== TX / RX LOG ===\n" +
                commLogLines.joinToString("\n")
        }
        try {
            saveTextToDownloads(fileName, body, "text/plain")
            setStatus("บันทึก Log: $fileName แล้ว", "#2DD4BF", isConnected)
        } catch (e: Exception) {
            setStatus("บันทึก Log ไม่สำเร็จ: ${e.message}", "#F87171", isConnected)
        }
    }

    private fun toggleRecording() {
        if (isRecording.get()) stopRecording() else startRecording()
    }

    private fun startRecording() {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "K2SF_Log_$stamp.csv"
        try {
            val writer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/K2SF_Monitor")
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("สร้างไฟล์ CSV ไม่ได้")
                BufferedWriter(OutputStreamWriter(contentResolver.openOutputStream(uri)!!))
            } else {
                val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "K2SF_Monitor")
                dir.mkdirs()
                BufferedWriter(FileWriter(File(dir, fileName)))
            }
            writer.write("Time_ms,RPM,TPS_Pct,Speed_kmh,IgnAdv_Deg,Inj_ms,ECT_C,IAT_C,Batt_V,O2_V,STFT_Pct,LTFT_Pct,MAP_kPa\n")
            writer.flush()
            csvWriter = writer
            logStartTimeMs = System.currentTimeMillis()
            isRecording.set(true)

            btnRecToggle.text = "■ STOP REC"
            btnRecToggle.background = gradBg("#F59E0B", "#D97706", "#FCD34D", 10)
            setStatus("กำลังบันทึก CSV: $fileName", "#FBBF24", isConnected)
        } catch (e: Exception) {
            setStatus("เปิดไฟล์ Log ไม่สำเร็จ: ${e.message}", "#F87171", isConnected)
        }
    }

    private fun writeCsvRow(d: SensorData) {
        try {
            val t = System.currentTimeMillis() - logStartTimeMs
            val line = String.format(
                Locale.US,
                "%d,%d,%.1f,%d,%.1f,%.2f,%d,%d,%.1f,%.2f,%.1f,%.1f,%d\n",
                t, d.rpm, d.tpsPercent, d.speedKmh, d.ignAdvDeg, d.injectorMs,
                d.ectC, d.iatC, d.batteryV, d.o2Volt, d.stftPercent, d.ltftPercent, d.mapKpa
            )
            csvWriter?.write(line)
        } catch (_: Exception) {
        }
    }

    private fun stopRecording() {
        if (!isRecording.getAndSet(false)) return
        try {
            csvWriter?.flush()
            csvWriter?.close()
        } catch (_: Exception) {
        }
        csvWriter = null
        runOnUiThread {
            btnRecToggle.text = "● REC CSV"
            btnRecToggle.background = gradBg("#DC2626", "#991B1B", "#F87171", 10)
            setStatus("บันทึก CSV ลง Downloads/K2SF_Monitor แล้ว", "#2DD4BF", isConnected)
        }
    }

    // =========================================================================
    // ECU Actions (DTC / Probe Info / BIN Inspect)
    // =========================================================================
    private fun runReadDtc() {
        stopLivePolling()
        val k = kline ?: run {
            appendDtcLog("ยังไม่ได้เชื่อมต่อสาย FTDI")
            return
        }
        ioExecutor.execute {
            try {
                val (codes, raw) = k.readDtcs()
                appendDtcLog("--- อ่านโค้ด DTC ---")
                appendDtcLog(raw.trim())
                if (codes.isEmpty()) appendDtcLog("ไม่พบโค้ดไฟโชว์ค้างในระบบ")
                else codes.forEach { appendDtcLog("พบโค้ด: $it") }
            } catch (e: Exception) {
                appendDtcLog("Read DTC Error: ${e.message}")
            }
        }
    }

    private fun runClearDtc() {
        stopLivePolling()
        val k = kline ?: run {
            appendDtcLog("ยังไม่ได้เชื่อมต่อสาย FTDI")
            return
        }
        ioExecutor.execute {
            try {
                val resp = k.clearDtcAndResetEcm()
                appendDtcLog("ส่งคำสั่งลบโค้ด/รีเซ็ต ECM -> RX: ${HondaKline.toHex(resp)}")
            } catch (e: Exception) {
                appendDtcLog("Clear DTC Error: ${e.message}")
            }
        }
    }

    private fun runProbeEcu() {
        stopLivePolling()
        val k = kline ?: run {
            tvEcuInfo.text = "ยังไม่ได้เชื่อมต่อสาย FTDI กรุณากดปุ่ม ⏻ มุมขวาบนก่อน"
            return
        }
        tvEcuInfo.text = "กำลังสแกนตารางข้อมูลกล่อง K2SF-T01..."
        ioExecutor.execute {
            try {
                val report = k.probeEcuTables()
                runOnUiThread { tvEcuInfo.text = report }
            } catch (e: Exception) {
                runOnUiThread { tvEcuInfo.text = "Probe Error: ${e.message}" }
            }
        }
    }

    private fun loadBinFile(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            loadedBin = bytes
            val okSize = bytes.size == HondaKline.EXPECTED_BIN_SIZE
            var sum32 = 0L
            for (b in bytes) sum32 += (b.toInt() and 0xFF)
            val headHex = HondaKline.toHex(bytes.copyOfRange(0, minOf(16, bytes.size)))
            val tailHex = if (bytes.size >= 16) HondaKline.toHex(bytes.copyOfRange(bytes.size - 16, bytes.size)) else ""
            tvBinInfo.text = """
                ขนาดไฟล์: ${bytes.size} ไบต์ (${if (okSize) "ผ่าน 256 KB" else "ขนาดไม่ตรง!"})
                Byte Sum (32-bit): 0x${"%08X".format(sum32 and 0xFFFFFFFFL)}
                
                Header 16 ไบต์แรก:
                $headHex
                
                16 ไบต์ท้ายสุด:
                $tailHex
            """.trimIndent()
            inspectBinRange(0x030000, 64)
        } catch (e: Exception) {
            tvBinInfo.text = "อ่านไฟล์ไม่สำเร็จ: ${e.message}"
        }
    }

    private fun inspectBinRange(startOffset: Int, length: Int) {
        val bytes = loadedBin ?: run {
            tvBinHexPreview.text = "กรุณากดเลือกไฟล์ .bin ด้านบนก่อน"
            return
        }
        if (startOffset < 0 || startOffset >= bytes.size) {
            tvBinHexPreview.text = "ตำแหน่ง Offset เกินขนาดไฟล์"
            return
        }
        val end = min(startOffset + length, bytes.size)
        val sb = StringBuilder()
        sb.append(String.format(Locale.US, "=== HEX @ 0x%06X .. 0x%06X ===\n", startOffset, end - 1))
        var addr = startOffset
        while (addr < end) {
            sb.append(String.format(Locale.US, "%06X: ", addr))
            for (i in 0 until 8) {
                if (addr + i < end) {
                    sb.append(String.format(Locale.US, "%02X ", bytes[addr + i].toInt() and 0xFF))
                }
            }
            sb.append("\n")
            addr += 8
        }
        tvBinHexPreview.text = sb.toString()
    }

    private fun addCommLog(line: String) {
        synchronized(commLogLines) {
            commLogLines.add(line)
            if (commLogLines.size > 120) {
                commLogLines.removeAt(0)
            }
        }
    }

    private fun refreshCommLogView() {
        val text = synchronized(commLogLines) {
            if (commLogLines.isEmpty()) "ยังไม่มีข้อมูลสื่อสาร..." else commLogLines.joinToString("\n")
        }
        tvCommLog.text = text
    }

    private fun setStatus(msg: String, colorHex: String, connected: Boolean) {
        isConnected = connected
        runOnUiThread {
            tvHeaderSub.text = msg
            tvHeaderSub.setTextColor(Color.parseColor(colorHex))
            if (connected) {
                tvConnBadge.text = "ONLINE"
                tvConnBadge.setTextColor(Color.parseColor("#2DD4BF"))
                tvConnBadge.background = pillBg("#0D2F2E", "#2DD4BF", 10)
                btnPowerToggle.background = pillBg("#143B3A", "#2DD4BF", 10)
                btnPowerToggle.setTextColor(Color.parseColor("#2DD4BF"))
            } else {
                tvConnBadge.text = "OFFLINE"
                tvConnBadge.setTextColor(Color.parseColor("#F87171"))
                tvConnBadge.background = pillBg("#2A1215", "#7F1D1D", 10)
                btnPowerToggle.background = pillBg("#111B27", "#334155", 10)
                btnPowerToggle.setTextColor(Color.parseColor("#94A3B8"))
            }
        }
    }

    private fun appendDtcLog(msg: String) {
        runOnUiThread {
            tvDtcLog.append("\n$msg")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopLivePolling()
        try {
            unregisterReceiver(usbReceiver)
            serialPort?.close()
        } catch (_: Exception) {
        }
        ioExecutor.shutdownNow()
    }
}

// =========================================================================
// ตารางเก็บค่าเวลาฉีดน้ำมันแบบเรียลไทม์ (20 RPM x 13 TPS)
// =========================================================================

enum class FuelMapMode(val shortLabel: String) {
    INJ_AVG("INJ AVG"),
    INJ_MAX("INJ MAX"),
    O2_AVG("O2 (V)"),
    TRIM_AVG("TRIM %"),
    HITS("HITS")
}

class FuelMapCell {
    var hits: Int = 0
    var injSum: Double = 0.0
    var injMax: Double = 0.0
    var o2Sum: Double = 0.0
    var trimSum: Double = 0.0
    var ignSum: Double = 0.0

    fun injAvg(): Double = if (hits > 0) injSum / hits else 0.0
    fun o2Avg(): Double = if (hits > 0) o2Sum / hits else 0.0
    fun trimAvg(): Double = if (hits > 0) trimSum / hits else 0.0
    fun ignAvg(): Double = if (hits > 0) ignSum / hits else 0.0

    fun reset() {
        hits = 0; injSum = 0.0; injMax = 0.0; o2Sum = 0.0; trimSum = 0.0; ignSum = 0.0
    }
}

class FuelMapTracker {
    val rpmAxis = intArrayOf(
        1000, 1500, 2000, 2500, 3000, 3500, 4000, 4500, 5000, 5500,
        6000, 6500, 7000, 7500, 8000, 8500, 9000, 9500, 10000, 10500
    )
    val tpsAxis = intArrayOf(0, 2, 5, 10, 15, 20, 30, 40, 50, 60, 70, 80, 100)

    val grid = Array(rpmAxis.size) { Array(tpsAxis.size) { FuelMapCell() } }
    var activeRow = -1
    var activeCol = -1
    private var totalSamples = 0

    private fun findNearest(value: Double, axis: IntArray): Int {
        var bestIdx = 0
        var bestDiff = abs(value - axis[0])
        for (i in 1 until axis.size) {
            val diff = abs(value - axis[i])
            if (diff < bestDiff) {
                bestDiff = diff
                bestIdx = i
            }
        }
        return bestIdx
    }

    @Synchronized
    fun record(d: SensorData) {
        val r = findNearest(d.rpm.toDouble(), rpmAxis)
        val c = findNearest(d.tpsPercent, tpsAxis)
        activeRow = r
        activeCol = c

        if (d.rpm >= 400) {
            val cell = grid[r][c]
            cell.hits++
            cell.injSum += d.injectorMs
            if (d.injectorMs > cell.injMax) cell.injMax = d.injectorMs
            cell.o2Sum += d.o2Volt
            cell.trimSum += (d.stftPercent + d.ltftPercent)
            cell.ignSum += d.ignAdvDeg
            totalSamples++
        }
    }

    @Synchronized
    fun getTotalSamples(): Int = totalSamples

    @Synchronized
    fun clear() {
        for (r in grid.indices) {
            for (c in grid[r].indices) grid[r][c].reset()
        }
        activeRow = -1; activeCol = -1; totalSamples = 0
    }

    @Synchronized
    fun exportCsv(): String {
        val sb = StringBuilder()
        fun writeSection(title: String, formatter: (FuelMapCell) -> String) {
            sb.append(title).append("\n")
            sb.append("RPM\\TPS%")
            tpsAxis.forEach { sb.append(",").append(it).append("%") }
            sb.append("\n")
            for (r in rpmAxis.indices) {
                sb.append(rpmAxis[r])
                for (c in tpsAxis.indices) {
                    val cell = grid[r][c]
                    sb.append(",").append(if (cell.hits > 0) formatter(cell) else "")
                }
                sb.append("\n")
            }
            sb.append("\n")
        }
        writeSection("=== 1. INJECTOR TIME AVG (ms) ===") { String.format(Locale.US, "%.2f", it.injAvg()) }
        writeSection("=== 2. INJECTOR TIME MAX (ms) ===") { String.format(Locale.US, "%.2f", it.injMax) }
        writeSection("=== 3. O2 SENSOR AVG (V) ===") { String.format(Locale.US, "%.2f", it.o2Avg()) }
        writeSection("=== 4. TOTAL FUEL TRIM STFT+LTFT AVG (%) ===") { String.format(Locale.US, "%+.1f", it.trimAvg()) }
        writeSection("=== 5. IGNITION ADVANCE AVG (Deg) ===") { String.format(Locale.US, "%.1f", it.ignAvg()) }
        writeSection("=== 6. SAMPLE HITS COUNT ===") { it.hits.toString() }
        return sb.toString()
    }
}

class FuelMapGridView(
    context: Context,
    private val tracker: FuelMapTracker
) : View(context) {

    var mode: FuelMapMode = FuelMapMode.INJ_AVG
    private val density = resources.displayMetrics.density
    private fun dpf(v: Float): Float = v * density

    private val rowHeaderW = dpf(50f)
    private val colHeaderH = dpf(28f)
    private val cellW = dpf(50f)
    private val cellH = dpf(26f)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpf(1f)
        color = Color.parseColor("#1B2A38")
    }
    private val tracerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpf(2.5f)
        color = Color.parseColor("#2DD4BF")
    }
    private val headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = dpf(10.5f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val cellTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dpf(10.5f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val totalW = (rowHeaderW + tracker.tpsAxis.size * cellW).toInt()
        val totalH = (colHeaderH + tracker.rpmAxis.size * cellH).toInt()
        setMeasuredDimension(totalW, totalH)
    }

    private fun lerpColor(c1: Int, c2: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * f).toInt()
        val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * f).toInt()
        val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * f).toInt()
        return Color.rgb(r, g, b)
    }

    private fun injHeatColor(ms: Double): Int {
        val t = ((ms - 1.0) / 8.0).toFloat().coerceIn(0f, 1f)
        return when {
            t < 0.33f -> lerpColor(Color.parseColor("#1E3A8A"), Color.parseColor("#0F766E"), t / 0.33f)
            t < 0.66f -> lerpColor(Color.parseColor("#15803D"), Color.parseColor("#B45309"), (t - 0.33f) / 0.33f)
            else -> lerpColor(Color.parseColor("#C2410C"), Color.parseColor("#B91C1C"), (t - 0.66f) / 0.34f)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        synchronized(tracker) {
            val cols = tracker.tpsAxis.size
            val rows = tracker.rpmAxis.size

            bgPaint.color = Color.parseColor("#0F1822")
            canvas.drawRect(0f, 0f, rowHeaderW, colHeaderH, bgPaint)
            canvas.drawRect(0f, 0f, rowHeaderW, colHeaderH, borderPaint)
            headerTextPaint.color = Color.parseColor("#2DD4BF")
            canvas.drawText("RPM\\TPS", rowHeaderW / 2f, colHeaderH * 0.68f, headerTextPaint)

            for (c in 0 until cols) {
                val left = rowHeaderW + c * cellW
                bgPaint.color = if (c == tracker.activeCol) Color.parseColor("#123D47") else Color.parseColor("#0F1822")
                canvas.drawRect(left, 0f, left + cellW, colHeaderH, bgPaint)
                canvas.drawRect(left, 0f, left + cellW, colHeaderH, borderPaint)
                headerTextPaint.color = if (c == tracker.activeCol) Color.parseColor("#2DD4BF") else Color.parseColor("#94A3B8")
                canvas.drawText("${tracker.tpsAxis[c]}%", left + cellW / 2f, colHeaderH * 0.68f, headerTextPaint)
            }

            for (r in 0 until rows) {
                val top = colHeaderH + r * cellH
                val textY = top + cellH * 0.68f

                bgPaint.color = if (r == tracker.activeRow) Color.parseColor("#123D47") else Color.parseColor("#0F1822")
                canvas.drawRect(0f, top, rowHeaderW, top + cellH, bgPaint)
                canvas.drawRect(0f, top, rowHeaderW, top + cellH, borderPaint)
                headerTextPaint.color = if (r == tracker.activeRow) Color.parseColor("#2DD4BF") else Color.parseColor("#CBD5E1")
                canvas.drawText(tracker.rpmAxis[r].toString(), rowHeaderW / 2f, textY, headerTextPaint)

                for (c in 0 until cols) {
                    val left = rowHeaderW + c * cellW
                    val cell = tracker.grid[r][c]
                    if (cell.hits == 0) {
                        bgPaint.color = Color.parseColor("#0A1118")
                        canvas.drawRect(left, top, left + cellW, top + cellH, bgPaint)
                        canvas.drawRect(left, top, left + cellW, top + cellH, borderPaint)
                        cellTextPaint.color = Color.parseColor("#334155")
                        canvas.drawText("-", left + cellW / 2f, textY, cellTextPaint)
                    } else {
                        val (label, bgColor) = when (mode) {
                            FuelMapMode.INJ_AVG -> String.format(Locale.US, "%.2f", cell.injAvg()) to injHeatColor(cell.injAvg())
                            FuelMapMode.INJ_MAX -> String.format(Locale.US, "%.2f", cell.injMax) to injHeatColor(cell.injMax)
                            FuelMapMode.O2_AVG -> {
                                val v = cell.o2Avg()
                                val col = when {
                                    v < 0.45 -> Color.parseColor("#9A3412")
                                    v <= 0.85 -> Color.parseColor("#166534")
                                    else -> Color.parseColor("#1D4ED8")
                                }
                                String.format(Locale.US, "%.2f", v) to col
                            }
                            FuelMapMode.TRIM_AVG -> {
                                val v = cell.trimAvg()
                                val col = when {
                                    v < -6.0 -> Color.parseColor("#1D4ED8")
                                    v < -2.0 -> Color.parseColor("#1E40AF")
                                    v <= 2.0 -> Color.parseColor("#166534")
                                    v <= 6.0 -> Color.parseColor("#9A3412")
                                    else -> Color.parseColor("#991B1B")
                                }
                                String.format(Locale.US, "%+.1f", v) to col
                            }
                            FuelMapMode.HITS -> {
                                val col = lerpColor(Color.parseColor("#1E293B"), Color.parseColor("#0D9488"), (cell.hits / 40f).coerceIn(0f, 1f))
                                cell.hits.toString() to col
                            }
                        }
                        bgPaint.color = bgColor
                        canvas.drawRect(left, top, left + cellW, top + cellH, bgPaint)
                        canvas.drawRect(left, top, left + cellW, top + cellH, borderPaint)
                        cellTextPaint.color = Color.WHITE
                        canvas.drawText(label, left + cellW / 2f, textY, cellTextPaint)
                    }
                }
            }

            if (tracker.activeRow in 0 until rows && tracker.activeCol in 0 until cols) {
                val left = rowHeaderW + tracker.activeCol * cellW
                val top = colHeaderH + tracker.activeRow * cellH
                canvas.drawRect(left + 1f, top + 1f, left + cellW - 1f, top + cellH - 1f, tracerPaint)
            }
        }
    }
}

// =========================================================================
// เกจวัดรอบดิจิทัลพร้อมไฟ Shift Light 10 ดวง
// =========================================================================
class TachometerView(context: Context) : View(context) {

    var shiftLightRpm = 9400
    private val density = resources.displayMetrics.density
    private fun dpf(v: Float): Float = v * density

    private var rpm = 0
    private var peakRpm = 0
    private var peakSpeed = 0
    private val maxRpm = 11000

    private val arcRect = RectF()
    private val ledRect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Color.parseColor("#1B2A38")
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.MONOSPACE
    }
    private val rpmTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; color = Color.parseColor("#64748B")
    }
    private val peakTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); color = Color.parseColor("#FBBF24")
    }
    private val ledPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun update(currentRpm: Int, maxSeenRpm: Int, maxSeenSpeed: Int) {
        rpm = currentRpm.coerceIn(0, maxRpm)
        peakRpm = maxSeenRpm
        peakSpeed = maxSeenSpeed
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val ledCount = 10
        val ledThresholds = intArrayOf(3000, 4500, 5800, 7000, 7800, 8400, 8900, 9300, 9600, 9900)
        val totalLedW = w * 0.72f
        val startX = (w - totalLedW) / 2f
        val gap = dpf(5f)
        val ledW = (totalLedW - gap * (ledCount - 1)) / ledCount
        val ledH = dpf(7f)
        val ledTop = dpf(6f)
        val flashOff = rpm >= shiftLightRpm && ((System.currentTimeMillis() / 120L) % 2L == 0L)

        for (i in 0 until ledCount) {
            val lit = !flashOff && rpm >= ledThresholds[i]
            ledPaint.color = when {
                !lit -> Color.parseColor("#1B2A38")
                i < 4 -> Color.parseColor("#2DD4BF")
                i < 7 -> Color.parseColor("#F59E0B")
                else -> Color.parseColor("#EF4444")
            }
            val left = startX + i * (ledW + gap)
            ledRect.set(left, ledTop, left + ledW, ledTop + ledH)
            canvas.drawRoundRect(ledRect, dpf(3f), dpf(3f), ledPaint)
        }

        val radius = min(w * 0.36f, (h - dpf(46f)) * 0.56f)
        val cx = w / 2f
        val cy = dpf(28f) + radius + dpf(10f)
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)

        val startAngle = 155f
        val sweepTotal = 230f

        trackPaint.strokeWidth = dpf(13f)
        canvas.drawArc(arcRect, startAngle, sweepTotal, false, trackPaint)

        val redStart = startAngle + sweepTotal * (9000f / maxRpm)
        val redSweep = sweepTotal * (2000f / maxRpm)
        glowPaint.strokeWidth = dpf(13f)
        glowPaint.color = Color.argb(55, 239, 68, 68)
        canvas.drawArc(arcRect, redStart, redSweep, false, glowPaint)

        val activeColor = when {
            rpm >= shiftLightRpm -> Color.parseColor("#FF1744")
            rpm >= 8000 -> Color.parseColor("#F59E0B")
            rpm >= 5500 -> Color.parseColor("#2DD4BF")
            else -> Color.parseColor("#38BDF8")
        }

        val sweepRpm = sweepTotal * (rpm.toFloat() / maxRpm)
        if (sweepRpm > 0.5f) {
            glowPaint.strokeWidth = dpf(21f)
            glowPaint.color = Color.argb(65, Color.red(activeColor), Color.green(activeColor), Color.blue(activeColor))
            canvas.drawArc(arcRect, startAngle, sweepRpm, false, glowPaint)

            activePaint.strokeWidth = dpf(13f)
            activePaint.color = activeColor
            canvas.drawArc(arcRect, startAngle, sweepRpm, false, activePaint)
        }

        labelPaint.textSize = dpf(10.5f)
        for (k in 0..11) {
            val angleDeg = startAngle + sweepTotal * (k / 11f)
            val rad = Math.toRadians(angleDeg.toDouble())
            val isRed = k >= 9
            tickPaint.strokeWidth = dpf(2f)
            tickPaint.color = if (isRed) Color.parseColor("#EF4444") else Color.parseColor("#475569")

            val rOuter = radius - dpf(11f)
            val rInner = radius - dpf(18f)
            canvas.drawLine(
                cx + (rOuter * cos(rad)).toFloat(), cy + (rOuter * sin(rad)).toFloat(),
                cx + (rInner * cos(rad)).toFloat(), cy + (rInner * sin(rad)).toFloat(),
                tickPaint
            )
            if (k % 2 == 0 || k == 11) {
                val rText = radius - dpf(28f)
                labelPaint.color = if (isRed) Color.parseColor("#F87171") else Color.parseColor("#94A3B8")
                canvas.drawText(
                    k.toString(),
                    cx + (rText * cos(rad)).toFloat(),
                    cy + (rText * sin(rad)).toFloat() + dpf(3.5f),
                    labelPaint
                )
            }
        }

        rpmTextPaint.textSize = dpf(38f)
        rpmTextPaint.color = if (rpm == 0) Color.parseColor("#E2E8F0") else activeColor
        canvas.drawText(rpm.toString(), cx, cy + dpf(4f), rpmTextPaint)

        subTextPaint.textSize = dpf(11f)
        canvas.drawText("RPM", cx, cy + dpf(22f), subTextPaint)

        peakTextPaint.textSize = dpf(12f)
        canvas.drawText("PEAK $peakRpm RPM  •  TOP $peakSpeed km/h", cx, h - dpf(8f), peakTextPaint)
    }
}

class MiniBarView(
    context: Context,
    private val centered: Boolean = false,
    defaultColor: Int = Color.CYAN
) : View(context) {

    private var value = 0f
    private var barColor = defaultColor
    private val rect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1B2A38") }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = defaultColor }
    private val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#64748B") }

    fun setProgress(v: Float, color: Int) {
        value = if (centered) v.coerceIn(-1f, 1f) else v.coerceIn(0f, 1f)
        barColor = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat(); val r = h / 2f
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, bgPaint)

        fillPaint.color = barColor
        if (!centered) {
            if (value > 0.01f) {
                rect.set(0f, 0f, w * value, h)
                canvas.drawRoundRect(rect, r, r, fillPaint)
            }
        } else {
            val mid = w / 2f
            if (value > 0.01f) {
                rect.set(mid, 0f, mid + mid * value, h)
                canvas.drawRoundRect(rect, r, r, fillPaint)
            } else if (value < -0.01f) {
                rect.set(mid + mid * value, 0f, mid, h)
                canvas.drawRoundRect(rect, r, r, fillPaint)
            }
            canvas.drawRect(mid - 1.5f, 0f, mid + 1.5f, h, midPaint)
        }
    }
}
