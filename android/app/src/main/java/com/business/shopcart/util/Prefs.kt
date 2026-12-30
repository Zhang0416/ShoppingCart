package com.business.shopcart.util

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("shopcart_prefs", Context.MODE_PRIVATE)

    var currentUserId: Long
        get() = sp.getLong("current_user_id", -1L)
        set(value) = sp.edit().putLong("current_user_id", value).apply()

    var otpVerifiedAtMs: Long
        get() = sp.getLong("otp_verified_at_ms", 0L)
        set(value) = sp.edit().putLong("otp_verified_at_ms", value).apply()

    /** 口令验证总开关：关闭则进入库存/订单管理无需验证 */
    var otpVerifyEnabled: Boolean
        get() = sp.getBoolean("otp_verify_enabled", true)
        set(value) = sp.edit().putBoolean("otp_verify_enabled", value).apply()

    /** 验证通过后免验证时长（分钟），可选 1/2/5/10/30 */
    var otpVerifyMinutes: Int
        get() = sp.getInt("otp_verify_minutes", 3)
        set(value) = sp.edit().putInt("otp_verify_minutes", value).apply()

    var seeded: Boolean
        get() = sp.getBoolean("seeded", false)
        set(value) = sp.edit().putBoolean("seeded", value).apply()

    /** 上次连接成功的打印机：下次启动 APP 时自动重连 */
    var lastPrinterAddress: String
        get() = sp.getString("last_printer_address", "") ?: ""
        set(value) = sp.edit().putString("last_printer_address", value).apply()

    var lastPrinterName: String
        get() = sp.getString("last_printer_name", "") ?: ""
        set(value) = sp.edit().putString("last_printer_name", value).apply()

    fun logout() {
        sp.edit().remove("current_user_id").apply()
    }
}
