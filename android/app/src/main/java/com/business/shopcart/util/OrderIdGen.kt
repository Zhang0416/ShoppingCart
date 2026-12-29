package com.business.shopcart.util

import java.security.MessageDigest
import java.security.SecureRandom

/** 订单号生成：20 字节随机数取 SHA-1，得 40 位十六进制字符串，全局唯一 */
object OrderIdGen {
    private val secureRandom = SecureRandom()

    fun generate(): String {
        val bytes = ByteArray(20)
        secureRandom.nextBytes(bytes)
        val digest = MessageDigest.getInstance("SHA-1")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
