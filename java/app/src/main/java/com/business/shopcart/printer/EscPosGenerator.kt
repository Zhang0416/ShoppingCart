package com.business.shopcart.printer

import com.business.shopcart.data.entity.OrderEntity
import com.business.shopcart.data.entity.OrderItemEntity
import java.nio.charset.Charset

/**
 * ESC/POS 指令生成器，对齐 Python ESCPosGenerator。
 * 编码回退：GBK → GB2312 → UTF-8。
 */
object EscPosGenerator {

    private const val ESC = 0x1B.toByte()
    private const val GS = 0x1D.toByte()

    private val ENCODING_FALLBACKS = listOf("GBK", "GB2312", "UTF-8")

    fun initPrinter(): ByteArray = byteArrayOf(ESC, 0x40)
    fun alignLeft(): ByteArray = byteArrayOf(ESC, 0x61, 0x00)
    fun alignCenter(): ByteArray = byteArrayOf(ESC, 0x61, 0x01)
    fun alignRight(): ByteArray = byteArrayOf(ESC, 0x61, 0x02)
    fun boldOn(): ByteArray = byteArrayOf(ESC, 0x45, 0x01)
    fun boldOff(): ByteArray = byteArrayOf(ESC, 0x45, 0x00)
    fun fontDoubleWidth(): ByteArray = byteArrayOf(ESC, 0x21, 0x20)
    fun fontDoubleHeight(): ByteArray = byteArrayOf(ESC, 0x21, 0x10)
    fun fontNormal(): ByteArray = byteArrayOf(ESC, 0x21, 0x00)
    fun fontLarge(): ByteArray = byteArrayOf(ESC, 0x21, 0x30)
    fun feedLines(n: Int): ByteArray = byteArrayOf(ESC, 0x64, n.toByte())
    fun cutPaper(partial: Boolean): ByteArray = byteArrayOf(GS, 0x56, if (partial) 0x01 else 0x00)

    fun printLine(text: String = ""): ByteArray = encodeText(text) + "\n".toByteArray()

    fun separatorLine(char: String = "-", width: Int = 32): ByteArray =
        encodeText(char.repeat(width)) + "\n".toByteArray()

    private fun encodeText(text: String): ByteArray {
        for (enc in ENCODING_FALLBACKS) {
            try {
                return text.toByteArray(Charset.forName(enc))
            } catch (e: Exception) {
                continue
            }
        }
        return text.toByteArray(Charsets.UTF_8)
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        var total = 0
        parts.forEach { total += it.size }
        val out = ByteArray(total)
        var pos = 0
        parts.forEach {
            System.arraycopy(it, 0, out, pos, it.size)
            pos += it.size
        }
        return out
    }

    /**
     * 生成订单小票，对齐 Python generate_order_receipt。
     * 商品小计用 suggest（零售价）× 数量，与订单 subtotal 口径一致。
     */
    fun generateOrderReceipt(order: OrderEntity, items: List<OrderItemEntity>): ByteArray {
        var data = initPrinter()

        // 标题
        data += alignCenter()
        data += fontLarge()
        data += boldOn()
        data += printLine("购物商城")
        data += boldOff()
        data += fontNormal()
        data += printLine("订单小票")
        data += separatorLine()

        // 订单信息
        data += alignLeft()
        data += printLine("订单号: ${order.orderId.take(20)}")
        data += printLine("下单时间: ${order.createdAt}")
        data += printLine("收货人: ${order.userName}")
        data += printLine("状态: 已完成")
        data += separatorLine()

        // 商品列表
        data += boldOn()
        data += printLine("商品名称          数量   小计")
        data += boldOff()

        items.forEach { item ->
            val unit = item.discountPrice ?: item.suggest
            val sub = unit * item.quantity
            val nameDisplay = if (item.productName.length > 12) item.productName.take(12) else item.productName
            data += printLine(String.format("%-12s %3d  ¥%.1f", nameDisplay, item.quantity, sub))
        }

        data += separatorLine()

        // 金额汇总
        data += alignRight()
        data += printLine(String.format("商品小计: ¥%.1f", order.subtotal))
        data += printLine(String.format("优惠金额: ¥%.1f", order.discount))
        data += fontDoubleWidth()
        data += boldOn()
        data += printLine(String.format("应付总额: ¥%.1f", order.total))
        data += boldOff()
        data += fontNormal()
        data += alignLeft()
        data += separatorLine()

        // 页脚
        data += alignCenter()
        data += printLine("感谢您的惠顾！")
        data += printLine("欢迎下次光临")
        data += feedLines(5)
        data += cutPaper(partial = true)
        return data
    }
}
