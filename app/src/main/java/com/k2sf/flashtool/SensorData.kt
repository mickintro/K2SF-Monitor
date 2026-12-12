package com.k2sf.flashtool

data class SensorData(
    val rpm: Int = 0,
    val tpsVolt: Double = 0.0,
    val tpsPercent: Double = 0.0,
    val ectVolt: Double = 0.0,
    val ectC: Int = 0,
    val iatVolt: Double = 0.0,
    val iatC: Int = 0,
    val mapVolt: Double = 0.0,
    val mapKpa: Int = 0,
    val batteryV: Double = 0.0,
    val speedKmh: Int = 0,
    val injectorMs: Double = 0.0,
    val ignAdvDeg: Double = 0.0,
    val o2Volt: Double = 0.0,
    val stftPercent: Double = 0.0,
    val ltftPercent: Double = 0.0,
    val rawPayload: ByteArray = ByteArray(0),
    val rawTable20: ByteArray = ByteArray(0)
) {
    companion object {
        private fun u8(b: ByteArray, idx: Int): Int =
            if (idx in b.indices) b[idx].toInt() and 0xFF else 0

        private fun u16(b: ByteArray, idx: Int): Int =
            if (idx + 1 in b.indices) {
                ((b[idx].toInt() and 0xFF) shl 8) or (b[idx + 1].toInt() and 0xFF)
            } else 0

        private fun decodeTrimByte(raw: Int): Double =
            ((raw - 128) * 100.0) / 128.0

        fun fromTable17(p: ByteArray, t20: ByteArray = ByteArray(0)): SensorData {
            val rpm = u16(p, 0)
            val tpsV = u8(p, 2) * 5.0 / 256.0
            val tpsPct = u8(p, 3) * 0.5
            val ectV = u8(p, 4) * 5.0 / 256.0
            val ectC = u8(p, 5) - 40
            val iatV = u8(p, 6) * 5.0 / 256.0
            val iatC = u8(p, 7) - 40
            val mapV = u8(p, 8) * 5.0 / 256.0
            val mapKpa = u8(p, 9)
            val battV = u8(p, 12) / 10.0
            val speed = u8(p, 13)
            val injMs = u16(p, 14) / 256.0
            val ignAdv = (u8(p, 16) * 0.5) - 64.0

            val o2V = when {
                t20.isNotEmpty() -> u8(t20, 0) * 5.0 / 256.0
                p.size > 20 -> u8(p, 20) * 5.0 / 256.0
                else -> 0.0
            }
            val stft = when {
                t20.size >= 2 -> decodeTrimByte(u8(t20, 1))
                p.size > 21 -> decodeTrimByte(u8(p, 21))
                else -> 0.0
            }
            val ltft = when {
                t20.size >= 3 -> decodeTrimByte(u8(t20, 2))
                p.size > 22 -> decodeTrimByte(u8(p, 22))
                else -> 0.0
            }

            return SensorData(
                rpm = rpm,
                tpsVolt = tpsV,
                tpsPercent = tpsPct,
                ectVolt = ectV,
                ectC = ectC,
                iatVolt = iatV,
                iatC = iatC,
                mapVolt = mapV,
                mapKpa = mapKpa,
                batteryV = battV,
                speedKmh = speed,
                injectorMs = injMs,
                ignAdvDeg = ignAdv,
                o2Volt = o2V,
                stftPercent = stft,
                ltftPercent = ltft,
                rawPayload = p,
                rawTable20 = t20
            )
        }

        fun fromTable11(p: ByteArray, t20: ByteArray = ByteArray(0)): SensorData {
            val rpm = u16(p, 0)
            val tpsV = u8(p, 2) * 5.0 / 256.0
            val tpsPct = u8(p, 3) * 0.5
            val ectV = u8(p, 4) * 5.0 / 256.0
            val ectC = u8(p, 5) - 40
            val iatV = u8(p, 6) * 5.0 / 256.0
            val iatC = u8(p, 7) - 40
            val mapV = u8(p, 8) * 5.0 / 256.0
            val mapKpa = u8(p, 9)
            val battV = u8(p, 11) / 10.0
            val speed = u8(p, 12)
            val injMs = u16(p, 13) / 256.0
            val ignAdv = (u8(p, 15) * 0.5) - 64.0

            val o2V = when {
                t20.isNotEmpty() -> u8(t20, 0) * 5.0 / 256.0
                p.size > 17 -> u8(p, 17) * 5.0 / 256.0
                else -> 0.0
            }
            val stft = when {
                t20.size >= 2 -> decodeTrimByte(u8(t20, 1))
                p.size > 18 -> decodeTrimByte(u8(p, 18))
                else -> 0.0
            }
            val ltft = when {
                t20.size >= 3 -> decodeTrimByte(u8(t20, 2))
                p.size > 19 -> decodeTrimByte(u8(p, 19))
                else -> 0.0
            }

            return SensorData(
                rpm = rpm,
                tpsVolt = tpsV,
                tpsPercent = tpsPct,
                ectVolt = ectV,
                ectC = ectC,
                iatVolt = iatV,
                iatC = iatC,
                mapVolt = mapV,
                mapKpa = mapKpa,
                batteryV = battV,
                speedKmh = speed,
                injectorMs = injMs,
                ignAdvDeg = ignAdv,
                o2Volt = o2V,
                stftPercent = stft,
                ltftPercent = ltft,
                rawPayload = p,
                rawTable20 = t20
            )
        }
    }
}
