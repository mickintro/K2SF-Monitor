package com.k2sf.flashtool

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * แปลรหัสข้อผิดพลาด (DTC) ระบบหัวฉีด Honda PGM-FI เป็นภาษาไทย
 */
object HondaDtcDictionary {
    fun describe(main: Int, sub: Int): String = when (main) {
        1 -> "เซ็นเซอร์แรงดันไอดี (MAP) ผิดปกติ [$main-$sub]"
        7 -> "เซ็นเซอร์อุณหภูมิน้ำหล่อเย็น (ECT) ผิดปกติ [$main-$sub]"
        8 -> "เซ็นเซอร์ตำแหน่งลิ้นเร่ง (TPS) ผิดปกติ [$main-$sub]"
        9 -> "เซ็นเซอร์อุณหภูมิอากาศเข้า (IAT) ผิดปกติ [$main-$sub]"
        11 -> "เซ็นเซอร์ความเร็วรถ (VS / Speed) ผิดปกติ [$main-$sub]"
        12 -> "วงจรหัวฉีดน้ำมันเชื้อเพลิง (Injector) ผิดปกติ [$main-$sub]"
        21 -> "เซ็นเซอร์ออกซิเจนท่อไอเสีย (O2 Sensor) ผิดปกติ [$main-$sub]"
        29 -> "วาล์วควบคุมรอบเดินเบา (IACV) ผิดปกติ [$main-$sub]"
        33 -> "หน่วยความจำ EEPROM ในกล่อง ECM ผิดปกติ [$main-$sub]"
        52 -> "เซ็นเซอร์ตำแหน่งเพลาข้อเหวี่ยง (CKP) ผิดปกติ [$main-$sub]"
        54 -> "เซ็นเซอร์ตรวจจับการเอียงรถ (Bank Angle) ผิดปกติ [$main-$sub]"
        67 -> "เซ็นเซอร์ออกซิเจน / ระบบทำความร้อน O2 ผิดปกติ [$main-$sub]"
        86 -> "การสื่อสารเรือนไมล์ / สัญญาณความเร็วผิดปกติ [$main-$sub]"
        else -> "รหัสข้อผิดพลาดระบบ PGM-FI [$main-$sub]"
    }
}

data class XdfTable(
    val title: String,
    val address: Int,
    val rows: Int,
    val cols: Int,
    val elementBits: Int,
    val isSigned: Boolean,
    val isLsbFirst: Boolean,
    val equation: String,
    val xLabels: List<String>,
    val yLabels: List<String>
)

data class XdfConstant(
    val title: String,
    val address: Int,
    val elementBits: Int,
    val isSigned: Boolean,
    val isLsbFirst: Boolean,
    val equation: String
)

data class XdfFlag(
    val title: String,
    val address: Int,
    val mask: Int
)

data class XdfDocument(
    val title: String,
    val tables: List<XdfTable>,
    val constants: List<XdfConstant>,
    val flags: List<XdfFlag>
)

/**
 * ตัวคำนวณสมการ Conversion ของ TunerPro XDF เช่น X*0.003906, (X*0.5)-64, 7500000/X
 */
class XdfMathEvaluator(private val expr: String, private val xVal: Double) {
    private var pos = 0

    fun eval(): Double {
        return try {
            val v = parseExpression()
            if (v.isFinite()) v else Double.NaN
        } catch (_: Exception) {
            xVal
        }
    }

    private fun skipWs() {
        while (pos < expr.length && expr[pos].isWhitespace()) pos++
    }

    private fun parseExpression(): Double {
        var left = parseTerm()
        while (true) {
            skipWs()
            if (pos >= expr.length) break
            when (expr[pos]) {
                '+' -> { pos++; left += parseTerm() }
                '-' -> { pos++; left -= parseTerm() }
                else -> break
            }
        }
        return left
    }

    private fun parseTerm(): Double {
        var left = parseFactor()
        while (true) {
            skipWs()
            if (pos >= expr.length) break
            when (expr[pos]) {
                '*' -> { pos++; left *= parseFactor() }
                '/' -> {
                    pos++
                    val r = parseFactor()
                    left = if (r == 0.0) Double.NaN else left / r
                }
                else -> break
            }
        }
        return left
    }

