package com.k2sf.flashtool

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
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
import android.widget.LinearLayout
import android.widget.ProgressBar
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
import kotlin.math.max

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

    private lateinit var tvStatus: TextView
    private lateinit var btnTableToggle: Button
    private lateinit var btnLiveToggle: Button
    private lateinit var btnRecToggle: Button

    private lateinit var tabMonitor: LinearLayout
    private lateinit var tabDtcRaw: LinearLayout
    private lateinit var tabFlash: LinearLayout

    private lateinit var tvRpmBig: TextView
    private lateinit var tvRpmPeak: TextView
    private lateinit var barRpm: ProgressBar
    private lateinit var tvTps: TextView
    private lateinit var tvSpeed: TextView
    private lateinit var tvIgn: TextView
    private lateinit var tvInj: TextView
    private lateinit var tvEct: TextView
    private lateinit var tvIat: TextView
    private lateinit var tvBatt: TextView
    private lateinit var tvO2: TextView
    private lateinit var tvMap: TextView
    private lateinit var tvRate: TextView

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

        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        buildUi()

        val filter = IntentFilter(actionUsbPermission)
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun cardBg(fillHex: String, strokeHex: String = "#30363D", radiusDp: Int = 10): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    private fun styledBtn(text: String, bgHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = cardBg(bgHex, "#484F58", 8)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener { onClick() }
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "K2SF MONITOR"
            setTextColor(Color.parseColor("#58A6FF"))
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
        })
        tvStatus = TextView(this).apply {
            text = "ยังไม่เชื่อมต่อ • เสียบสาย FTDI OTG"
            setTextColor(Color.parseColor("#8B949E"))
            textSize = 12f
        }
        titleCol.addView(tvStatus)
        header.addView(titleCol)

        btnTableToggle = styledBtn("T:0x17", "#21262D") {
            activeTableId = if (activeTableId == 0x17) 0x11 else 0x17
            btnTableToggle.text = if (activeTableId == 0x17) "T:0x17" else "T:0x11"
        }
        header.addView(btnTableToggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

        header.addView(styledBtn("เชื่อมต่อ", "#238636") { connectAndInit() })
        root.addView(header)

        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        val tabLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(3)
            rightMargin = dp(3)
        }
        tabBar.addView(styledBtn("MONITOR", "#1F6FEB") { showTab(0) }, tabLp)
        tabBar.addView(styledBtn("DTC / RAW", "#21262D") { showTab(1) }, tabLp)
        tabBar.addView(styledBtn("FLASH .BIN", "#21262D") { showTab(2) }, tabLp)
        root.addView(tabBar)

        tabMonitor = buildMonitorTab()
        tabDtcRaw = buildDtcRawTab()
        tabFlash = buildFlashTab()

        val contentScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tabMonitor)
            addView(tabDtcRaw)
            addView(tabFlash)
        }
        contentScroll.addView(contentHost)
        root.addView(contentScroll)

        showTab(0)
        setContentView(root)
    }

    private fun showTab(index: Int) {
        tabMonitor.visibility = if (index == 0) View.VISIBLE else View.GONE
        tabDtcRaw.visibility = if (index == 1) View.VISIBLE else View.GONE
        tabFlash.visibility = if (index == 2) View.VISIBLE else View.GONE
    }

    private fun makeSensorCard(label: String, initial: String, accentHex: String): Pair<LinearLayout, TextView> {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#161B22")
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
        }
        card.addView(TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#8B949E"))
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
        })
        val valView = TextView(this).apply {
            text = initial
            setTextColor(Color.parseColor(accentHex))
            textSize = 22f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        }
        card.addView(valView)
        return Pair(card, valView)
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

        val rpmCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#161B22", "#388BFD")
            setPadding(dp(14), dp(10), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), dp(2), dp(4), dp(6)) }
        }
        val rpmTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        tvRpmBig = TextView(this).apply {
            text = "0 RPM"
            setTextColor(Color.parseColor("#00E676"))
            textSize = 36f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvRpmPeak = TextView(this).apply {
            text = "PEAK: 0"
            setTextColor(Color.parseColor("#FFA726"))
            textSize = 13f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        }
        rpmTop.addView(tvRpmBig)
        rpmTop.addView(tvRpmPeak)
        rpmCard.addView(rpmTop)

        barRpm = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 11000
            progress = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(12)
            ).apply { topMargin = dp(6) }
        }
        rpmCard.addView(barRpm)
        layout.addView(rpmCard)

        val (cTps, vTps) = makeSensorCard("TPS (คันเร่ง)", "0.0 %", "#58A6FF")
        val (cSpd, vSpd) = makeSensorCard("SPEED (ความเร็ว)", "0 km/h", "#00E5FF")
        tvTps = vTps; tvSpeed = vSpd
        addRow(layout, cTps, cSpd)

        val (cIgn, vIgn) = makeSensorCard("IGN ADV (ไฟจุดระเบิด)", "0.0 °", "#FFCA28")
        val (cInj, vInj) = makeSensorCard("INJ (เวลาฉีด)", "0.00 ms", "#CE93D8")
        tvIgn = vIgn; tvInj = vInj
        addRow(layout, cIgn, cInj)

        val (cEct, vEct) = makeSensorCard("ECT (ความร้อนน้ำ)", "0 °C", "#66BB6A")
        val (cIat, vIat) = makeSensorCard("IAT (อากาศเข้า)", "0 °C", "#80CBC4")
        tvEct = vEct; tvIat = vIat
        addRow(layout, cEct, cIat)

        val (cBatt, vBatt) = makeSensorCard("BATTERY (แรงดันไฟ)", "0.0 V", "#FFEE58")
        val (cO2, vO2) = makeSensorCard("O2 SENSOR", "0.00 V", "#FF8A65")
        tvBatt = vBatt; tvO2 = vO2
        addRow(layout, cBatt, cO2)

        val (cMap, vMap) = makeSensorCard("MAP (แรงดูดไอดี)", "0 kPa", "#90CAF9")
        val (cRate, vRate) = makeSensorCard("POLL RATE", "0.0 Hz", "#B0BEC5")
        tvMap = vMap; tvRate = vRate
        addRow(layout, cMap, cRate)

        val ctrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(4))
        }
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(4), 0, dp(4), 0)
        }
        btnLiveToggle = styledBtn("▶ START LIVE", "#238636") { toggleLivePolling() }
        btnRecToggle = styledBtn("● REC CSV", "#B71C1C") { toggleRecording() }
        val btnResetPeak = styledBtn("↺ RESET PEAK", "#30363D") {
            peakRpm = 0; peakSpeed = 0; peakTps = 0.0
            tvRpmPeak.text = "PEAK: 0"
        }
        ctrlRow.addView(btnLiveToggle, lp)
        ctrlRow.addView(btnRecToggle, lp)
        ctrlRow.addView(btnResetPeak, lp)
        layout.addView(ctrlRow)

        return layout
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
        btnRow.addView(styledBtn("อ่านโค้ด DTC", "#1F6FEB") { runReadDtc() }, lp)
        btnRow.addView(styledBtn("ลบโค้ด / รีเซ็ต ECM", "#DA3633") { runClearDtc() }, lp)
        layout.addView(btnRow)

        layout.addView(TextView(this).apply {
            text = "LIVE RAW BYTE INSPECTOR (เช็กตำแหน่งไบต์ของ K2SF-T01)"
            setTextColor(Color.parseColor("#58A6FF"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        })

        tvRawInspector = TextView(this).apply {
            text = "กด START LIVE เพื่อดูตำแหน่งไบต์สดของแต่ละเซ็นเซอร์"
            setTextColor(Color.parseColor("#00E676"))
            setBackgroundColor(Color.parseColor("#161B22"))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        layout.addView(tvRawInspector)

        layout.addView(TextView(this).apply {
            text = "LOG / DIAGNOSTIC"
            setTextColor(Color.parseColor("#8B949E"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(4), dp(12), dp(4), dp(4))
        })

        tvDtcLog = TextView(this).apply {
            text = "พร้อมทำงาน..."
            setTextColor(Color.parseColor("#E6EDF3"))
            setBackgroundColor(Color.parseColor("#161B22"))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        layout.addView(tvDtcLog)
        return layout
    }

    private fun buildFlashTab(): LinearLayout {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        layout.addView(styledBtn("เลือกไฟล์ .bin (256 KB Click 160)", "#1F6FEB") {
            pickBinLauncher.launch(arrayOf("*/*"))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), dp(4), dp(4), dp(8)) }
        })

        tvBinInfo = TextView(this).apply {
            text = "ยังไม่ได้เลือกไฟล์ .bin\n\nหมายเหตุความปลอดภัย:\nแท็บนี้ตรวจสอบขนาดไฟล์ 256 KB และแสดง Header/ท้ายไฟล์รอไว้ ส่วนฟังก์ชันอัดลงกล่องจะเปิดใช้งานหลังใส่ชุดคำสั่ง Unlock/Erase/Write ที่ยืนยันจาก Serial Log ของ K2SF-T01 แล้วเท่านั้น เพื่อป้องกันกล่องหลับ"
            setTextColor(Color.parseColor("#E6EDF3"))
            background = cardBg("#161B22")
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        layout.addView(tvBinInfo)
        return layout
    }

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
            setStatus("กำลังขอสิทธิ์ USB...", "#FFA726")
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
            setStatus("กำลังปลุกกล่อง K-Line...", "#FFA726")

            ioExecutor.execute {
                try {
                    val ok = kline?.fastInit { appendDtcLog(it) } ?: false
                    if (ok) {
                        setStatus("เชื่อมต่อ ECU สำเร็จ (พร้อมดูค่าสด)", "#00E676")
                    } else {
                        setStatus("เปิดพอร์ตแล้ว แต่กล่องไม่ตอบกลับ (เช็กกุญแจ ON)", "#FFA726")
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
        btnLiveToggle.text = "■ STOP LIVE"
        btnLiveToggle.background = cardBg("#DA3633", "#484F58", 8)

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
            btnLiveToggle.background = cardBg("#238636", "#484F58", 8)
        }
    }

    private fun updateDashboard(d: SensorData, hz: Double) {
        peakRpm = max(peakRpm, d.rpm)
        peakSpeed = max(peakSpeed, d.speedKmh)
        peakTps = max(peakTps, d.tpsPercent)

        runOnUiThread {
            tvRpmBig.text = "${d.rpm} RPM"
            tvRpmPeak.text = "PEAK: $peakRpm | ${peakSpeed}km/h"
            barRpm.progress = d.rpm.coerceIn(0, barRpm.max)

            tvTps.text = String.format(Locale.US, "%.1f %%", d.tpsPercent)
            tvSpeed.text = "${d.speedKmh} km/h"
            tvIgn.text = String.format(Locale.US, "%.1f °", d.ignAdvDeg)
            tvInj.text = String.format(Locale.US, "%.2f ms", d.injectorMs)

            tvEct.text = "${d.ectC} °C"
            tvEct.setTextColor(Color.parseColor(if (d.ectC >= 100) "#FF5252" else "#66BB6A"))

            tvIat.text = "${d.iatC} °C"
            tvBatt.text = String.format(Locale.US, "%.1f V", d.batteryV)
            tvBatt.setTextColor(Color.parseColor(if (d.batteryV < 12.2) "#FF5252" else "#FFEE58"))

            tvO2.text = String.format(Locale.US, "%.2f V", d.o2Volt)
            tvMap.text = "${d.mapKpa} kPa"
            tvRate.text = String.format(Locale.US, "%.1f Hz", hz)

            tvRawInspector.text = HondaKline.formatIndexedBytes(d.rawPayload)
        }
    }

    private fun toggleRecording() {
        if (isRecording.get()) {
            stopRecording()
        } else {
            startRecording()
        }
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

            writer.write("Time_ms,RPM,TPS_Pct,Speed_kmh,IgnAdv_Deg,Inj_ms,ECT_C,IAT_C,Batt_V,O2_V,MAP_kPa\n")
            writer.flush()
            csvWriter = writer
            logStartTimeMs = System.currentTimeMillis()
            isRecording.set(true)

            btnRecToggle.text = "■ STOP REC"
            btnRecToggle.background = cardBg("#FF6D00", "#484F58", 8)
            setStatus("กำลังบันทึก Log: $fileName", "#FFA726")
        } catch (e: Exception) {
            setStatus("เปิดไฟล์ Log ไม่สำเร็จ: ${e.message}", "#FF5252")
        }
    }

    private fun writeCsvRow(d: SensorData) {
        try {
            val t = System.currentTimeMillis() - logStartTimeMs
            val line = String.format(
                Locale.US,
                "%d,%d,%.1f,%d,%.1f,%.2f,%d,%d,%.1f,%.2f,%d\n",
                t, d.rpm, d.tpsPercent, d.speedKmh, d.ignAdvDeg, d.injectorMs,
                d.ectC, d.iatC, d.batteryV, d.o2Volt, d.mapKpa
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
            btnRecToggle.background = cardBg("#B71C1C", "#484F58", 8)
            setStatus("บันทึกไฟล์ CSV ลง Downloads/K2SF_Monitor แล้ว", "#00E676")
        }
    }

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
