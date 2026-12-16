package com.k2sf.flashtool

import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HondaKline(private val port: UsbSerialPort) {

    var onTraffic: ((String) -> Unit)? = null
    private var pollCount = 0
    private var cachedTable20 = ByteArray(0)

    companion object {
        const val EXPECTED_BIN_SIZE = 262144 // 256 KB (Click 160 K2SF-T01)

        fun calcChecksum(data: ByteArray, length: Int = data.size): Byte {
            var sum = 0
            for (i in 0 until length) {
                sum += (data[i].toInt() and 0xFF)
            }
            return ((0x100 - (sum and 0xFF)) and 0xFF).toByte()
        }

        fun buildPacket(vararg bytes: Int): ByteArray {
            val out = ByteArray(bytes.size + 1)
            for (i in bytes.indices) {
                out[i] = (bytes[i] and 0xFF).toByte()
            }
            out[bytes.size] = calcChecksum(out, bytes.size)
            return out
        }

        fun toHex(data: ByteArray): String =
            data.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

        fun formatIndexedBytes(payload: ByteArray): String {
            if (payload.isEmpty()) return "(ไม่มีข้อมูล)"
            val sb = StringBuilder()
            for (i in payload.indices) {
                val v = payload[i].toInt() and 0xFF
                sb.append("[%02d]=%02X(%3d)  ".format(i, v, v))
                if ((i + 1) % 3 == 0) sb.append("\n")
            }
            return sb.toString()
        }
    }

    private fun nowStamp(): String =
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())

    fun configurePort() {
        port.setParameters(10400, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        try {
            port.purgeHwBuffers(true, true)
        } catch (_: UnsupportedOperationException) {
        }
    }

    fun fastInit(log: (String) -> Unit): Boolean {
        pollCount = 0
        cachedTable20 = ByteArray(0)
        configurePort()
        log("เริ่ม Fast Init (LOW 70ms -> HIGH 120ms)...")

        port.setBreak(true)
        Thread.sleep(70)
        port.setBreak(false)
        Thread.sleep(120)

        try {
            port.purgeHwBuffers(true, true)
        } catch (_: UnsupportedOperationException) {
        }

        val wakeCmd = buildPacket(0xFE, 0x04, 0x72)
        sendAndReceive(wakeCmd, 200)
        Thread.sleep(40)

        val initCmd = buildPacket(0x72, 0x05, 0x00, 0xF0)
        val initResp = sendAndReceive(initCmd, 250)
        log("Init RX: ${if (initResp.isEmpty()) "(ไม่ตอบกลับ)" else toHex(initResp)}")
        return initResp.isNotEmpty()
    }

    fun probeEcuTables(): String {
        val tables = listOf(0x00, 0x10, 0x11, 0x17, 0x20, 0x21, 0xD0, 0xD1)
        val sb = StringBuilder()
        sb.append("=== สแกนตารางที่กล่อง K2SF-T01 ตอบกลับ ===\n\n")

        for (t in tables) {
            val cmd = buildPacket(0x72, 0x05, 0x71, t)
            val resp = sendAndReceive(cmd, 200)
            if (resp.size >= 6 && resp[0] == 0x02.toByte()) {
                val payload = resp.copyOfRange(4, resp.size - 1)
                sb.append(String.format(Locale.US, "TABLE 0x%02X (%d bytes) -> OK\n", t, payload.size))
                sb.append("HEX: ${toHex(payload)}\n")
                sb.append(formatIndexedBytes(payload)).append("\n\n")
            } else {
                sb.append(String.format(Locale.US, "TABLE 0x%02X -> ไม่ตอบกลับ / ไม่รองรับ\n", t))
            }
            Thread.sleep(30)
        }
        return sb.toString()
    }

    fun pollTable20(): ByteArray {
        val cmd = buildPacket(0x72, 0x05, 0x71, 0x20)
        val resp = sendAndReceive(cmd, 150)
        if (resp.size >= 6 && resp[0] == 0x02.toByte()) {
            return resp.copyOfRange(4, resp.size - 1)
        }
        return ByteArray(0)
    }

    fun pollSensors(tableId: Int): SensorData? {
        val cmd = buildPacket(0x72, 0x05, 0x71, tableId)
        val resp = sendAndReceive(cmd, 180)
        if (resp.size < 6 || resp[0] != 0x02.toByte()) return null

        val payload = resp.copyOfRange(4, resp.size - 1)

        if (pollCount % 3 == 0) {
            val t20 = pollTable20()
            if (t20.isNotEmpty()) {
                cachedTable20 = t20
            }
        }
        pollCount++

        return if (tableId == 0x11) {
            SensorData.fromTable11(payload, cachedTable20)
        } else {
            SensorData.fromTable17(payload, cachedTable20)
        }
    }

    fun readDtcs(): Pair<List<String>, String> {
        val codes = mutableListOf<String>()
        val rawLog = StringBuilder()

        listOf("Current" to 0x74, "Stored" to 0x73).forEach { (label, sub) ->
            val cmd = buildPacket(0x72, 0x05, sub, 0x01)
            val resp = sendAndReceive(cmd, 250)
            rawLog.append("$label RX:${toHex(resp)}\n")
            if (resp.size >= 6 && resp[0] == 0x02.toByte()) {
                val payload = resp.copyOfRange(4, resp.size - 1)
                var i = 0
                while (i + 1 < payload.size) {
                    val mainCode = payload[i].toInt() and 0xFF
                    val subCode = payload[i + 1].toInt() and 0xFF
                    if (mainCode != 0 || subCode != 0) {
                        codes.add("$label: $mainCode-$subCode")
                    }
                    i += 2
                }
            }
        }
        return Pair(codes, rawLog.toString())
    }

    fun clearDtcAndResetEcm(): ByteArray {
        val cmd = buildPacket(0x72, 0x05, 0x60, 0x00)
        return sendAndReceive(cmd, 300)
    }

    fun sendAndReceive(cmd: ByteArray, timeoutMs: Int): ByteArray {
        onTraffic?.invoke("[${nowStamp()}] TX >>${toHex(cmd)}")
        port.write(cmd, 200)

        val buffer = ByteArrayOutputStream()
        val temp = ByteArray(128)
        val deadline = System.currentTimeMillis() + timeoutMs
        var result: ByteArray? = null

        while (System.currentTimeMillis() < deadline) {
            val len = port.read(temp, 20)
            if (len > 0) {
                buffer.write(temp, 0, len)
                val current = buffer.toByteArray()
                val offset = if (current.size >= cmd.size &&
                    current.copyOfRange(0, cmd.size).contentEquals(cmd)
                ) cmd.size else 0

                val respLen = current.size - offset
                if (respLen >= 2 && current[offset] == 0x02.toByte()) {
                    val expectedFrameLen = current[offset + 1].toInt() and 0xFF
                    if (expectedFrameLen in 4..64 && respLen >= expectedFrameLen) {
                        result = current.copyOfRange(offset, offset + expectedFrameLen)
                        break
                    }
                }
            }
        }

        val finalResp = result ?: run {
            val raw = buffer.toByteArray()
            if (raw.size >= cmd.size && raw.copyOfRange(0, cmd.size).contentEquals(cmd)) {
                raw.copyOfRange(cmd.size, raw.size)
            } else {
                raw
            }
        }

        onTraffic?.invoke("[${nowStamp()}] RX <<${if (finalResp.isEmpty()) "(timeout)" else toHex(finalResp)}")
        return finalResp
    }
}
/