    private fun parseFactor(): Double {
        skipWs()
        if (pos >= expr.length) return 0.0
        val ch = expr[pos]
        if (ch == '+') { pos++; return parseFactor() }
        if (ch == '-') { pos++; return -parseFactor() }
        if (ch == '(') {
            pos++
            val v = parseExpression()
            skipWs()
            if (pos < expr.length && expr[pos] == ')') pos++
            return v
        }
        if (ch == 'X' || ch == 'x') {
            pos++
            return xVal
        }
        val start = pos
        while (pos < expr.length && (expr[pos].isDigit() || expr[pos] == '.')) pos++
        if (pos < expr.length && (expr[pos] == 'e' || expr[pos] == 'E')) {
            pos++
            if (pos < expr.length && (expr[pos] == '+' || expr[pos] == '-')) pos++
            while (pos < expr.length && expr[pos].isDigit()) pos++
        }
        return expr.substring(start, pos).toDoubleOrNull() ?: 0.0
    }

    companion object {
        fun evaluate(equation: String, rawValue: Double): Double {
            val clean = equation.trim()
            if (clean.isEmpty() || clean.equals("X", ignoreCase = true)) return rawValue
            return XdfMathEvaluator(clean, rawValue).eval()
        }

        fun solveRawForTarget(target: Double, equation: String, bits: Int, signed: Boolean): Int {
            val minRaw = when {
                bits <= 8 && signed -> -128
                bits <= 8 -> 0
                signed -> -32768
                else -> 0
            }
            val maxRaw = when {
                bits <= 8 && signed -> 127
                bits <= 8 -> 255
                signed -> 32767
                else -> 65535
            }

            val clean = equation.trim()
            if (clean.isEmpty() || clean.equals("X", ignoreCase = true)) {
                return target.toInt().coerceIn(minRaw, maxRaw)
            }

            var lo = minRaw
            if (!evaluate(clean, lo.toDouble()).isFinite() && lo < maxRaw) lo++
            val hi = maxRaw

            val p1 = (lo + (hi - lo) / 4).coerceIn(lo, hi)
            val p2 = (lo + (hi - lo) * 3 / 4).coerceIn(lo, hi)
            val v1 = evaluate(clean, p1.toDouble())
            val v2 = evaluate(clean, p2.toDouble())
            val increasing = !v1.isFinite() || !v2.isFinite() || v2 >= v1

            var low = lo
            var high = hi
            while (low <= high) {
                val mid = (low + high) ushr 1
                val mv = evaluate(clean, mid.toDouble())
                if (!mv.isFinite()) {
                    low = mid + 1
                    continue
                }
                if (increasing) {
                    if (mv < target) low = mid + 1 else high = mid - 1
                } else {
                    if (mv > target) low = mid + 1 else high = mid - 1
                }
            }

            var best = low.coerceIn(lo, hi)
            var bestErr = abs(evaluate(clean, best.toDouble()) - target)
            for (cand in listOf(best - 1, best + 1)) {
                if (cand in lo..hi) {
                    val cv = evaluate(clean, cand.toDouble())
                    if (cv.isFinite()) {
                        val err = abs(cv - target)
                        if (err < bestErr) {
                            bestErr = err
                            best = cand
                        }
                    }
                }
            }
            return best
        }
    }
}

/**
 * ตัวอ่านไฟล์ TunerPro .xdf (XML ไม่เข้ารหัส) เพื่อดึงตารางจูน ปลดรอบ และสวิตช์
 */
object XdfParser {

    private fun parseNum(raw: String?, defaultVal: Int = 0): Int {
        val s = raw?.trim() ?: return defaultVal
        if (s.isEmpty()) return defaultVal
        return try {
            if (s.startsWith("0x", ignoreCase = true)) {
                s.substring(2).toLong(16).toInt()
            } else {
                s.toLong().toInt()
            }
        } catch (_: Exception) {
            defaultVal
        }
    }

