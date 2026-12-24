package com.business.shopcart.util

import java.security.MessageDigest
import java.security.SecureRandom

object OrderIdGen {
    private val secureRandom = SecureRandom()

    fun generate(): String {
        val bytes = ByteArray(20)
        secureRandom.nextBytes(bytes)
        val digest = MessageDigest.getInstance("SHA-1")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
