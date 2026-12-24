package com.business.shopcart.util

object AddressCodec {
    const val SEPARATOR = "~"

    fun encode(name: String, phone: String, address: String): String {
        return "$name$SEPARATOR$phone$SEPARATOR$address"
    }

    fun decode(raw: String): Triple<String, String, String>? {
        val parts = raw.split(SEPARATOR)
        if (parts.size < 3) return null
        return Triple(parts[0], parts[1], parts.drop(2).joinToString(SEPARATOR))
    }

    fun containsSeparator(text: String): Boolean = text.contains(SEPARATOR)
}