    private fun firstTagText(parent: Element, tag: String): String {
        val list = parent.getElementsByTagName(tag)
        return if (list.length > 0) list.item(0).textContent?.trim() ?: "" else ""
    }

    private fun parseAxisLabels(axisEl: Element?, count: Int): List<String> {
        val labels = MutableList(count) { it.toString() }
        if (axisEl == null) return labels
        val nodes = axisEl.getElementsByTagName("LABEL")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val idx = parseNum(el.getAttribute("index"), -1)
            val value = el.getAttribute("value")?.trim() ?: ""
            if (idx in 0 until count && value.isNotEmpty()) {
                labels[idx] = value
            }
        }
        return labels
    }

    fun parse(bytes: ByteArray): Result<XdfDocument> {
        val headerSample = String(bytes, 0, min(bytes.size, 256), Charsets.UTF_8)
        if (!headerSample.contains("<XDFFORMAT", ignoreCase = true) && !headerSample.contains("<?xml", ignoreCase = true)) {
            return Result.failure(
                IllegalArgumentException("ไฟล์ .xdf นี้ถูกเข้ารหัส (Encrypted) หรือไม่ใช่ XML มาตรฐานของ TunerPro")
            )
        }

        return try {
            val factory = DocumentBuilderFactory.newInstance()
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
            doc.documentElement.normalize()

            val headerNodes = doc.getElementsByTagName("XDFHEADER")
            val docTitle = if (headerNodes.length > 0) {
                firstTagText(headerNodes.item(0) as Element, "deftitle").ifEmpty { "XDF Loaded" }
            } else "XDF Loaded"

            // 1. Parse Tables
            val tables = mutableListOf<XdfTable>()
            val tableNodes = doc.getElementsByTagName("XDFTABLE")
            for (i in 0 until tableNodes.length) {
                val tEl = tableNodes.item(i) as? Element ?: continue
                val title = firstTagText(tEl, "title").ifEmpty { "Table #${i + 1}" }

                var xAxis: Element? = null
                var yAxis: Element? = null
                var zAxis: Element? = null
                val axes = tEl.getElementsByTagName("XDFAXIS")
                for (a in 0 until axes.length) {
                    val ax = axes.item(a) as? Element ?: continue
                    when (ax.getAttribute("id").lowercase(Locale.US)) {
                        "x" -> xAxis = ax
                        "y" -> yAxis = ax
                        "z" -> zAxis = ax
                    }
                }
                if (zAxis == null) continue

                val embList = zAxis.getElementsByTagName("EMBEDDEDDATA")
                if (embList.length == 0) continue
                val emb = embList.item(0) as Element

                val address = parseNum(emb.getAttribute("mmedaddress"), -1)
                if (address < 0) continue

                val bits = parseNum(emb.getAttribute("mmedelementsizebits"), 8).coerceIn(8, 16)
                val flags = parseNum(emb.getAttribute("mmedtypeflags"), 0)
                val isSigned = (flags and 0x01) != 0
                val isLsb = (flags and 0x02) != 0

                val cols = max(
                    parseNum(emb.getAttribute("mmedcolcount"), 0),
                    xAxis?.let { parseNum(firstTagText(it, "indexcount"), 0) } ?: 0
                ).coerceAtLeast(1)

                val rows = max(
                    parseNum(emb.getAttribute("mmedrowcount"), 0),
                    yAxis?.let { parseNum(firstTagText(it, "indexcount"), 0) } ?: 0
                ).coerceAtLeast(1)

                val mathNodes = zAxis.getElementsByTagName("MATH")
                val eq = if (mathNodes.length > 0) {
                    (mathNodes.item(0) as Element).getAttribute("equation").ifBlank { "X" }
                } else "X"

                tables.add(
                    XdfTable(
                        title = title,
                        address = address,
                        rows = rows,
                        cols = cols,
                        elementBits = bits,
                        isSigned = isSigned,
                        isLsbFirst = isLsb,
                        equation = eq,
                        xLabels = parseAxisLabels(xAxis, cols),
                        yLabels = parseAxisLabels(yAxis, rows)
                    )
                )
            }

            // 2. Parse Constants (e.g., Rev Limiters, Idle, Scalar settings)
            val constants = mutableListOf<XdfConstant>()
            val constNodes = doc.getElementsByTagName("XDFCONSTANT")
            for (i in 0 until constNodes.length) {
                val cEl = constNodes.item(i) as? Element ?: continue
                val title = firstTagText(cEl, "title").ifEmpty { "Constant #${i + 1}" }
                val embList = cEl.getElementsByTagName("EMBEDDEDDATA")
                if (embList.length == 0) continue
                val emb = embList.item(0) as Element
                val address = parseNum(emb.getAttribute("mmedaddress"), -1)
                if (address < 0) continue

                val bits = parseNum(emb.getAttribute("mmedelementsizebits"), 16).coerceIn(8, 16)
                val flags = parseNum(emb.getAttribute("mmedtypeflags"), 0)
                val mathNodes = cEl.getElementsByTagName("MATH")
                val eq = if (mathNodes.length > 0) {
                    (mathNodes.item(0) as Element).getAttribute("equation").ifBlank { "X" }
                } else "X"

                constants.add(
                    XdfConstant(
                        title = title,
                        address = address,
                        elementBits = bits,
                        isSigned = (flags and 0x01) != 0,
                        isLsbFirst = (flags and 0x02) != 0,
                        equation = eq
                    )
                )
            }

            // 3. Parse Flags (O2 / Switches)
            val flagList = mutableListOf<XdfFlag>()
            val flagNodes = doc.getElementsByTagName("XDFFLAG")
            for (i in 0 until flagNodes.length) {
                val fEl = flagNodes.item(i) as? Element ?: continue
                val title = firstTagText(fEl, "title").ifEmpty { "Flag #${i + 1}" }
                val embList = fEl.getElementsByTagName("EMBEDDEDDATA")
                if (embList.length == 0) continue
                val emb = embList.item(0) as Element
                val address = parseNum(emb.getAttribute("mmedaddress"), -1)
                if (address < 0) continue
                val mask = parseNum(firstTagText(fEl, "mask"), 0x01)
                flagList.add(XdfFlag(title, address, mask))
            }

            Result.success(XdfDocument(docTitle, tables, constants, flagList))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

/**
 * ตัวอ่าน-เขียนค่าในไฟล์ .bin (256 KB) และเครื่องมือเทียบไฟล์ (BIN Diff)
 */
object BinEditor {

    fun readRaw(bin: ByteArray, addr: Int, bits: Int, signed: Boolean, lsbFirst: Boolean): Int {
        val byteLen = if (bits <= 8) 1 else 2
        if (addr < 0 || addr + byteLen > bin.size) return 0
        return if (byteLen == 1) {
            val u = bin[addr].toInt() and 0xFF
            if (signed && u >= 128) u - 256 else u
        } else {
            val b0 = bin[addr].toInt() and 0xFF
            val b1 = bin[addr + 1].toInt() and 0xFF
            val u = if (lsbFirst) (b1 shl 8) or b0 else (b0 shl 8) or b1
            if (signed && u >= 32768) u - 65536 else u
        }
    }

    fun writeRaw(bin: ByteArray, addr: Int, bits: Int, signed: Boolean, lsbFirst: Boolean, value: Int) {
        val byteLen = if (bits <= 8) 1 else 2
        if (addr < 0 || addr + byteLen > bin.size) return
        if (byteLen == 1) {
            val clamped = if (signed) value.coerceIn(-128, 127) else value.coerceIn(0, 255)
            bin[addr] = (clamped and 0xFF).toByte()
        } else {
            val clamped = if (signed) value.coerceIn(-32768, 32767) else value.coerceIn(0, 65535)
            val hi = (clamped ushr 8) and 0xFF
            val lo = clamped and 0xFF
            if (lsbFirst) {
                bin[addr] = lo.toByte()
                bin[addr + 1] = hi.toByte()
            } else {
                bin[addr] = hi.toByte()
                bin[addr + 1] = lo.toByte()
            }
        }
    }

    fun cellAddress(table: XdfTable, row: Int, col: Int): Int {
        val byteLen = if (table.elementBits <= 8) 1 else 2
        return table.address + (row * table.cols + col) * byteLen
    }

    fun readTableValue(bin: ByteArray, table: XdfTable, row: Int, col: Int): Double {
        val addr = cellAddress(table, row, col)
        val raw = readRaw(bin, addr, table.elementBits, table.isSigned, table.isLsbFirst)
        return XdfMathEvaluator.evaluate(table.equation, raw.toDouble())
    }

    fun writeTableValue(bin: ByteArray, table: XdfTable, row: Int, col: Int, newValue: Double) {
        val addr = cellAddress(table, row, col)
        val raw = XdfMathEvaluator.solveRawForTarget(newValue, table.equation, table.elementBits, table.isSigned)
        writeRaw(bin, addr, table.elementBits, table.isSigned, table.isLsbFirst, raw)
    }

    fun adjustTablePercent(bin: ByteArray, table: XdfTable, row: Int, col: Int, percent: Double) {
        val cur = readTableValue(bin, table, row, col)
        writeTableValue(bin, table, row, col, cur * (1.0 + percent / 100.0))
    }

    fun adjustWholeTablePercent(bin: ByteArray, table: XdfTable, percent: Double) {
        for (r in 0 until table.rows) {
            for (c in 0 until table.cols) {
                adjustTablePercent(bin, table, r, c, percent)
            }
        }
    }

    fun adjustTableDelta(bin: ByteArray, table: XdfTable, row: Int, col: Int, delta: Double) {
        val cur = readTableValue(bin, table, row, col)
        writeTableValue(bin, table, row, col, cur + delta)
    }

    fun readConstant(bin: ByteArray, c: XdfConstant): Double {
        val raw = readRaw(bin, c.address, c.elementBits, c.isSigned, c.isLsbFirst)
        return XdfMathEvaluator.evaluate(c.equation, raw.toDouble())
    }

    fun writeConstant(bin: ByteArray, c: XdfConstant, newValue: Double) {
        val raw = XdfMathEvaluator.solveRawForTarget(newValue, c.equation, c.elementBits, c.isSigned)
        writeRaw(bin, c.address, c.elementBits, c.isSigned, c.isLsbFirst, raw)
    }

    fun readFlag(bin: ByteArray, f: XdfFlag): Boolean {
        if (f.address !in bin.indices) return false
        return ((bin[f.address].toInt() and 0xFF) and f.mask) != 0
    }

    fun writeFlag(bin: ByteArray, f: XdfFlag, enabled: Boolean) {
        if (f.address !in bin.indices) return
        val cur = bin[f.address].toInt() and 0xFF
        val next = if (enabled) (cur or f.mask) else (cur and f.mask.inv())
        bin[f.address] = (next and 0xFF).toByte()
    }

    fun diffBins(binA: ByteArray, binB: ByteArray, maxLines: Int = 80): String {
        val minLen = min(binA.size, binB.size)
        val diffs = mutableListOf<String>()
        var totalDiffs = 0
        for (i in 0 until minLen) {
            val a = binA[i].toInt() and 0xFF
            val b = binB[i].toInt() and 0xFF
            if (a != b) {
                totalDiffs++
                if (diffs.size < maxLines) {
                    diffs.add(String.format(Locale.US, "0x%06X : %02X -> %02X (%d -> %d)", i, a, b, a, b))
                }
            }
        }
        val sb = StringBuilder()
        sb.append("=== ผลเทียบไฟล์ .BIN (Diff) ===\n")
        sb.append("ขนาดไฟล์หลัก: ${binA.size} B | ไฟล์เทียบ: ${binB.size} B\n")
        sb.append("พบตำแหน่งที่ต่างกันทั้งหมด: $totalDiffs ไบต์\n\n")
        if (diffs.isEmpty()) {
            sb.append("ไฟล์ทั้งสองเหมือนกัน 100%")
        } else {
            diffs.forEach { sb.append(it).append("\n") }
            if (totalDiffs > maxLines) {
                sb.append("... (แสดงเฉพาะ $maxLines ไบต์แรกจากทั้งหมด $totalDiffs ไบต์)")
            }
        }
        return sb.toString()
    }
}
ห
