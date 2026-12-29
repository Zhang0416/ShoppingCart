package com.business.shopcart.printer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import com.business.shopcart.data.entity.OrderEntity
import com.business.shopcart.data.entity.OrderItemEntity
import java.io.ByteArrayOutputStream

/**
 * 喵学王 MX 系列（V5G 命令协议）位图小票生成器。
 *
 * 数据流（对齐 V5g.getPrintData 真实输出 + JS z() 的 V5G 后处理，dex/JS 双重确证）：
 *   [A4 质量] [A6 点阵开始] [AF 能量] [BE 模式] [BD 速度]
 *   [逐行 A2 帧 × N] [BD 速度（第二次）] [A1 走纸 ×1] [A6 点阵结束] [A3 getDevState]
 *
 * 与早期实现的差异（多余帧会让打印机从头解析失败、完全静默）：
 *   - 无 F2 浓度帧（substr(20) 的 F2 替换只属于 PD01/V5X）
 *   - 无开头 A3 查询帧
 *   - 走纸 ×1：getPrintData 原本输出 ×paperNum(2)，JS z() 把双走纸替换为单走纸
 *   - 末尾 A3 仅 ×1，且rows 后补第二个 BD 速度帧（getPrintData 在 eachLinePix 块后独立再追加一次）
 *
 * 帧格式统一：51 78 {cmd} 00 {len} 00 {payload×len} {crc8(payload)} FF
 * 位打包 LSB 在前（bit k = 像素 offset+k，与 V5X 的 MSB 相反），黑=1 白=0。
 *
 * MX11 在喵学王 device 表归入 MX02（le.includes(M)&&(M="MX02")）再归 GT02，
 * 走 GT02 参数：printSize=384、size=2、devdpi=200。
 * fitBitmap 仅 size∈{4,8} 才 ×0.7（dex 262d08-262d1a），GT02 size=2 不缩放 → 实际位图宽 384、bpr=48。
 */
object BitmapReceiptGenerator {

    private const val PAGE_WIDTH = 384
    private const val MARGIN_X = 12f

