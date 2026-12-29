package com.business.shopcart.printer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.business.shopcart.data.entity.OrderEntity
import com.business.shopcart.data.entity.OrderItemEntity

/**
 * 订单长图生成器（Canvas 版，对齐 Python Pillow 实现：宽 384px）
 */
object OrderImageGenerator {

    private const val WIDTH = 384
    private const val MARGIN = 16
    private val INNER_WIDTH get() = WIDTH - 2 * MARGIN

    fun generate(order: OrderEntity, items: List<OrderItemEntity>): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val fontTitle = Paint(paint).apply { textSize = 28f; color = Color.BLACK; typeface = Typeface.DEFAULT_BOLD }
        val fontSection = Paint(paint).apply { textSize = 20f; color = Color.rgb(80, 80, 80); typeface = Typeface.DEFAULT_BOLD }
        val fontBody = Paint(paint).apply { textSize = 18f; color = Color.BLACK }
        val fontBold = Paint(paint).apply { textSize = 20f; color = Color.rgb(220, 50, 50); typeface = Typeface.DEFAULT_BOLD }

        val nameColW = (INNER_WIDTH * 0.35).toInt()
        val qtyColW = (INNER_WIDTH * 0.15).toInt()
        val origColW = (INNER_WIDTH * 0.25).toInt()
        val discColW = INNER_WIDTH - nameColW - qtyColW - origColW
        val colX = intArrayOf(MARGIN, MARGIN + nameColW, MARGIN + nameColW + qtyColW, MARGIN + nameColW + qtyColW + origColW)
        val colW = intArrayOf(nameColW, qtyColW, origColW, discColW)

        // 预排版：行类型 + y 坐标
        data class Row(val type: String, val texts: List<String>, val y: Int, val rowH: Int = 0)

        val rows = mutableListOf<Row>()
        var y = MARGIN
        rows.add(Row("title", listOf("订单详情"), y)); y += 45
        rows.add(Row("sep", emptyList(), y)); y += 18
        rows.add(Row("section", listOf("-------------- 订单信息 --------------"), y)); y += 32

        val addrParts = order.address.split("~")
        val recipient = if (addrParts.size >= 2) addrParts.dropLast(1).joinToString("~") else order.address
        val addr = if (addrParts.size >= 2) addrParts.last() else order.address
        val infoLines = listOf(
            "收货人: $recipient",
            "收货地址: $addr",
            "下单时间: ${order.userName}~${order.createdAt}",
            "订单号: ${order.orderId.take(20)}~已完成"
        )
        for (line in infoLines) { rows.add(Row("body", listOf(line), y)); y += 28 }

        y += 8
        rows.add(Row("section", listOf("-------------- 商品列表 --------------"), y)); y += 32
        rows.add(Row("table_header", listOf("名称", "数量", "零售价", "折扣价"), y)); y += 28

        var counts = 0
        for (item in items) {
            counts += item.quantity
            val retail = item.suggest
            val originalSs = retail * item.quantity
            val dp = item.discountPrice ?: retail
            val discountSs = dp * item.quantity
            val nameLines = wrapText(fontBody, "• ${item.productName}", nameColW - 6)
            val rowH = maxOf(nameLines.size * 24, 28)
            rows.add(
                Row(
                    "table_row",
                    listOf(nameLines.joinToString("\n"), "× ${item.quantity}",
                        "¥${"%.1f".format(originalSs)}", "¥${"%.1f".format(discountSs)}"),
                    y, rowH
                )
            )
            y += rowH
        }

        y += 8
        rows.add(Row("section", listOf("-------------- 金额汇总 --------------"), y)); y += 32
        val summaryLines = listOf(
            "商品总数: $counts",
            "商品小计: ¥${"%.1f".format(order.subtotal)}",
            "优惠金额: ¥${"%.1f".format(order.discount)}",
            "应付总额: ¥${"%.1f".format(order.total)}"
        )
        for (line in summaryLines) { rows.add(Row("body_bold", listOf(line), y)); y += 28 }

        y += MARGIN
        val height = y

        val bitmap = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        for (row in rows) {
            when (row.type) {
                "title" -> {
                    val text = row.texts[0]
                    val tw = fontTitle.measureText(text)
                    canvas.drawText(text, (WIDTH - tw) / 2f, row.y + 28f, fontTitle)
                }
                "section" -> {
                    val text = row.texts[0]
                    val tw = fontSection.measureText(text)
                    canvas.drawText(text, (WIDTH - tw) / 2f, row.y + 20f, fontSection)
                }
                "sep" -> {
                    val p = Paint().apply { color = Color.rgb(200, 200, 200); strokeWidth = 2f }
                    canvas.drawLine(MARGIN.toFloat(), row.y + 9f, (WIDTH - MARGIN).toFloat(), row.y + 9f, p)
                }
                "body" -> canvas.drawText(row.texts[0], MARGIN.toFloat(), row.y + 18f, fontBody)
                "body_bold" -> canvas.drawText(row.texts[0], MARGIN.toFloat(), row.y + 20f, fontBold)
                "table_header" -> {
                    val haligns = arrayOf("left", "center", "right", "right")
                    for (i in 0..3) {
                        val text = row.texts[i]
                        val tx = when (haligns[i]) {
                            "center" -> colX[i] + (colW[i] - fontBody.measureText(text)) / 2f
                            "right" -> colX[i] + colW[i] - fontBody.measureText(text)
                            else -> colX[i].toFloat()
                        }
                        canvas.drawText(text, tx, row.y + 18f, fontBody)
                    }
                }
                "table_row" -> {
                    val nameLines = row.texts[0].split("\n")
                    nameLines.forEachIndexed { j, line ->
                        canvas.drawText(line, colX[0].toFloat(), row.y + j * 24 + 18f, fontBody)
                    }
                    fun cell(text: String, i: Int, center: Boolean) {
                        val tw = fontBody.measureText(text)
                        val tx = if (center) colX[i] + (colW[i] - tw) / 2f else colX[i] + colW[i] - tw
                        canvas.drawText(text, tx, row.y + (row.rowH - 24) / 2f + 18f, fontBody)
                    }
                    cell(row.texts[1], 1, center = true)
                    cell(row.texts[2], 2, center = false)
                    cell(row.texts[3], 3, center = false)
                }
            }
        }
        return bitmap
    }

    private fun wrapText(paint: Paint, text: String, maxWidth: Int): List<String> {
        if (text.isEmpty()) return listOf("")
        val lines = mutableListOf<String>()
        var current = ""
        for (ch in text) {
            val test = current + ch
            if (paint.measureText(test) <= maxWidth) {
                current = test
            } else {
                lines.add(current)
                current = ch.toString()
            }
        }
        if (current.isNotEmpty()) lines.add(current)
        return if (lines.isEmpty()) listOf(text) else lines
    }
}
