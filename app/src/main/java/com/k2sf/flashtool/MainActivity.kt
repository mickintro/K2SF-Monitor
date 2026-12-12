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
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
    private var activeTableId = 0x17

    private var peakRpm = 0
    private var peakSpeed = 0
    private var peakTps = 0.0

    private var csvWriter: BufferedWriter? = null
    private var logStartTimeMs = 0L

    // Live Fuel Injection Map Tracker
    private val fuelMapTracker = FuelMapTracker()
    private var currentMapMode = FuelMapMode.INJ_AVG

    // Header & Tabs
    private lateinit var statusDot: View
    private lateinit var tvStatus: TextView
    private lateinit var btnTableToggle: Button
    private lateinit var btnTabMonitor: Button
    private lateinit var btnTabMap: Button
    private lateinit var btnTabDtc: Button
    private lateinit var btnTabFlash: Button
    private lateinit var btnLiveToggle: Button
    private lateinit var btnRecToggle: Button

    private lateinit var tabMonitor: LinearLayout
    private lateinit var tabLiveMap: LinearLayout
    private lateinit var tabDtcRaw: LinearLayout
    private lateinit var tabFlash: LinearLayout

    // Racing Gauges & Cards
    private lateinit var rpmGauge: TachometerView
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
    private lateinit var tvRate: TextView

    // Live Map Tab Views
    private lateinit var tvMapLiveSummary: TextView
    private lateinit var fuelMapGridView: FuelMapGridView
    private val mapModeButtons = mutableListOf<Pair<FuelMapMode, Button>>()

    // DTC / Raw & Flash
    private lateinit var tvRawInspector: TextView
    private lateinit var tvDtcLog: TextView
    private lateinit var tvBinInfo: TextView
    private var loadedBin: ByteArray? = null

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
                    setStatus("ไม่ได้รับสิทธิ์ USB", "#FF5252")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.parseColor("#060913")
        window.navigationBarColor = Color.parseColor("#060913")

        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        buildUi()

        val filter = IntentFilter(actionUsbPermission)
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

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

    private fun circleDot(colorHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(colorHex))
        }
    }

    private fun styledBtn(
        text: String,
        topHex: String,
        bottomHex: String,
        strokeHex: String = "#334155",
        radiusDp: Int = 12,
        textSp: Float = 12f,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = textSp
            setTypeface(null, Typeface.BOLD)
            isAllCaps = false
            stateListAnimator = null
            background = gradBg(topHex, bottomHex, strokeHex, radiusDp)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            minHeight = dp(38)
            minimumHeight = dp(38)
            setOnClickListener { onClick() }
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradBg("#060913", "#0D1322", null, 0)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        // --- Header Bar ---
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(8))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = "K2SF "
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 18f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        })
        titleRow.addView(TextView(this).apply {
            text = "PRO"
            setTextColor(Color.parseColor("#060913"))
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            background = gradBg("#38BDF8", "#0284C7", null, 6)
            setPadding(dp(6), dp(2), dp(6), dp(2))
        })
        titleCol.addView(titleRow)

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, 0)
        }
        statusDot = View(this).apply {
            background = circleDot("#64748B")
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(6) }
        }
        tvStatus = TextView(this).apply {
            text = "ยังไม่เชื่อมต่อ • เสียบสาย FTDI OTG"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 11f
        }
        statusRow.addView(statusDot)
        statusRow.addView(tvStatus)
        titleCol.addView(statusRow)
        header.addView(titleCol)

        btnTableToggle = styledBtn("T:0x17", "#1E293B", "#0F172A", "#334155", 10, 11.5f) {
            activeTableId = if (activeTableId == 0x17) 0x11 else 0x17
            btnTableToggle.text = if (activeTableId == 0x17) "T:0x17" else "T:0x11"
        }
        header.addView(btnTableToggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

        header.addView(styledBtn("เชื่อมต่อ", "#10B981", "#059669", "#34D399", 10, 12f) {
            connectAndInit()
        })
        root.addView(header)

        // --- 4-Tab Bar ---
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = gradBg("#0F172A", "#0B1120", "#1E293B", 14)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val tabLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(2)
            rightMargin = dp(2)
        }
        btnTabMonitor = styledBtn("MONITOR", "#2563EB", "#1D4ED8", "#60A5FA", 10, 10.5f) { showTab(0) }
        btnTabMap = styledBtn("LIVE MAP", "#0F172A", "#0F172A", "#1E293B", 10, 10.5f) { showTab(1) }
        btnTabDtc = styledBtn("DTC/RAW", "#0F172A", "#0F172A", "#1E293B", 10, 10.5f) { showTab(2) }
        btnTabFlash = styledBtn("FLASH", "#0F172A", "#0F172A", "#1E293B", 10, 10.5f) { showTab(3) }
        tabBar.addView(btnTabMonitor, tabLp)
        tabBar.addView(btnTabMap, tabLp)
        tabBar.addView(btnTabDtc, tabLp)
        tabBar.addView(btnTabFlash, tabLp)
        root.addView(tabBar)

        // --- Tab Containers ---
        tabMonitor = buildMonitorTab()
        tabLiveMap = buildLiveMapTab()
        tabDtcRaw = buildDtcRawTab()
        tabFlash = buildFlashTab()

        val contentScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tabMonitor)
            addView(tabLiveMap)
            addView(tabDtcRaw)
            addView(tabFlash)
        }
        contentScroll.addView(contentHost)
        root.addView(contentScroll)

        // --- Bottom Control Dock ---
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = gradBg("#111827", "#0B1120", "#1F2937", 16)
            setPadding(dp(5), dp(5), dp(5), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val dockLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(3), 0, dp(3), 0)
        }
        btnLiveToggle = styledBtn("▶ START", "#10B981", "#059669", "#34D399", 12, 12f) { toggleLivePolling() }
        btnRecToggle = styledBtn("● REC CSV", "#DC2626", "#991B1B", "#F87171", 12, 12f) { toggleRecording() }
        val btnResetPeak = styledBtn("↺ PEAK", "#334155", "#1E293B", "#475569", 12, 12f) {
            peakRpm = 0
            peakSpeed = 0
            peakTps = 0.0
            rpmGauge.update(0, 0, 0)
        }
        dock.addView(btnLiveToggle, dockLp)
        dock.addView(btnRecToggle, dockLp)
        dock.addView(btnResetPeak, dockLp)
        root.addView(dock)

        showTab(0)
        setContentView(root)
    }

    private fun showTab(index: Int) {
        tabMonitor.visibility = if (index == 0) View.VISIBLE else View.GONE
        tabLiveMap.visibility = if (index == 1) View.VISIBLE else View.GONE
        tabDtcRaw.visibility = if (index == 2) View.VISIBLE else View.GONE
        tabFlash.visibility = if (index == 3) View.VISIBLE else View.GONE

        val tabs = listOf(btnTabMonitor, btnTabMap, btnTabDtc, btnTabFlash)
        tabs.forEachIndexed { i, btn ->
            if (i == index) {
                btn.background = gradBg("#2563EB", "#1D4ED8", "#60A5FA", 10)
                btn.setTextColor(Color.WHITE)
            } else {
                btn.background = gradBg("#0F172A", "#0F172A", "#1E293B", 10)
                btn.setTextColor(Color.parseColor("#94A3B8"))
            }
        }
        if (index == 1) fuelMapGridView.invalidate()
    }

    private fun makeTelemetryCard(
        label: String,
        initial: String,
        accentHex: String,
        barMode: Int = 0
    ): Triple<LinearLayout, TextView, MiniBarView?> {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = gradBg("#131C2E", "#0D1424", "#1E293B", 14)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
        }

        val accentStrip = View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor(accentHex))
                cornerRadii = floatArrayOf(
                    dp(14).toFloat(), dp(14).toFloat(), 0f, 0f,
                    0f, 0f, dp(14).toFloat(), dp(14).toFloat()
                )
            }
            layoutParams = LinearLayout.LayoutParams(dp(4), LinearLayout.LayoutParams.MATCH_PARENT)
        }
        outer.addView(accentStrip)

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
            letterSpacing = 0.04f
        })

        val valView = TextView(this).apply {
            text = initial
            setTextColor(Color.parseColor(accentHex))
            textSize = 21f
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

    private fun buildMonitorTab(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val gaugeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradBg("#111A2E", "#0A101F", "#1E3A5F", 18)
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
        val (cRate, vRate, _) = makeTelemetryCard("POLL RATE", "0.0 Hz", "#94A3B8")
        tvMap = vMap; tvRate = vRate
        addRow(layout, cMap, cRate)

        return layout
    }

    private fun buildLiveMapTab(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Live Strip Card
        tvMapLiveSummary = TextView(this).apply {
            text = "RPM: 0 | TPS: 0.0% | INJ: 0.00 ms | เก็บแล้ว: 0 จุด"
            setTextColor(Color.parseColor("#38BDF8"))
            background = gradBg("#111A2E", "#0A101F", "#1E3A5F", 12)
            textSize = 11.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(2), dp(2), dp(2), dp(6)) }
        }
        layout.addView(tvMapLiveSummary)

        // 5-Mode Selector Row
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }
        val modeLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(2), 0, dp(2), 0)
        }
        mapModeButtons.clear()
        FuelMapMode.values().forEach { mode ->
            val btn = styledBtn(mode.shortLabel, "#1E293B", "#0F172A", "#334155", 8, 10f) {
                selectMapMode(mode)
            }
            mapModeButtons.add(mode to btn)
            modeRow.addView(btn, modeLp)
        }
        layout.addView(modeRow)
        selectMapMode(FuelMapMode.INJ_AVG)

        // Action Buttons (Save CSV & Clear)
        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }
        val actLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(3), 0, dp(3), 0)
        }
        actRow.addView(styledBtn("💾 บันทึกตาราง CSV", "#10B981", "#059669", "#34D399", 10, 11.5f) {
            saveFuelMapCsv()
        }, actLp)
        actRow.addView(styledBtn("🗑 ล้างตาราง", "#475569", "#334155", "#64748B", 10, 11.5f) {
            fuelMapTracker.clear()
            fuelMapGridView.invalidate()
            tvMapLiveSummary.text = "ล้างตารางแล้ว • พร้อมเก็บค่าใหม่ (เริ่มเก็บที่รอบ ≥ 400 RPM)"
        }, actLp)
        layout.addView(actRow)

        layout.addView(TextView(this).apply {
            text = "แกนตั้ง = RPM (1,000–10,500)  |  แกนนอน = TPS (%)  •  เลื่อนดูซ้าย-ขวาได้"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 10.5f
            setPadding(dp(4), 0, dp(4), dp(4))
        })

        // Scrollable 20x13 Heatmap Grid
        fuelMapGridView = FuelMapGridView(this, fuelMapTracker)
        val hScroll = HorizontalScrollView(this).apply {
            background = gradBg("#0B1120", "#060913", "#1E293B", 10)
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
                btn.background = gradBg("#0284C7", "#0369A1", "#38BDF8", 8)
                btn.setTextColor(Color.WHITE)
            } else {
                btn.background = gradBg("#1E293B", "#0F172A", "#334155", 8)
                btn.setTextColor(Color.parseColor("#94A3B8"))
            }
        }
    }

    private fun buildDtcRawTab(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(4), 0, dp(4), 0)
        }
        btnRow.addView(styledBtn("อ่านโค้ด DTC", "#2563EB", "#1D4ED8", "#60A5FA") { runReadDtc() }, lp)
        btnRow.addView(styledBtn("ลบโค้ด / รีเซ็ต ECM", "#DC2626", "#991B1B", "#F87171") { runClearDtc() }, lp)
        layout.addView(btnRow)

        layout.addView(TextView(this).apply {
            text = "LIVE RAW BYTE INSPECTOR (K2SF-T01)"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(6), dp(4), dp(4), dp(6))
        })

        tvRawInspector = TextView(this).apply {
            text = "กด ▶ START เพื่อดูตำแหน่งไบต์สดของแต่ละเซ็นเซอร์"
            setTextColor(Color.parseColor("#4ADE80"))
            background = gradBg("#0F172A", "#090E1A", "#1E293B", 12)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        layout.addView(tvRawInspector)

        layout.addView(TextView(this).apply {
            text = "DIAGNOSTIC LOG"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(6), dp(12), dp(4), dp(6))
        })

        tvDtcLog = TextView(this).apply {
            text = "พร้อมทำงาน..."
            setTextColor(Color.parseColor("#E2E8F0"))
            background = gradBg("#0F172A", "#090E1A", "#1E293B", 12)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        layout.addView(tvDtcLog)
        return layout
    }

    private fun buildFlashTab(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        layout.addView(styledBtn("เลือกไฟล์ .bin (256 KB Click 160)", "#2563EB", "#1D4ED8", "#60A5FA") {
            pickBinLauncher.launch(arrayOf("*/*"))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), dp(4), dp(4), dp(10)) }
        })

        tvBinInfo = TextView(this).apply {
            text = "ยังไม่ได้เลือกไฟล์ .bin\n\nหมายเหตุความปลอดภัย:\nแท็บนี้ตรวจสอบขนาดไฟล์ 256 KB และแสดง Header/ท้ายไฟล์รอไว้ ส่วนฟังก์ชันอัดลงกล่องจะเปิดใช้งานหลังใส่ชุดคำสั่ง Unlock/Erase/Write ที่ยืนยันจาก Serial Log ของ K2SF-T01 แล้วเท่านั้น เพื่อป้องกันกล่องหลับ"
            setTextColor(Color.parseColor("#E2E8F0"))
            background = gradBg("#111827", "#0B1120", "#1E293B", 14)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        layout.addView(tvBinInfo)
        return layout
    }

    // --- USB & K-Line Logic ---
    private fun connectAndInit() {
        stopLivePolling()
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
        if (drivers.isEmpty()) {
            setStatus("ไม่พบสาย FTDI/USB Serial", "#FF5252")
            return
        }
        val device = drivers[0].device
        if (!usbManager.hasPermission(device)) {
            val permIntent = Intent(actionUsbPermission).apply { setPackage(packageName) }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            usbManager.requestPermission(device, PendingIntent.getBroadcast(this, 0, permIntent, flags))
            setStatus("กำลังขอสิทธิ์ USB...", "#FBBF24")
            return
        }
        openDevice(device)
    }

    private fun openDevice(device: UsbDevice) {
        val driver = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
            .firstOrNull { it.device.deviceId == device.deviceId } ?: return
        val conn = usbManager.openDevice(driver.device) ?: run {
            setStatus("เปิดพอร์ตไม่สำเร็จ", "#FF5252")
            return
        }
        try {
            serialPort?.close()
            val port = driver.ports[0]
            port.open(conn)
            serialPort = port
            kline = HondaKline(port)
            setStatus("กำลังปลุกกล่อง K-Line...", "#FBBF24")

            ioExecutor.execute {
                try {
                    val ok = kline?.fastInit { appendDtcLog(it) } ?: false
                    if (ok) {
                        setStatus("เชื่อมต่อ ECU สำเร็จ • พร้อมดูค่าสด", "#4ADE80")
                    } else {
                        setStatus("เปิดพอร์ตแล้ว • กล่องไม่ตอบกลับ (เช็กกุญแจ ON)", "#FBBF24")
                    }
                } catch (e: Exception) {
                    setStatus("Init Error: ${e.message}", "#FF5252")
                }
            }
        } catch (e: Exception) {
            setStatus("Open Error: ${e.message}", "#FF5252")
        }
    }

    private fun toggleLivePolling() {
        if (isPolling.get()) {
            stopLivePolling()
            return
        }
        val k = kline ?: run {
            setStatus("กรุณากด เชื่อมต่อ ก่อนเริ่มดูค่าสด", "#FF5252")
            return
        }
        isPolling.set(true)
        btnLiveToggle.text = "■ STOP"
        btnLiveToggle.background = gradBg("#EF4444", "#B91C1C", "#FCA5A5", 12)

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
            btnLiveToggle.text = "▶ START"
            btnLiveToggle.background = gradBg("#10B981", "#059669", "#34D399", 12)
        }
    }

    private fun updateDashboard(d: SensorData, hz: Double) {
        peakRpm = max(peakRpm, d.rpm)
        peakSpeed = max(peakSpeed, d.speedKmh)
        peakTps = max(peakTps, d.tpsPercent)

        runOnUiThread {
            rpmGauge.update(d.rpm, peakRpm, peakSpeed)

            tvTps.text = String.format(Locale.US, "%.1f %%", d.tpsPercent)
            barTps.setProgress((d.tpsPercent / 100.0).toFloat(), Color.parseColor("#38BDF8"))

            tvSpeed.text = "${d.speedKmh} km/h"
            tvIgn.text = String.format(Locale.US, "%.1f °", d.ignAdvDeg)
            tvInj.text = String.format(Locale.US, "%.2f ms", d.injectorMs)

            tvEct.text = "${d.ectC} °C"
            tvEct.setTextColor(Color.parseColor(if (d.ectC >= 100) "#FF5252" else "#4ADE80"))

            tvIat.text = "${d.iatC} °C"
            tvBatt.text = String.format(Locale.US, "%.1f V", d.batteryV)
            tvBatt.setTextColor(Color.parseColor(if (d.batteryV < 12.2) "#FF5252" else "#FDE047"))

            val o2Color = when {
                d.o2Volt < 0.45 -> Color.parseColor("#FB923C")
                d.o2Volt <= 0.85 -> Color.parseColor("#4ADE80")
                else -> Color.parseColor("#38BDF8")
            }
            tvO2.text = String.format(Locale.US, "%.2f V", d.o2Volt)
            tvO2.setTextColor(o2Color)
            barO2.setProgress((d.o2Volt / 1.0).toFloat(), o2Color)

            val stftColor = Color.parseColor(if (abs(d.stftPercent) >= 10.0) "#FF5252" else "#38BDF8")
            tvStft.text = String.format(Locale.US, "%+.1f %%", d.stftPercent)
            tvStft.setTextColor(stftColor)
            barStft.setProgress((d.stftPercent / 25.0).toFloat(), stftColor)

            val ltftColor = Color.parseColor(if (abs(d.ltftPercent) >= 10.0) "#FF5252" else "#FB923C")
            tvLtft.text = String.format(Locale.US, "%+.1f %%", d.ltftPercent)
            tvLtft.setTextColor(ltftColor)
            barLtft.setProgress((d.ltftPercent / 25.0).toFloat(), ltftColor)

            tvMap.text = "${d.mapKpa} kPa"
            tvRate.text = String.format(Locale.US, "%.1f Hz", hz)

            tvMapLiveSummary.text = String.format(
                Locale.US,
                "RPM: %d | TPS: %.1f%% | INJ: %.2f ms | เก็บแล้ว: %d จุด",
                d.rpm, d.tpsPercent, d.injectorMs, fuelMapTracker.getTotalSamples()
            )
            if (tabLiveMap.visibility == View.VISIBLE) {
                fuelMapGridView.invalidate()
            }

            val mainHex = HondaKline.formatIndexedBytes(d.rawPayload)
            val t20Hex = HondaKline.formatIndexedBytes(d.rawTable20)
            tvRawInspector.text = String.format(
                Locale.US,
                "=== TABLE 0x%02X ===\n%s\n\n=== TABLE 0x20 (O2/STFT/LTFT) ===\n%s",
                activeTableId, mainHex, t20Hex
            )
        }
    }

    // --- Export Live Fuel Injection Map Table to CSV ---
    private fun saveFuelMapCsv() {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "K2SF_FuelMap_$stamp.csv"
        val csvContent = fuelMapTracker.exportCsv()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/K2SF_Monitor")
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("สร้างไฟล์ CSV ไม่ได้")
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(csvContent.toByteArray(Charsets.UTF_8))
                }
            } else {
                val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "K2SF_Monitor")
                dir.mkdirs()
                File(dir, fileName).writeText(csvContent, Charsets.UTF_8)
            }
            setStatus("บันทึกตารางฉีด: $fileName แล้ว", "#4ADE80")
            tvMapLiveSummary.text = "บันทึกสำเร็จ -> Downloads/K2SF_Monitor/$fileName"
        } catch (e: Exception) {
            setStatus("บันทึกตารางไม่สำเร็จ: ${e.message}", "#FF5252")
        }
    }

    // --- Continuous CSV Data Logger ---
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
            btnRecToggle.background = gradBg("#F59E0B", "#D97706", "#FCD34D", 12)
            setStatus("กำลังบันทึก: $fileName", "#FBBF24")
        } catch (e: Exception) {
            setStatus("เปิดไฟล์ Log ไม่สำเร็จ: ${e.message}", "#FF5252")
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
            btnRecToggle.background = gradBg("#DC2626", "#991B1B", "#F87171", 12)
            setStatus("บันทึกไฟล์ CSV ลง Downloads/K2SF_Monitor แล้ว", "#4ADE80")
        }
    }

    // --- DTC & BIN ---
    private fun runReadDtc() {
        stopLivePolling()
        val k = kline ?: run {
            appendDtcLog("ยังไม่ได้เชื่อมต่อสาย")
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
            appendDtcLog("ยังไม่ได้เชื่อมต่อสาย")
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

    private fun loadBinFile(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            loadedBin = bytes
            val okSize = bytes.size == HondaKline.EXPECTED_BIN_SIZE
            val headHex = HondaKline.toHex(bytes.copyOfRange(0, minOf(16, bytes.size)))
            val tailHex = if (bytes.size >= 16) HondaKline.toHex(bytes.copyOfRange(bytes.size - 16, bytes.size)) else ""
            tvBinInfo.text = """
                ขนาดไฟล์: ${bytes.size} ไบต์ (${if (okSize) "ผ่าน 256 KB" else "ขนาดไม่ตรง!"})
                Header 16 ไบต์แรก:
                $headHex
                
                16 ไบต์ท้ายสุด:
                $tailHex
            """.trimIndent()
        } catch (e: Exception) {
            tvBinInfo.text = "อ่านไฟล์ไม่สำเร็จ: ${e.message}"
        }
    }

    private fun setStatus(msg: String, colorHex: String) {
        runOnUiThread {
            tvStatus.text = msg
            tvStatus.setTextColor(Color.parseColor(colorHex))
            statusDot.background = circleDot(colorHex)
        }
    }

    private fun appendDtcLog(msg: String) {
        runOnUiThread {
            tvDtcLog.append("$msg\n")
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
        hits = 0
        injSum = 0.0
        injMax = 0.0
        o2Sum = 0.0
        trimSum = 0.0
        ignSum = 0.0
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

        // เก็บข้อมูลเข้าตารางเมื่อเครื่องยนต์ติดแล้ว (รอบ >= 400 RPM)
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
            for (c in grid[r].indices) {
                grid[r][c].reset()
            }
        }
        activeRow = -1
        activeCol = -1
        totalSamples = 0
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

        writeSection("=== 1. INJECTOR TIME AVG (ms) ===") {
            String.format(Locale.US, "%.2f", it.injAvg())
        }
        writeSection("=== 2. INJECTOR TIME MAX (ms) ===") {
            String.format(Locale.US, "%.2f", it.injMax)
        }
        writeSection("=== 3. O2 SENSOR AVG (V) ===") {
            String.format(Locale.US, "%.2f", it.o2Avg())
        }
        writeSection("=== 4. TOTAL FUEL TRIM STFT+LTFT AVG (%) ===") {
            String.format(Locale.US, "%+.1f", it.trimAvg())
        }
        writeSection("=== 5. IGNITION ADVANCE AVG (Deg) ===") {
            String.format(Locale.US, "%.1f", it.ignAvg())
        }
        writeSection("=== 6. SAMPLE HITS COUNT ===") {
            it.hits.toString()
        }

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
        color = Color.parseColor("#1E293B")
    }
    private val tracerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpf(2.5f)
        color = Color.parseColor("#38BDF8")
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

            // Top-left corner header
            bgPaint.color = Color.parseColor("#0F172A")
            canvas.drawRect(0f, 0f, rowHeaderW, colHeaderH, bgPaint)
            canvas.drawRect(0f, 0f, rowHeaderW, colHeaderH, borderPaint)
            headerTextPaint.color = Color.parseColor("#38BDF8")
            canvas.drawText("RPM\\TPS", rowHeaderW / 2f, colHeaderH * 0.68f, headerTextPaint)

            // Column headers (TPS %)
            for (c in 0 until cols) {
                val left = rowHeaderW + c * cellW
                bgPaint.color = if (c == tracker.activeCol) Color.parseColor("#1E3A5F") else Color.parseColor("#0F172A")
                canvas.drawRect(left, 0f, left + cellW, colHeaderH, bgPaint)
                canvas.drawRect(left, 0f, left + cellW, colHeaderH, borderPaint)
                headerTextPaint.color = if (c == tracker.activeCol) Color.parseColor("#38BDF8") else Color.parseColor("#94A3B8")
                canvas.drawText("${tracker.tpsAxis[c]}%", left + cellW / 2f, colHeaderH * 0.68f, headerTextPaint)
            }

            // Rows (RPM + Cells)
            for (r in 0 until rows) {
                val top = colHeaderH + r * cellH
                val textY = top + cellH * 0.68f

                // Row header (RPM)
                bgPaint.color = if (r == tracker.activeRow) Color.parseColor("#1E3A5F") else Color.parseColor("#0F172A")
                canvas.drawRect(0f, top, rowHeaderW, top + cellH, bgPaint)
                canvas.drawRect(0f, top, rowHeaderW, top + cellH, borderPaint)
                headerTextPaint.color = if (r == tracker.activeRow) Color.parseColor("#38BDF8") else Color.parseColor("#CBD5E1")
                canvas.drawText(tracker.rpmAxis[r].toString(), rowHeaderW / 2f, textY, headerTextPaint)

                // Data cells
                for (c in 0 until cols) {
                    val left = rowHeaderW + c * cellW
                    val cell = tracker.grid[r][c]

                    if (cell.hits == 0) {
                        bgPaint.color = Color.parseColor("#0B1120")
                        canvas.drawRect(left, top, left + cellW, top + cellH, bgPaint)
                        canvas.drawRect(left, top, left + cellW, top + cellH, borderPaint)
                        cellTextPaint.color = Color.parseColor("#334155")
                        canvas.drawText("-", left + cellW / 2f, textY, cellTextPaint)
                    } else {
                        val (label, bgColor) = when (mode) {
                            FuelMapMode.INJ_AVG -> {
                                val v = cell.injAvg()
                                String.format(Locale.US, "%.2f", v) to injHeatColor(v)
                            }
                            FuelMapMode.INJ_MAX -> {
                                val v = cell.injMax
                                String.format(Locale.US, "%.2f", v) to injHeatColor(v)
                            }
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
                                val col = lerpColor(
                                    Color.parseColor("#1E293B"),
                                    Color.parseColor("#0284C7"),
                                    (cell.hits / 40f).coerceIn(0f, 1f)
                                )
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

            // Live Tracer Highlight Box
            if (tracker.activeRow in 0 until rows && tracker.activeCol in 0 until cols) {
                val left = rowHeaderW + tracker.activeCol * cellW
                val top = colHeaderH + tracker.activeRow * cellH
                canvas.drawRect(left + 1f, top + 1f, left + cellW - 1f, top + cellH - 1f, tracerPaint)
            }
        }
    }
}

/**
 * เกจวัดรอบโค้งแบบเรือนไมล์ดิจิทัล พร้อมไฟ Shift Light 10 ดวงด้านบน
 */
class TachometerView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private fun dpf(v: Float): Float = v * density

    private var rpm = 0
    private var peakRpm = 0
    private var peakSpeed = 0
    private val maxRpm = 11000

    private val arcRect = RectF()
    private val ledRect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#1E293B")
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE
    }

    private val rpmTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        color = Color.parseColor("#64748B")
    }

    private val peakTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = Color.parseColor("#FBBF24")
    }

    private val ledPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun update(currentRpm: Int, maxSeenRpm: Int, maxSeenSpeed: Int) {
        rpm = currentRpm.coerceIn(0, maxRpm)
        peakRpm = maxSeenRpm
        peakSpeed = maxSeenSpeed
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val ledCount = 10
        val ledThresholds = intArrayOf(3000, 4500, 5800, 7000, 7800, 8400, 8900, 9300, 9600, 9900)
        val totalLedW = w * 0.72f
        val startX = (w - totalLedW) / 2f
        val gap = dpf(5f)
        val ledW = (totalLedW - gap * (ledCount - 1)) / ledCount
        val ledH = dpf(7f)
        val ledTop = dpf(6f)
        val flashOff = rpm >= 9400 && ((System.currentTimeMillis() / 120L) % 2L == 0L)

        for (i in 0 until ledCount) {
            val lit = !flashOff && rpm >= ledThresholds[i]
            ledPaint.color = when {
                !lit -> Color.parseColor("#1E293B")
                i < 4 -> Color.parseColor("#22C55E")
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
            rpm >= 9300 -> Color.parseColor("#FF1744")
            rpm >= 8000 -> Color.parseColor("#F59E0B")
            rpm >= 5500 -> Color.parseColor("#22C55E")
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
                cx + (rOuter * cos(rad)).toFloat(),
                cy + (rOuter * sin(rad)).toFloat(),
                cx + (rInner * cos(rad)).toFloat(),
                cy + (rInner * sin(rad)).toFloat(),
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

/**
 * แถบสีขนาดเล็กในตัวการ์ด
 */
class MiniBarView(
    context: Context,
    private val centered: Boolean = false,
    defaultColor: Int = Color.CYAN
) : View(context) {

    private var value = 0f
    private var barColor = defaultColor
    private val rect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E293B")
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = defaultColor
    }
    private val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
    }

    fun setProgress(v: Float, color: Int) {
        value = if (centered) v.coerceIn(-1f, 1f) else v.coerceIn(0f, 1f)
        barColor = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2f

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