    /** CRC-8/SMBus：poly=0x07 init=0，与喵学王 ConvertUtils.calcCrc8 一致 */
    private fun crc8(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 0x80 != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
            }
        }
        return crc
    }

    private class Line(
        val text: String,
        val size: Float,
        val bold: Boolean,
        val align: Paint.Align,
        val spacingAfter: Float = 0.3f
    )

    private const val TAG = "ReceiptGen"

    fun generateOrderReceipt(order: OrderEntity, items: List<OrderItemEntity>): ByteArray {
        val lines = buildLines(order, items)
        val bitmap = render(lines)
        val frames = toV5GFrames(bitmap)
        Log.i(TAG, "位图 ${bitmap.width}x${bitmap.height} 行数=${bitmap.height} 总字节=${frames.size}")
        Log.i(TAG, "帧头64B: ${frames.take(64).toByteArray().toHex()}")
        return frames
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it) }

    private fun buildLines(order: OrderEntity, items: List<OrderItemEntity>): List<Line> {
        val ls = mutableListOf<Line>()
        val body = 22f
        ls += Line("购物商城", 32f, true, Paint.Align.CENTER, spacingAfter = 0.4f)
        ls += Line("订单小票", body, false, Paint.Align.CENTER, spacingAfter = 0.6f)
        ls += Line("-".repeat(28), body, false, Paint.Align.LEFT)
        ls += Line("订单号: ${order.orderId.take(20)}", body, false, Paint.Align.LEFT)
        ls += Line("时间: ${order.createdAt}", body, false, Paint.Align.LEFT)
        ls += Line("收货人: ${order.userName}", body, false, Paint.Align.LEFT)
        ls += Line("-".repeat(28), body, false, Paint.Align.LEFT)
        items.forEach { item ->
            val unit = item.discountPrice ?: item.suggest
            val sub = unit * item.quantity
            val name = if (item.productName.length > 10) item.productName.take(10) else item.productName
            ls += Line(String.format("%s x%d  ¥%.1f", name, item.quantity, sub), body, false, Paint.Align.LEFT)
        }
        ls += Line("-".repeat(28), body, false, Paint.Align.LEFT)
        ls += Line(String.format("小计: ¥%.1f  优惠: ¥%.1f", order.subtotal, order.discount), body, false, Paint.Align.LEFT)
        ls += Line(String.format("应付: ¥%.1f", order.total), 28f, true, Paint.Align.LEFT, spacingAfter = 0.5f)
        ls += Line("-".repeat(28), body, false, Paint.Align.LEFT)
        ls += Line("感谢您的惠顾！", body, false, Paint.Align.CENTER)
        ls += Line("欢迎下次光临", body, false, Paint.Align.CENTER)
        return ls
    }

    private fun render(lines: List<Line>): Bitmap {
        var height = 30f
        for (l in lines) height += l.size * (1f + l.spacingAfter)
        height += 30f
        val h = height.toInt()
        val bmp = Bitmap.createBitmap(PAGE_WIDTH, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.BLACK
        var y = 30f
        for (l in lines) {
            paint.textSize = l.size
            paint.isFakeBoldText = l.bold
            paint.textAlign = l.align
            val x = when (l.align) {
                Paint.Align.CENTER -> PAGE_WIDTH / 2f
                Paint.Align.RIGHT -> PAGE_WIDTH - MARGIN_X
                else -> MARGIN_X
            }
            canvas.drawText(l.text, x, y + l.size, paint)
            y += l.size * (1f + l.spacingAfter)
        }
        return bmp
    }

    private fun emitFrame(out: ByteArrayOutputStream, cmd: Int, payload: ByteArray) {
        out.write(0x51); out.write(0x78); out.write(cmd)
        out.write(0x00); out.write(payload.size); out.write(0x00)
        out.write(payload)
        out.write(crc8(payload))
        out.write(0xFF)
    }

    private fun toV5GFrames(bitmap: Bitmap): ByteArray {
        val w = bitmap.width          // 384
        val h = bitmap.height
        val bpr = w / 8               // 48
        val out = ByteArrayOutputStream()

        emitFrame(out, 0xA4, byteArrayOf(0x33))                       // 质量 quality=3（quality3 定值 5178A40001003399FF）
        emitFrame(out, 0xA6, byteArrayOf(                             // 点阵开始 printLattice
            0xAA.toByte(), 0x55, 0x17, 0x38, 0x44,
            0x5F, 0x5F, 0x5F, 0x44, 0x38, 0x2C
        ))
        emitFrame(out, 0xAF, byteArrayOf(0xE0.toByte(), 0x2E))        // 能量 energy=12000 (0x2EE0 小端)
        emitFrame(out, 0xBE, byteArrayOf(0x00))                       // 打印模式 img
        emitFrame(out, 0xBD, byteArrayOf(0x50))                       // 速度 speed=80（块内）

        // 逐行 A2 帧：LSB 在位，黑=1
        val argb = IntArray(w)
        val rowPayload = ByteArray(bpr)
        for (yy in 0 until h) {
            bitmap.getPixels(argb, 0, w, 0, yy, w, 1)
            rowPayload.fill(0)
            for (bx in 0 until bpr) {
                var b = 0
                for (bit in 0 until 8) {
                    val x = bx * 8 + bit
                    if (x < w && argb[x] != Color.WHITE) b = b or (1 shl bit)
                }
                rowPayload[bx] = b.toByte()
            }
            emitFrame(out, 0xA2, rowPayload)
        }

        emitFrame(out, 0xBD, byteArrayOf(0x50))                       // 速度（getPrintData 在块后独立再追加一次）
        emitFrame(out, 0xA1, byteArrayOf(0x30, 0x00))                 // 走纸 ×1（JS z() 把 getPrintData 的双走纸压成单走纸）
        emitFrame(out, 0xA6, byteArrayOf(                             // 点阵结束 finishLattice
            0xAA.toByte(), 0x55, 0x17, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x17
        ))
        emitFrame(out, 0xA3, byteArrayOf(0x00))                       // getDevState

        return out.toByteArray()
    }
}
