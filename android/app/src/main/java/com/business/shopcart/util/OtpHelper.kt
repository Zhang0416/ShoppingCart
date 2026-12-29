package com.business.shopcart.util

import java.util.Calendar

/** 动态口令：当前口令=小时+分钟（随时间变化），验证通过后 windowMinutes 内免重复验证 */
object OtpHelper {
    fun currentCode(): Int {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE)
    }

    fun isVerified(verifiedAtMs: Long, windowMinutes: Int): Boolean {
        return System.currentTimeMillis() - verifiedAtMs <= windowMinutes * 60_000L
    }
}
