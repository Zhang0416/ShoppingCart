package com.business.shopcart.util

import java.security.MessageDigest
import java.security.SecureRandom

/** 密码工具：SHA-256(盐+密码) 哈希，盐为 16 字节随机数 */
object Crypto {
    private val secureRandom = SecureRandom()

    fun generateSalt(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return bytes.toHex()
    }

    fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(text.toByteArray(Charsets.UTF_8)).toHex()
    }

    fun hashPassword(password: String, salt: String): String {
        return sha256(salt + password)
    }

    fun verifyPassword(password: String, salt: String, expectedHash: String): Boolean {
        return hashPassword(password, salt) == expectedHash
    }

    private fun ByteArray.toHex(): String {
        return joinToString("") { "%02x".format(it) }
    }
}
