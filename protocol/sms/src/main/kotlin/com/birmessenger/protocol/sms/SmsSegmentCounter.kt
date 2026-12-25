package com.birmessenger.protocol.sms

enum class SmsEncoding {
    GSM_7,
    UCS_2,
}

data class SmsSegmentInfo(
    val encoding: SmsEncoding,
    val segmentCount: Int,
    val unitsUsed: Int,
    val remainingInSegment: Int,
)

/**
 * Computes exact GSM-7 (single 160 / multipart 153 septets) vs UCS-2 (70 / 67 UTF-16 units) segment counts.
 */
object SmsSegmentCounter {
    private const val GSM7_SINGLE = 160
    private const val GSM7_MULTI = 153
    private const val UCS2_SINGLE = 70
    private const val UCS2_MULTI = 67

    private const val GSM7_BASIC =
        "@£\$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞ\u001bÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?" +
            "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà"
    private const val GSM7_EXT = "^{}\\[~]|€"

    fun measure(text: String): SmsSegmentInfo {
        val isGsm7 = text.all { it in GSM7_BASIC || it in GSM7_EXT }
        return if (isGsm7) {
            val septets = text.sumOf { if (it in GSM7_EXT) 2 else 1 }
            compute(SmsEncoding.GSM_7, septets, GSM7_SINGLE, GSM7_MULTI)
        } else {
            compute(SmsEncoding.UCS_2, text.length, UCS2_SINGLE, UCS2_MULTI)
        }
    }

    private fun compute(
        encoding: SmsEncoding,
        units: Int,
        singleLimit: Int,
        multiLimit: Int,
    ): SmsSegmentInfo {
        if (units == 0) return SmsSegmentInfo(encoding, 1, 0, singleLimit)
        if (units <= singleLimit) return SmsSegmentInfo(encoding, 1, units, singleLimit - units)
        val count = (units + multiLimit - 1) / multiLimit
        val remaining = (count * multiLimit) - units
        return SmsSegmentInfo(encoding, count, units, remaining)
    }
}
