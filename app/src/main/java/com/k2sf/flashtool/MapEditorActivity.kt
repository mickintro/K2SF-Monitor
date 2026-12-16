
package com.k2sf.flashtool

import android.content.ContentValues
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class MapEditorActivity : AppCompatActivity() {

    private var activeTableIndex = 0
    private var isFormulaMode = false
    private var isMultiSelectMode = false
    private var isCompactZoom = true

    private var selR1 = 0
    private var selR2 = 0
    private var selC1 = 0
    private var selC2 = 0

    // Top Bar Views
    private lateinit var tvStatusPill: TextView
    private lateinit var btnTableDropdown: Button
    private lateinit var btnModeFormula: Button
    private lateinit var btnModeTable: Button
    private lateinit var btnUndo: Button
    private lateinit var btnRedo: Button
    private lateinit var tvCheckBadge: TextView
    private lateinit var btnSaveBin: Button
    private lateinit var tvSubBanner: TextView

    // Main Workspace Views
    private lateinit var tableWorkspace: LinearLayout
    private lateinit var formulaWorkspace: ScrollView
    private lateinit var formulaContentHost: LinearLayout
    private lateinit var gridView: ProMapGridView
    private lateinit var minimapView: MapMinimapView
    private lateinit var btnMultiSelect: Button
    private lateinit var btnSetValue: Button
    private lateinit var tvBottomLive: TextView
    private lateinit var tvBottomInfo: TextView

    // Floating Table Dropdown Overlay
    private lateinit var dropdownScrim: View
    private lateinit var dropdownCard: ScrollView
    private lateinit var dropdownListHost: LinearLayout

    private val uiHandler = Handler(Looper.getMainLooper())
    private val liveRefreshTask = object : Runnable {
        override fun run() {
            updateLiveIndicator()
            uiHandler.postDelayed(this, 250L)
        }
    }

    private val pickBinLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri?.let { loadBinUri(it) }
        }

    private val pickXdfLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri?.let { loadXdfUri(it) }
        }

    private val pickDiffBinLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri?.let { runBinDiff(it) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.parseColor("#0B0E17")
        window.navigationBarColor = Color.parseColor("#0B0E17")

        RemapSession.ensureDemoWorkspace()
        buildUi()
        bindActiveTable(0)
        uiHandler.post(liveRefreshTask)
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacks(liveRefreshTask)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun pillBg(fillHex: String, strokeHex: String? = null, radiusDp: Int = 12): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun toolBtn(
        text: String,
        fillHex: String,
        strokeHex: String = "#27314A",
        textHex: String = "#E2E8F0",
        radiusDp: Int = 10,
        textSp: Float = 11.5f,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            this.text = text
            setTextColor(Color.parseColor(textHex))
            textSize = textSp
            setTypeface(null, Typeface.BOLD)
            isAllCaps = false
            stateListAnimator = null
            background = pillBg(fillHex, strokeHex, radiusDp)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            minHeight = dp(34)
            minimumHeight = dp(34)
            minWidth = dp(34)
            minimumWidth = dp(34)
            setOnClickListener { onClick() }
        }
    }

    private fun buildUi() {
        val rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B0E17"))
        }

        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // --- 1. Top Toolbar (Matches Screenshot Style) ---
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }

        val btnBack = toolBtn("←", "#151B2B", "#26304A", "#E2E8F0", 10, 15f) { finish() }
        topBar.addView(btnBack, LinearLayout.LayoutParams(dp(40), dp(34)).apply { rightMargin = dp(6) })

        tvStatusPill = TextView(this).apply {
            text = "● โหมดตัวอย่าง"
            setTextColor(Color.parseColor("#34D399"))
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            background = pillBg("#111D25", "#1F4247", 14)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        topBar.addView(tvStatusPill, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

        btnTableDropdown = toolBtn("น้ำมัน ▾", "#151B2B", "#2D3958", "#F8FAFC", 10, 12f) {
            toggleTableDropdown()
        }
        topBar.addView(btnTableDropdown, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)
        ).apply { rightMargin = dp(6) })

        // Segmented Toggle: สูตร | ตาราง
        val segWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pillBg("#131826", "#26304A", 11)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        btnModeFormula = toolBtn("สูตร", "#131826", "#131826", "#94A3B8", 9, 11.5f) {
            setWorkspaceMode(true)
        }
        btnModeTable = toolBtn("ตาราง", "#E11D48", "#FB7185", "#FFFFFF", 9, 11.5f) {
            setWorkspaceMode(false)
        }
        segWrap.addView(btnModeFormula, LinearLayout.LayoutParams(dp(52), dp(30)))
        segWrap.addView(btnModeTable, LinearLayout.LayoutParams(dp(58), dp(30)))
        topBar.addView(segWrap, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

        // Spacer
        topBar.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        // Undo / Redo / More
        btnUndo = toolBtn("↶", "#151B2B", "#26304A", "#94A3B8", 10, 15f) { performUndo() }
        btnRedo = toolBtn("↷", "#151B2B", "#26304A", "#94A3B8", 10, 15f) { performRedo() }
        val btnMore = toolBtn("•••", "#151B2B", "#26304A", "#E2E8F0", 10, 13f) { showMoreMenu() }
        topBar.addView(btnUndo, LinearLayout.LayoutParams(dp(38), dp(34)).apply { rightMargin = dp(4) })
        topBar.addView(btnRedo, LinearLayout.LayoutParams(dp(38), dp(34)).apply { rightMargin = dp(4) })
        topBar.addView(btnMore, LinearLayout.LayoutParams(dp(42), dp(34)).apply { rightMargin = dp(6) })

        tvCheckBadge = TextView(this).apply {
            text = "● ทำ Checksum ก่อนแฟลช"
            setTextColor(Color.parseColor("#FBBF24"))
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            background = pillBg("#261D10", "#6B4E1B", 14)
            setPadding(dp(9), dp(6), dp(9), dp(6))
            setOnClickListener { showMoreMenu() }
        }
        topBar.addView(tvCheckBadge, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

        btnSaveBin = toolBtn("บันทึก .BIN", "#1E293B", "#3B4B6B", "#E2E8F0", 10, 11.5f) {
            saveBinToDownloads()
        }
        topBar.addView(btnSaveBin, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)
        ))
        mainCol.addView(topBar)

        // --- 2. Info Sub-banner ---
        tvSubBanner = TextView(this).apply {
            text = "ⓘ แตะ ••• เพื่อเปิดไฟล์ .BIN + .XDF จริง (ปุ่มอัดลงกล่องล็อกไว้เพื่อความปลอดภัย รอสูตร Checksum และ Log)"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 10.5f
            background = pillBg("#131929", "#212B42", 8)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) }
        }
        mainCol.addView(tvSubBanner)

        // --- 3. Center Workspace Host (Table Mode vs Formula Mode) ---
        val centerFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }

        // 3A. Table Mode Workspace (Grid + Right Tool Column)
        tableWorkspace = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val gridContainer = FrameLayout(this).apply {
            background = pillBg("#0E1320", "#222C45", 10)
            setPadding(dp(2), dp(2), dp(2), dp(2))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                rightMargin = dp(6)
            }
        }
        gridView = ProMapGridView(this).apply {
            onSelectionChanged = { r1, r2, c1, c2 ->
                selR1 = r1; selR2 = r2; selC1 = c1; selC2 = c2
                refreshBottomBar()
                minimapView.invalidate()
            }
            onViewportChanged = {
                refreshBottomBar()
                minimapView.invalidate()
            }
        }
        gridContainer.addView(gridView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        tableWorkspace.addView(gridContainer)

        // Right Sidebar (Minimap + Multi-Select + Set Value + -1% + +1%)
        val rightSidebar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(dp(76), LinearLayout.LayoutParams.MATCH_PARENT)
        }

        minimapView = MapMinimapView(this, gridView).apply {
            background = pillBg("#131826", "#2B3652", 8)
            layoutParams = LinearLayout.LayoutParams(dp(74), dp(54)).apply { bottomMargin = dp(6) }
        }
        rightSidebar.addView(minimapView)

        val sideLp = LinearLayout.LayoutParams(dp(74), 0, 1f).apply { bottomMargin = dp(5) }
        btnMultiSelect = toolBtn("เลือก\nหลายช่อง", "#151B2B", "#2D3958", "#E2E8F0", 10, 10.5f) {
            isMultiSelectMode = !isMultiSelectMode
            gridView.multiSelectMode = isMultiSelectMode
            updateSideToolStyles()
        }
        btnSetValue = toolBtn("ใส่ค่า", "#151B2B", "#2D3958", "#CBD5E1", 10, 11.5f) {
            showEditValueDialog()
        }
        val btnMinus1 = toolBtn("-1%", "#151B2B", "#2D3958", "#F8FAFC", 10, 13f) {
            applyRangePercent(-1.0)
        }
        val btnPlus1 = toolBtn("+1%", "#151B2B", "#2D3958", "#F8FAFC", 10, 13f) {
            applyRangePercent(1.0)
        }
        rightSidebar.addView(btnMultiSelect, sideLp)
        rightSidebar.addView(btnSetValue, sideLp)
        rightSidebar.addView(btnMinus1, sideLp)
        rightSidebar.addView(btnPlus1, LinearLayout.LayoutParams(dp(74), 0, 1f))
        tableWorkspace.addView(rightSidebar)
        centerFrame.addView(tableWorkspace)

        // 3B. Formula / Quick Remap Mode ("สูตร")
        formulaWorkspace = ScrollView(this).apply {
            visibility = View.GONE
            background = pillBg("#101524", "#222C45", 10)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        formulaContentHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        formulaWorkspace.addView(formulaContentHost)
        centerFrame.addView(formulaWorkspace)

        mainCol.addView(centerFrame)

        // --- 4. Bottom Status Strip ---
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(5) }
        }

        tvBottomLive = TextView(this).apply {
            text = "ไม่มีข้อมูลสด"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            background = pillBg("#151B2B", "#26304A", 8)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        bottomBar.addView(tvBottomLive, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(8) })

        tvBottomInfo = TextView(this).apply {
            text = "แตะช่องเพื่อเลือก"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        bottomBar.addView(tvBottomInfo)

        val btnZoom = toolBtn("[ ]", "#151B2B", "#2D3958", "#E2E8F0", 8, 11f) {
            isCompactZoom = !isCompactZoom
            gridView.setCompactMode(isCompactZoom)
            refreshBottomBar()
            minimapView.invalidate()
        }
        bottomBar.addView(btnZoom, LinearLayout.LayoutParams(dp(36), dp(28)))
        mainCol.addView(bottomBar)

        rootFrame.addView(mainCol)

        // --- 5. Floating Table Dropdown Overlay (Matches 8841-8843.jpg) ---
        dropdownScrim = View(this).apply {
            setBackgroundColor(Color.parseColor("#77000000"))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { hideTableDropdown() }
        }
        rootFrame.addView(dropdownScrim)

        dropdownCard = ScrollView(this).apply {
            visibility = View.GONE
            background = pillBg("#161D2F", "#2D3B59", 14)
            elevation = dp(12).toFloat()
            layoutParams = FrameLayout.LayoutParams(dp(320), FrameLayout.LayoutParams.MATCH_PARENT).apply {
                leftMargin = dp(95)
                topMargin = dp(46)
                bottomMargin = dp(24)
            }
        }
        dropdownListHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        dropdownCard.addView(dropdownListHost)
        rootFrame.addView(dropdownCard)

        setContentView(rootFrame)
        refreshTopBarState()
    }

    private fun currentTable(): XdfTable? {
        val doc = RemapSession.xdfDoc ?: return null
        if (doc.tables.isEmpty()) return null
        return doc.tables[activeTableIndex.coerceIn(0, doc.tables.lastIndex)]
    }

    private fun bindActiveTable(index: Int) {
        val doc = RemapSession.xdfDoc ?: return
        if (doc.tables.isEmpty()) return
        activeTableIndex = index.coerceIn(0, doc.tables.lastIndex)
        val tbl = doc.tables[activeTableIndex]
        selR1 = 0; selR2 = 0; selC1 = 0; selC2 = 0

        btnTableDropdown.text = "${tbl.title} ▾"
        gridView.bind(RemapSession.binBytes, tbl)
        gridView.setCompactMode(isCompactZoom)
        minimapView.invalidate()
        refreshTopBarState()
        refreshBottomBar()
        rebuildFormulaPage()
    }

    private fun setWorkspaceMode(formula: Boolean) {
        isFormulaMode = formula
        tableWorkspace.visibility = if (formula) View.GONE else View.VISIBLE
        formulaWorkspace.visibility = if (formula) View.VISIBLE else View.GONE

        if (formula) {
            btnModeFormula.background = pillBg("#E11D48", "#FB7185", 9)
            btnModeFormula.setTextColor(Color.WHITE)
            btnModeTable.background = pillBg("#131826", "#131826", 9)
            btnModeTable.setTextColor(Color.parseColor("#94A3B8"))
            rebuildFormulaPage()
        } else {
            btnModeTable.background = pillBg("#E11D48", "#FB7185", 9)
            btnModeTable.setTextColor(Color.WHITE)
            btnModeFormula.background = pillBg("#131826", "#131826", 9)
            btnModeFormula.setTextColor(Color.parseColor("#94A3B8"))
            gridView.invalidate()
            minimapView.invalidate()
        }
    }

    private fun updateSideToolStyles() {
        if (isMultiSelectMode) {
            btnMultiSelect.background = pillBg("#E11D48", "#FB7185", 10)
            btnMultiSelect.setTextColor(Color.WHITE)
        } else {
            btnMultiSelect.background = pillBg("#151B2B", "#2D3958", 10)
            btnMultiSelect.setTextColor(Color.parseColor("#E2E8F0"))
        }
    }

    private fun refreshTopBarState() {
        tvStatusPill.text = "● ${RemapSession.statusLabel}"
        tvStatusPill.setTextColor(
            Color.parseColor(if (RemapSession.isDemoMode) "#38BDF8" else "#34D399")
        )
        btnUndo.setTextColor(Color.parseColor(if (RemapSession.canUndo()) "#F8FAFC" else "#475569"))
        btnRedo.setTextColor(Color.parseColor(if (RemapSession.canRedo()) "#F8FAFC" else "#475569"))
    }

    private fun refreshBottomBar() {
        val tbl = currentTable() ?: return
        val bin = RemapSession.binBytes ?: return
        val countR = abs(selR2 - selR1) + 1
        val countC = abs(selC2 - selC1) + 1
        val totalSel = countR * countC
        val visR = gridView.visibleRowsCount()
        val visC = gridView.visibleColsCount()

        val detail = if (totalSel == 1) {
            val v = BinEditor.readTableValue(bin, tbl, selR1, selC1)
            val yLbl = tbl.yLabels.getOrNull(selR1) ?: selR1.toString()
            val xLbl = tbl.xLabels.getOrNull(selC1) ?: selC1.toString()
            String.format(Locale.US, "แสดง %d×%d จาก %d×%d • [%s, %s] = %.2f", visR, visC, tbl.rows, tbl.cols, yLbl, xLbl, v)
        } else {
            String.format(Locale.US, "แสดง %d×%d จาก %d×%d • เลือก %d ช่อง (%d×%d)", visR, visC, tbl.rows, tbl.cols, totalSel, countR, countC)
        }
        tvBottomInfo.text = detail
    }

    private fun updateLiveIndicator() {
        if (RemapSession.isLiveRunning) {
            tvBottomLive.text = String.format(Locale.US, "สด: %d RPM • %.1f%%", RemapSession.liveRpm, RemapSession.liveTps)
            tvBottomLive.setTextColor(Color.parseColor("#4ADE80"))
            gridView.updateLiveTracer(RemapSession.liveRpm, RemapSession.liveTps)
        } else {
            tvBottomLive.text = "ไม่มีข้อมูลสด"
            tvBottomLive.setTextColor(Color.parseColor("#94A3B8"))
        }
    }

    // =========================================================================
    // Floating Table Dropdown List (Matches 8841 - 8843.jpg)
    // =========================================================================
    private fun toggleTableDropdown() {
        if (dropdownCard.visibility == View.VISIBLE) hideTableDropdown() else showTableDropdown()
    }

    private fun showTableDropdown() {
        val doc = RemapSession.xdfDoc ?: return
        dropdownListHost.removeAllViews()

        doc.tables.forEachIndexed { idx, tbl ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (idx == activeTableIndex) pillBg("#222F4B", "#3B82F6", 10) else null
                setPadding(dp(10), dp(9), dp(10), dp(9))
                setOnClickListener {
                    bindActiveTable(idx)
                    setWorkspaceMode(false)
                    hideTableDropdown()
                }
            }
            val leftCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            leftCol.addView(TextView(this).apply {
                text = tbl.title
                setTextColor(if (idx == activeTableIndex) Color.parseColor("#38BDF8") else Color.parseColor("#F8FAFC"))
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
            })
            leftCol.addView(TextView(this).apply {
                text = tbl.subtitle.ifEmpty { String.format(Locale.US, "0x%06X", tbl.address) }
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 10.5f
            })
            row.addView(leftCol)

            row.addView(TextView(this).apply {
                text = "${tbl.cols}×${tbl.rows}"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
            })
            dropdownListHost.addView(row)
        }

        if (doc.constants.isNotEmpty() || doc.flags.isNotEmpty()) {
            dropdownListHost.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#2A3652"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
                ).apply { topMargin = dp(6); bottomMargin = dp(6) }
            })
            val rowConst = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                setOnClickListener {
                    setWorkspaceMode(true)
                    hideTableDropdown()
                }
            }
            rowConst.addView(TextView(this).apply {
                text = "รอบตัด / ค่าคงที่ / สวิตช์ (${doc.constants.size + doc.flags.size} รายการ)"
                setTextColor(Color.parseColor("#FBBF24"))
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
            })
            dropdownListHost.addView(rowConst)
        }

        dropdownScrim.visibility = View.VISIBLE
        dropdownCard.visibility = View.VISIBLE
    }

    private fun hideTableDropdown() {
        dropdownScrim.visibility = View.GONE
        dropdownCard.visibility = View.GONE
    }

    // =========================================================================
    // Editing Actions (-1%, +1%, Exact Value, Undo, Redo)
    // =========================================================================
    private fun applyRangePercent(pct: Double) {
        val bin = RemapSession.binBytes ?: return
        val tbl = currentTable() ?: return
        RemapSession.pushUndo()
        BinEditor.adjustRangePercent(bin, tbl, selR1, selR2, selC1, selC2, pct)
        gridView.invalidate()
        minimapView.invalidate()
        refreshTopBarState()
        refreshBottomBar()
    }

    private fun applyRangeDelta(delta: Double) {
        val bin = RemapSession.binBytes ?: return
        val tbl = currentTable() ?: return
        RemapSession.pushUndo()
        BinEditor.adjustRangeDelta(bin, tbl, selR1, selR2, selC1, selC2, delta)
        gridView.invalidate()
        minimapView.invalidate()
        refreshTopBarState()
        refreshBottomBar()
    }

    private fun applyRangeExact(value: Double) {
        val bin = RemapSession.binBytes ?: return
        val tbl = currentTable() ?: return
        RemapSession.pushUndo()
        BinEditor.setRangeValue(bin, tbl, selR1, selR2, selC1, selC2, value)
        gridView.invalidate()
        minimapView.invalidate()
        refreshTopBarState()
        refreshBottomBar()
    }

    private fun performUndo() {
        if (!RemapSession.undo()) return
        gridView.bind(RemapSession.binBytes, currentTable(), keepScroll = true)
        minimapView.invalidate()
        refreshTopBarState()
        refreshBottomBar()
        if (isFormulaMode) rebuildFormulaPage()
    }

    private fun performRedo() {
        if (!RemapSession.redo()) return
        gridView.bind(RemapSession.binBytes, currentTable(), keepScroll = true)
        minimapView.invalidate()
        refreshTopBarState()
        refreshBottomBar()
        if (isFormulaMode) rebuildFormulaPage()
    }

    private fun showEditValueDialog() {
        val bin = RemapSession.binBytes ?: return
        val tbl = currentTable() ?: return
        val cur = BinEditor.readTableValue(bin, tbl, selR1, selC1)
        val count = (abs(selR2 - selR1) + 1) * (abs(selC2 - selC1) + 1)

        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(String.format(Locale.US, "%.2f", cur))
            setSelection(text.length)
        }

        AlertDialog.Builder(this)
            .setTitle("ใส่ค่า (${tbl.title} • เลือก $count ช่อง)")
            .setMessage("เลือกแบบตั้งค่าตรง หรือเพิ่ม-ลดเป็น % / ตัวเลข")
            .setView(input)
            .setPositiveButton("ตั้งค่าตรง") { _, _ ->
                val v = input.text.toString().toDoubleOrNull() ?: return@setPositiveButton
                applyRangeExact(v)
            }
            .setNeutralButton("ปรับเป็น %") { _, _ ->
                val pct = input.text.toString().toDoubleOrNull() ?: return@setNeutralButton
                applyRangePercent(pct)
            }
            .setNegativeButton("บวก/ลบค่า") { _, _ ->
                val d = input.text.toString().toDoubleOrNull() ?: return@setNegativeButton
                applyRangeDelta(d)
            }
            .show()
    }

    // =========================================================================
    // Formula Mode ("สูตร" Quick Presets + Rev Limiters + Switches)
    // =========================================================================
    private fun rebuildFormulaPage() {
        formulaContentHost.removeAllViews()
        val bin = RemapSession.binBytes ?: return
        val doc = RemapSession.xdfDoc ?: return
        val tbl = currentTable()

        if (tbl != null) {
            formulaContentHost.addView(TextView(this).apply {
                text = "สูตรปรับไวสำหรับตาราง: ${tbl.title} (${tbl.rows}×${tbl.cols})"
                setTextColor(Color.parseColor("#38BDF8"))
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, dp(6))
            })

            val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            row1.addView(toolBtn("ทั้งตาราง +2%", "#13312E", "#2DD4BF", "#2DD4BF", 10, 11.5f) {
                RemapSession.pushUndo()
                BinEditor.adjustWholeTablePercent(bin, tbl, 2.0)
                refreshTopBarState()
                Toast.makeText(this, "ปรับทั้งตาราง +2% แล้ว", Toast.LENGTH_SHORT).show()
            }, lp)
            row1.addView(toolBtn("ทั้งตาราง -2%", "#331D14", "#FB923C", "#FB923C", 10, 11.5f) {
                RemapSession.pushUndo()
                BinEditor.adjustWholeTablePercent(bin, tbl, -2.0)
                refreshTopBarState()
                Toast.makeText(this, "ปรับทั้งตาราง -2% แล้ว", Toast.LENGTH_SHORT).show()
            }, lp)
            row1.addView(toolBtn("รอบปลาย +3%", "#172554", "#60A5FA", "#93C5FD", 10, 11.5f) {
                RemapSession.pushUndo()
                BinEditor.adjustRangePercent(bin, tbl, tbl.rows / 2, tbl.rows - 1, tbl.cols / 2, tbl.cols - 1, 3.0)
                refreshTopBarState()
                Toast.makeText(this, "ยกรอบปลาย +3% แล้ว", Toast.LENGTH_SHORT).show()
            }, lp)
            row1.addView(toolBtn("ทั้งตาราง -1.0°", "#2D1B2E", "#C084FC", "#E9D5FF", 10, 11.5f) {
                RemapSession.pushUndo()
                BinEditor.adjustRangeDelta(bin, tbl, 0, tbl.rows - 1, 0, tbl.cols - 1, -1.0)
                refreshTopBarState()
                Toast.makeText(this, "ลดทั้งตาราง -1.0 แล้ว", Toast.LENGTH_SHORT).show()
            }, lp)
            row1.addView(toolBtn("ตั้งช่องที่เลือก = 0", "#3B1219", "#F87171", "#FECACA", 10, 11f) {
                applyRangeExact(0.0)
                Toast.makeText(this, "ตั้งช่องที่เลือกเป็น 0 แล้ว", Toast.LENGTH_SHORT).show()
            }, lp)
            formulaContentHost.addView(row1)
        }

        // Constants (e.g., Rev Limiters 1-5)
        if (doc.constants.isNotEmpty()) {
            val headRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(6))
            }
            headRow.addView(TextView(this).apply {
                text = "รอบตัด / ค่าคงที่ (${doc.constants.size} รายการ)"
                setTextColor(Color.parseColor("#FBBF24"))
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val revList = doc.constants.filter {
                it.title.contains("รอบตัด") || it.title.contains("rev", ignoreCase = true) || it.title.contains("limit", ignoreCase = true)
            }
            if (revList.size >= 2) {
                headRow.addView(toolBtn("ตั้งรอบตัดทุกช่องพร้อมกัน", "#38260E", "#FBBF24", "#FDE68A", 8, 11f) {
                    val input = EditText(this).apply {
                        inputType = InputType.TYPE_CLASS_NUMBER
                        setText("9800")
                    }
                    AlertDialog.Builder(this)
                        .setTitle("ตั้งรอบตัดพร้อมกัน (${revList.size} ช่อง)")
                        .setView(input)
                        .setPositiveButton("บันทึก") { _, _ ->
                            val target = input.text.toString().toDoubleOrNull() ?: return@setPositiveButton
                            RemapSession.pushUndo()
                            revList.forEach { c -> BinEditor.writeConstant(bin, c, target) }
                            refreshTopBarState()
                            rebuildFormulaPage()
                        }
                        .setNegativeButton("ยกเลิก", null)
                        .show()
                })
            }
            formulaContentHost.addView(headRow)

            doc.constants.take(30).forEach { c ->
                val cur = BinEditor.readConstant(bin, c)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = pillBg("#151B2B", "#26304A", 10)
                    setPadding(dp(10), dp(6), dp(8), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(5) }
                }
                row.addView(TextView(this).apply {
                    text = String.format(Locale.US, "%s   |   ค่าปัจจุบัน: %.1f  (@0x%06X)", c.title, cur, c.address)
                    setTextColor(Color.parseColor("#E2E8F0"))
                    textSize = 11.5f
                    typeface = Typeface.MONOSPACE
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(toolBtn("แก้ค่า", "#1E293B", "#38BDF8", "#38BDF8", 8, 11f) {
                    val input = EditText(this).apply {
                        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                        setText(String.format(Locale.US, "%.1f", cur))
                    }
                    AlertDialog.Builder(this)
                        .setTitle(c.title)
                        .setView(input)
                        .setPositiveButton("บันทึก") { _, _ ->
                            val nv = input.text.toString().toDoubleOrNull() ?: return@setPositiveButton
                            RemapSession.pushUndo()
                            BinEditor.writeConstant(bin, c, nv)
                            refreshTopBarState()
                            rebuildFormulaPage()
                        }
                        .setNegativeButton("ยกเลิก", null)
                        .show()
                })
                formulaContentHost.addView(row)
            }
        }

        // Flags (O2 / Switches)
        if (doc.flags.isNotEmpty()) {
            formulaContentHost.addView(TextView(this).apply {
                text = "สวิตช์เปิด-ปิด (${doc.flags.size} รายการ)"
                setTextColor(Color.parseColor("#34D399"))
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(10), 0, dp(6))
            })
            doc.flags.take(20).forEach { f ->
                val isOn = BinEditor.readFlag(bin, f)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = pillBg("#151B2B", "#26304A", 10)
                    setPadding(dp(10), dp(6), dp(8), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(5) }
                }
                row.addView(TextView(this).apply {
                    text = "${f.title}  :  ${if (isOn) "ON (เปิด)" else "OFF (ปิด)"}"
                    setTextColor(Color.parseColor(if (isOn) "#4ADE80" else "#F87171"))
                    textSize = 11.5f
                    typeface = Typeface.MONOSPACE
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(toolBtn(if (isOn) "ปิด OFF" else "เปิด ON", "#1E293B", "#475569", "#F8FAFC", 8, 11f) {
                    RemapSession.pushUndo()
                    BinEditor.writeFlag(bin, f, !isOn)
                    refreshTopBarState()
                    rebuildFormulaPage()
                })
                formulaContentHost.addView(row)
            }
        }
    }

    // =========================================================================
    // More Menu (Open .BIN / Open .XDF / BIN Diff / Save .BIN)
    // =========================================================================
    private fun showMoreMenu() {
        val items = arrayOf(
            "1. เปิดไฟล์ .BIN (256 KB Click 160)",
            "2. เปิดไฟล์ .XDF (ตารางจูน TunerPro)",
            "3. เทียบไฟล์ .BIN 2 ไฟล์ (หา Diff / Checksum)",
            "4. บันทึกไฟล์ .BIN ที่แก้แล้วลง Downloads",
            "5. รีเซ็ตกลับโหมดตัวอย่าง 35×29"
        )
        AlertDialog.Builder(this)
            .setTitle("จัดการไฟล์จูน K2SF-T01")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> pickBinLauncher.launch(arrayOf("*/*"))
                    1 -> pickXdfLauncher.launch(arrayOf("*/*"))
                    2 -> {
                        if (RemapSession.isDemoMode) {
                            Toast.makeText(this, "กรุณาเปิดไฟล์ .BIN จริงข้อ 1 ก่อนเทียบครับ", Toast.LENGTH_SHORT).show()
                        } else {
                            pickDiffBinLauncher.launch(arrayOf("*/*"))
                        }
                    }
                    3 -> saveBinToDownloads()
                    4 -> {
                        RemapSession.binBytes = null
                        RemapSession.xdfDoc = null
                        RemapSession.ensureDemoWorkspace()
                        bindActiveTable(0)
                    }
                }
            }
            .show()
    }

    private fun loadBinUri(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            val ok = bytes.size == HondaKline.EXPECTED_BIN_SIZE
            RemapSession.loadRealBin(bytes, if (ok) "BIN 256KB" else "BIN ${bytes.size}B")
            tvSubBanner.text = "ⓘ โหลด .BIN สำเร็จ (${bytes.size} ไบต์) • หากยังไม่ได้เปิด .XDF ให้กด ••• เลือกข้อ 2"
            bindActiveTable(activeTableIndex)
            Toast.makeText(this, "เปิดไฟล์ .BIN สำเร็จ (${bytes.size} ไบต์)", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "เปิด .BIN ไม่ได้: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadXdfUri(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            val res = XdfParser.parse(bytes)
            if (res.isFailure) {
                AlertDialog.Builder(this)
                    .setTitle("เปิดไฟล์ .XDF ไม่ได้")
                    .setMessage("${res.exceptionOrNull()?.message}\n\nหากไฟล์ .xdf ถูกล็อกเข้ารหัส สามารถส่งตาราง Address จาก TunerPro มาฝังลงแอปแทนได้ครับ")
                    .setPositiveButton("ตกลง", null)
                    .show()
                return
            }
            val doc = res.getOrThrow()
            RemapSession.loadRealXdf(doc)
            tvSubBanner.text = "ⓘ โหลด .XDF สำเร็จ: ${doc.title} (${doc.tables.size} ตาราง)"
            bindActiveTable(0)
        } catch (e: Exception) {
            Toast.makeText(this, "เปิด .XDF ไม่ได้: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun runBinDiff(uri: Uri) {
        val binA = RemapSession.binBytes ?: return
        try {
            val binB = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            val report = BinEditor.diffBins(binA, binB, 100)
            val tv = TextView(this).apply {
                text = report
                typeface = Typeface.MONOSPACE
                textSize = 11f
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            val sc = ScrollView(this).apply { addView(tv) }
            AlertDialog.Builder(this)
                .setTitle("ผลเทียบไฟล์ .BIN (Diff)")
                .setView(sc)
                .setPositiveButton("ปิด", null)
                .show()
        } catch (e: Exception) {
            Toast.makeText(this, "เทียบไฟล์ไม่ได้: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun saveBinToDownloads() {
        val bin = RemapSession.binBytes ?: return
        if (RemapSession.isDemoMode) {
            Toast.makeText(this, "ตอนนี้อยู่ในโหมดตัวอย่าง • กด ••• เพื่อเปิดไฟล์ .BIN จริงก่อนบันทึกครับ", Toast.LENGTH_LONG).show()
            return
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "K2SF_Tuned_$stamp.bin"
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/K2SF_Monitor")
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("สร้างไฟล์ไม่ได้")
                contentResolver.openOutputStream(uri)?.use { it.write(bin) }
            } else {
                val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "K2SF_Monitor")
                dir.mkdirs()
                File(dir, fileName).writeBytes(bin)
            }
            tvSubBanner.text = "✓ บันทึกสำเร็จ: Downloads/K2SF_Monitor/$fileName (อย่าลืมทำ Checksum ก่อนแฟลชลงกล่อง)"
            Toast.makeText(this, "บันทึก $fileName แล้ว", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "บันทึกไม่สำเร็จ: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}

// =========================================================================
// ตารางจูน 2D Pan + Sticky Headers + Multi-Cell Select + Blue-Amber Heatmap
// =========================================================================
class ProMapGridView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dpf(v: Float): Float = v * density

    var binRef: ByteArray? = null
    var tableRef: XdfTable? = null
    var multiSelectMode = false

    var scrollXOff = 0f
    var scrollYOff = 0f

    var selR1 = 0
    var selR2 = 0
    var selC1 = 0
    var selC2 = 0

    private var liveRow = -1
    private var liveCol = -1

    private var rowHeaderW = dpf(42f)
    private var colHeaderH = dpf(22f)
    private var cellW = dpf(38f)
    private var cellH = dpf(20f)

    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downX = 0f
    private var downY = 0f
    private var anchorR = 0
    private var anchorC = 0
    private var isDragging = false

    var onSelectionChanged: ((Int, Int, Int, Int) -> Unit)? = null
    var onViewportChanged: (() -> Unit)? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpf(0.8f)
        color = Color.parseColor("#101524")
    }
    private val selFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(65, 56, 189, 248)
    }
    private val selBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpf(2f)
        color = Color.parseColor("#38BDF8")
    }
    private val liveBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpf(2.2f)
        color = Color.parseColor("#22C55E")
    }
    private val headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val cellTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = Color.parseColor("#F8FAFC")
    }

    fun setCompactMode(compact: Boolean) {
        if (compact) {
            rowHeaderW = dpf(40f); colHeaderH = dpf(20f)
            cellW = dpf(36f); cellH = dpf(19f)
            cellTextPaint.textSize = dpf(9.5f)
            headerTextPaint.textSize = dpf(9.2f)
        } else {
            rowHeaderW = dpf(48f); colHeaderH = dpf(26f)
            cellW = dpf(52f); cellH = dpf(27f)
            cellTextPaint.textSize = dpf(11.5f)
            headerTextPaint.textSize = dpf(10.5f)
        }
        clampScroll()
        invalidate()
    }

    fun bind(bin: ByteArray?, table: XdfTable?, keepScroll: Boolean = false) {
        binRef = bin
        tableRef = table
        if (!keepScroll) {
            scrollXOff = 0f; scrollYOff = 0f
            selR1 = 0; selR2 = 0; selC1 = 0; selC2 = 0
        }
        clampScroll()
        invalidate()
    }

    fun contentWidth(): Float = (tableRef?.cols ?: 1) * cellW
    fun contentHeight(): Float = (tableRef?.rows ?: 1) * cellH
    fun viewportWidth(): Float = (width - rowHeaderW).coerceAtLeast(1f)
    fun viewportHeight(): Float = (height - colHeaderH).coerceAtLeast(1f)

    fun visibleRowsCount(): Int {
        val tbl = tableRef ?: return 0
        return min(tbl.rows, (viewportHeight() / cellH).toInt().coerceAtLeast(1))
    }

    fun visibleColsCount(): Int {
        val tbl = tableRef ?: return 0
        return min(tbl.cols, (viewportWidth() / cellW).toInt().coerceAtLeast(1))
    }

    fun scrollToFraction(fx: Float, fy: Float) {
        val maxX = (contentWidth() - viewportWidth()).coerceAtLeast(0f)
        val maxY = (contentHeight() - viewportHeight()).coerceAtLeast(0f)
        scrollXOff = (fx * contentWidth() - viewportWidth() / 2f).coerceIn(0f, maxX)
        scrollYOff = (fy * contentHeight() - viewportHeight() / 2f).coerceIn(0f, maxY)
        onViewportChanged?.invoke()
        invalidate()
    }

    private fun clampScroll() {
        val maxX = (contentWidth() - viewportWidth()).coerceAtLeast(0f)
        val maxY = (contentHeight() - viewportHeight()).coerceAtLeast(0f)
        scrollXOff = scrollXOff.coerceIn(0f, maxX)
        scrollYOff = scrollYOff.coerceIn(0f, maxY)
    }

    private fun parseAxisNumber(label: String): Double? {
        val s = label.trim().lowercase(Locale.US).replace("%", "")
        return if (s.endsWith("k")) {
            s.dropLast(1).toDoubleOrNull()?.times(1000.0)
        } else {
            s.toDoubleOrNull()
        }
    }

    fun updateLiveTracer(rpm: Int, tps: Double) {
        val tbl = tableRef ?: return
        var bestR = -1; var bestRDiff = Double.MAX_VALUE
        for (r in 0 until tbl.rows) {
            val v = parseAxisNumber(tbl.yLabels.getOrNull(r) ?: "") ?: continue
            val d = abs(v - rpm)
            if (d < bestRDiff) { bestRDiff = d; bestR = r }
        }
        var bestC = -1; var bestCDiff = Double.MAX_VALUE
        for (c in 0 until tbl.cols) {
            val v = parseAxisNumber(tbl.xLabels.getOrNull(c) ?: "") ?: continue
            val d = abs(v - tps)
            if (d < bestCDiff) { bestCDiff = d; bestC = c }
        }
        if (bestR != liveRow || bestC != liveCol) {
            liveRow = bestR; liveCol = bestC
            invalidate()
        }
    }

    private fun hitCell(x: Float, y: Float): Pair<Int, Int>? {
        val tbl = tableRef ?: return null
        if (x < rowHeaderW || y < colHeaderH) return null
        val c = ((x - rowHeaderW + scrollXOff) / cellW).toInt()
        val r = ((y - colHeaderH + scrollYOff) / cellH).toInt()
        return if (r in 0 until tbl.rows && c in 0 until tbl.cols) Pair(r, c) else null
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val tbl = tableRef ?: return false
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y
                lastTouchX = event.x; lastTouchY = event.y
                isDragging = false
                if (multiSelectMode) {
                    hitCell(event.x, event.y)?.let { (r, c) ->
                        anchorR = r; anchorC = c
                        selR1 = r; selR2 = r; selC1 = c; selC2 = c
                        onSelectionChanged?.invoke(selR1, selR2, selC1, selC2)
                        invalidate()
                    }
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastTouchX
                val dy = event.y - lastTouchY
                if (abs(event.x - downX) > dpf(8f) || abs(event.y - downY) > dpf(8f)) {
                    isDragging = true
                }
                if (multiSelectMode) {
                    hitCell(event.x, event.y)?.let { (r, c) ->
                        selR1 = min(anchorR, r)
                        selR2 = max(anchorR, r)
                        selC1 = min(anchorC, c)
                        selC2 = max(anchorC, c)
                        onSelectionChanged?.invoke(selR1, selR2, selC1, selC2)
                        invalidate()
                    }
                } else {
                    scrollXOff -= dx
                    scrollYOff -= dy
                    clampScroll()
                    onViewportChanged?.invoke()
                    invalidate()
                }
                lastTouchX = event.x; lastTouchY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!isDragging && !multiSelectMode) {
                    hitCell(event.x, event.y)?.let { (r, c) ->
                        selR1 = r; selR2 = r; selC1 = c; selC2 = c
                        onSelectionChanged?.invoke(selR1, selR2, selC1, selC2)
                        invalidate()
                        performClick()
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    fun heatColor(norm: Float): Int {
        val t = norm.coerceIn(0f, 1f)
        fun lerp(c1: Int, c2: Int, f: Float): Int = Color.rgb(
            (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * f).toInt(),
            (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * f).toInt(),
            (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * f).toInt()
        )
        val cLow = Color.parseColor("#1D274C")
        val cMid1 = Color.parseColor("#353F63")
        val cMid2 = Color.parseColor("#734C36")
        val cHigh = Color.parseColor("#9E5E2D")
        return when {
            t < 0.35f -> lerp(cLow, cMid1, t / 0.35f)
            t < 0.70f -> lerp(cMid1, cMid2, (t - 0.35f) / 0.35f)
            else -> lerp(cMid2, cHigh, (t - 0.70f) / 0.30f)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bin = binRef ?: return
        val tbl = tableRef ?: return
        clampScroll()

        // Find min/max for heatmap scale
        var minV = Double.MAX_VALUE
        var maxV = -Double.MAX_VALUE
        for (r in 0 until tbl.rows) {
            for (c in 0 until tbl.cols) {
                val v = BinEditor.readTableValue(bin, tbl, r, c)
                if (v < minV) minV = v
                if (v > maxV) maxV = v
            }
        }
        val span = (maxV - minV).let { if (it < 1e-6) 1.0 else it }

        val firstCol = (scrollXOff / cellW).toInt().coerceIn(0, tbl.cols - 1)
        val lastCol = ((scrollXOff + viewportWidth()) / cellW).toInt().coerceIn(0, tbl.cols - 1)
        val firstRow = (scrollYOff / cellH).toInt().coerceIn(0, tbl.rows - 1)
        val lastRow = ((scrollYOff + viewportHeight()) / cellH).toInt().coerceIn(0, tbl.rows - 1)

        // 1. Draw Visible Cells (clipped inside data area)
        canvas.save()
        canvas.clipRect(rowHeaderW, colHeaderH, width.toFloat(), height.toFloat())
        for (r in firstRow..lastRow) {
            val top = colHeaderH + r * cellH - scrollYOff
            val textY = top + cellH * 0.68f
            for (c in firstCol..lastCol) {
                val left = rowHeaderW + c * cellW - scrollXOff
                val v = BinEditor.readTableValue(bin, tbl, r, c)
                val t = ((v - minV) / span).toFloat()

                bgPaint.color = heatColor(t)
                canvas.drawRect(left, top, left + cellW, top + cellH, bgPaint)
                canvas.drawRect(left, top, left + cellW, top + cellH, borderPaint)

                if (r in selR1..selR2 && c in selC1..selC2) {
                    canvas.drawRect(left, top, left + cellW, top + cellH, selFillPaint)
                }

                val txt = when {
                    abs(v) >= 100.0 -> String.format(Locale.US, "%.0f", v)
                    else -> String.format(Locale.US, "%.1f", v)
                }
                canvas.drawText(txt, left + cellW / 2f, textY, cellTextPaint)
            }
        }

        // Selection Rectangle Outline
        val sLeft = rowHeaderW + selC1 * cellW - scrollXOff
        val sTop = colHeaderH + selR1 * cellH - scrollYOff
        val sRight = rowHeaderW + (selC2 + 1) * cellW - scrollXOff
        val sBottom = colHeaderH + (selR2 + 1) * cellH - scrollYOff
        canvas.drawRect(sLeft + 1f, sTop + 1f, sRight - 1f, sBottom - 1f, selBorderPaint)

        // Live Tracer Box
        if (liveRow in 0 until tbl.rows && liveCol in 0 until tbl.cols) {
            val lLeft = rowHeaderW + liveCol * cellW - scrollXOff
            val lTop = colHeaderH + liveRow * cellH - scrollYOff
            canvas.drawRect(lLeft + 1.5f, lTop + 1.5f, lLeft + cellW - 1.5f, lTop + cellH - 1.5f, liveBorderPaint)
        }
        canvas.restore()

        // 2. Sticky Top Column Headers (TPS)
        canvas.save()
        canvas.clipRect(rowHeaderW, 0f, width.toFloat(), colHeaderH)
        for (c in firstCol..lastCol) {
            val left = rowHeaderW + c * cellW - scrollXOff
            val isSel = c in selC1..selC2
            bgPaint.color = if (isSel) Color.parseColor("#1D2A45") else Color.parseColor("#101626")
            canvas.drawRect(left, 0f, left + cellW, colHeaderH, bgPaint)
            headerTextPaint.color = if (isSel) Color.parseColor("#38BDF8") else Color.parseColor("#94A3B8")
            canvas.drawText(tbl.xLabels.getOrNull(c) ?: c.toString(), left + cellW / 2f, colHeaderH * 0.72f, headerTextPaint)
        }
        canvas.restore()

        // 3. Sticky Left Row Headers (RPM)
        canvas.save()
        canvas.clipRect(0f, colHeaderH, rowHeaderW, height.toFloat())
        for (r in firstRow..lastRow) {
            val top = colHeaderH + r * cellH - scrollYOff
            val isSel = r in selR1..selR2
            bgPaint.color = if (isSel) Color.parseColor("#1D2A45") else Color.parseColor("#101626")
            canvas.drawRect(0f, top, rowHeaderW, top + cellH, bgPaint)
            headerTextPaint.color = if (isSel) Color.parseColor("#38BDF8") else Color.parseColor("#94A3B8")
            canvas.drawText(tbl.yLabels.getOrNull(r) ?: r.toString(), rowHeaderW / 2f, top + cellH * 0.68f, headerTextPaint)
        }
        canvas.restore()

        // 4. Sticky Top-Left Corner ("RPM")
        bgPaint.color = Color.parseColor("#101626")
        canvas.drawRect(0f, 0f, rowHeaderW, colHeaderH, bgPaint)
        headerTextPaint.color = Color.parseColor("#94A3B8")
        canvas.drawText("RPM", rowHeaderW / 2f, colHeaderH * 0.72f, headerTextPaint)
    }
}

// =========================================================================
// แผนที่ย่อ (Minimap) มุมขวาบน แตะเพื่อเลื่อนมุมมองตารางได้ทันที
// =========================================================================
class MapMinimapView(
    context: Context,
    private val grid: ProMapGridView
) : View(context) {

    private val density = resources.displayMetrics.density
    private fun dpf(v: Float): Float = v * density

    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val viewBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpf(1.6f)
        color = Color.WHITE
    }
    private val boxRect = RectF()

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val fx = (event.x / width.toFloat()).coerceIn(0f, 1f)
                val fy = (event.y / height.toFloat()).coerceIn(0f, 1f)
                grid.scrollToFraction(fx, fy)
                invalidate()
                if (event.action == MotionEvent.ACTION_DOWN) performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bin = grid.binRef ?: return
        val tbl = grid.tableRef ?: return
        val pad = dpf(3f)
        val w = (width - pad * 2f).coerceAtLeast(1f)
        val h = (height - pad * 2f).coerceAtLeast(1f)

        var minV = Double.MAX_VALUE
        var maxV = -Double.MAX_VALUE
        for (r in 0 until tbl.rows) {
            for (c in 0 until tbl.cols) {
                val v = BinEditor.readTableValue(bin, tbl, r, c)
                if (v < minV) minV = v
                if (v > maxV) maxV = v
            }
        }
        val span = (maxV - minV).let { if (it < 1e-6) 1.0 else it }

        val cw = w / tbl.cols.toFloat()
        val ch = h / tbl.rows.toFloat()
        for (r in 0 until tbl.rows) {
            for (c in 0 until tbl.cols) {
                val v = BinEditor.readTableValue(bin, tbl, r, c)
                cellPaint.color = grid.heatColor(((v - minV) / span).toFloat())
                canvas.drawRect(pad + c * cw, pad + r * ch, pad + (c + 1) * cw + 0.5f, pad + (r + 1) * ch + 0.5f, cellPaint)
            }
        }

        // Draw current viewport rectangle
        val totalW = grid.contentWidth().coerceAtLeast(1f)
        val totalH = grid.contentHeight().coerceAtLeast(1f)
        val leftF = (grid.scrollXOff / totalW).coerceIn(0f, 1f)
        val topF = (grid.scrollYOff / totalH).coerceIn(0f, 1f)
        val widthF = (grid.viewportWidth() / totalW).coerceIn(0.08f, 1f)
        val heightF = (grid.viewportHeight() / totalH).coerceIn(0.08f, 1f)

        boxRect.set(
            pad + leftF * w,
            pad + topF * h,
            pad + min(1f, leftF + widthF) * w,
            pad + min(1f, topF + heightF) * h
        )
        canvas.drawRoundRect(boxRect, dpf(2f), dpf(2f), viewBoxPaint)
    }
}
