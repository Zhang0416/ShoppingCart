package com.business.shopcart.util

import java.util.Calendar

object OtpHelper {
    fun currentCode(): Int {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE)
    }

    fun isVerified(verifiedAtMs: Long, windowMinutes: Int): Boolean {
        return System.currentTimeMillis() - verifiedAtMs <= windowMinutes * 60_000L
    }
}
