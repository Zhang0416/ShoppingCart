package com.business.shopcart.printer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import com.business.shopcart.data.OrderManager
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
 * 帧格式统一：51 78 {cmd} 00 {len} 00 {payload×len} {crc8(payload)} FF
 * 位打包 LSB 在前（bit k = 像素 offset+k），黑=1 白=0。
 *
 * MX11 走 GT02 参数：printSize=384、size=2、devdpi=200，fitBitmap 不缩放 → 位图宽 384、bpr=48。
 */
object BitmapReceiptGenerator {

    private const val PAGE_WIDTH = 384
    private const val MARGIN_X = 12f

    /** V5G AF 能量默认值（=12000，0x2EE0）；打印浓度档：浅 50%=6000 / 中 70%=8400 / 深 90%=10800 */
    const val DEFAULT_ENERGY = 12000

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

    private sealed class Entry

    private class Line(
        val text: String,
        val size: Float,
        val bold: Boolean,
        val align: Paint.Align,
        val spacingAfter: Float = 0.3f,
        /** 分隔虚线：绘制时按纸张可用宽度重复 "-" 铺满 */
        val isRule: Boolean = false,
        /** 超宽自动换行（仅左对齐生效）；false 保持截断 */
        val wrap: Boolean = false
    ) : Entry()

    /** 商品表格行：与订单详情四列（名称 数量 零售价 折扣价）对齐，名称超宽换行，其余列单行居中 */
    private class TableLine(
        val name: String,
        val qty: String,
        val retail: String,
        val discount: String,
        val header: Boolean = false,
        val size: Float = 20f
    ) : Entry()

    private const val TAG = "ReceiptGen"

    /** 打印入口：生成完整 V5G 帧序列 */
    fun generateOrderReceipt(
        order: OrderEntity,
        items: List<OrderItemEntity>,
        energy: Int = DEFAULT_ENERGY
    ): ByteArray {
        val bitmap = renderReceiptBitmap(order, items)
        val frames = toV5GFrames(bitmap, energy)
        Log.i(TAG, "位图 ${bitmap.width}x${bitmap.height} 行数=${bitmap.height} 总字节=${frames.size} energy=$energy threshold=${darkThreshold(energy)}")
        Log.i(TAG, "帧头64B: ${frames.take(64).toByteArray().toHex()}")
        return frames
    }

    /** 预览入口：渲染小票位图（打印预览页直接展示，所见即所得） */
    fun renderReceiptBitmap(order: OrderEntity, items: List<OrderItemEntity>): Bitmap {
        return render(buildLines(order, items))
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it) }

    /**
     * 小票行内容与订单详情页（showCost=false 分支）对齐：
     * 收货人/收货地址/下单人/下单时间/订单号/状态 → 四列商品表格 → 商品总数/小计/优惠/应付。
     * 表头两行"购物商城 订单小票"；表尾一行"感谢您的惠顾   欢迎下次光临"（中间空 3 格）。
     */
    private fun buildLines(order: OrderEntity, items: List<OrderItemEntity>): List<Entry> {
        val ls = mutableListOf<Entry>()
        val body = 24f
        val parts = order.address.split("~")
        val recipient = if (parts.size >= 2) parts.dropLast(1).joinToString("~") else order.address
        val addr = if (parts.size >= 2) parts.last() else order.address
        val statusLabel = OrderManager.STATUS_LABELS[order.status] ?: order.status

        ls += Line("购物商城", 34f, true, Paint.Align.CENTER, spacingAfter = 0.4f)
        ls += Line("订单小票", body, false, Paint.Align.CENTER, spacingAfter = 0.6f)
        ls += Line("-", body, false, Paint.Align.LEFT, isRule = true)
        ls += Line("收货人: $recipient", body, false, Paint.Align.LEFT, wrap = true)
        ls += Line("收货地址: $addr", body, false, Paint.Align.LEFT, wrap = true)
        // 详情页"下单时间: userName~createdAt"合并一行易超宽，拆为两行，内容不变
        // 下单人信息暂时不显示
        // ls += Line("下单人: ${order.userName}", body, false, Paint.Align.LEFT, wrap = true)
        ls += Line("下单时间: ${order.createdAt}", body, false, Paint.Align.LEFT, wrap = true)
        ls += Line("订单号: ${order.orderId.take(20)}", body, false, Paint.Align.LEFT)
        ls += Line("状态: $statusLabel", body, false, Paint.Align.LEFT)
        ls += Line("-", body, false, Paint.Align.LEFT, isRule = true)

        ls += TableLine("名称", "数量", "零售价", "折扣价", header = true)
        for (item in items) {
            ls += TableLine(
                name = "• ${item.productName}",
                qty = "×${item.quantity}",
                retail = "¥${"%.1f".format(item.suggest * item.quantity)}",
                discount = "¥${"%.1f".format((item.discountPrice ?: item.suggest) * item.quantity)}"
            )
        }
        ls += Line("-", body, false, Paint.Align.LEFT, isRule = true)

        val counts = items.sumOf { it.quantity }
        ls += Line("商品总数: $counts", body, false, Paint.Align.LEFT)
        ls += Line("商品小计: ¥${"%.1f".format(order.subtotal)}", body, false, Paint.Align.LEFT)
        ls += Line("优惠金额: ¥${"%.1f".format(order.discount)}", body, false, Paint.Align.LEFT)
        ls += Line("应付总额: ¥${"%.1f".format(order.total)}", 28f, true, Paint.Align.LEFT, spacingAfter = 0.5f)
        ls += Line("-", body, false, Paint.Align.LEFT, isRule = true)
        ls += Line("感谢您的惠顾   欢迎下次光临", body, false, Paint.Align.CENTER)
        return ls
    }

    // 表格四列占可用宽度比例：名称 36% / 数量 14% / 零售价 25% / 折扣价 25%（对齐详情页 0.35/0.15/0.25/0.25）
    private val COL_W = floatArrayOf(0.36f, 0.14f, 0.25f, 0.25f)

    /**
     * 3 倍超采样渲染：先在 1152px 宽位图上绘制（字号/坐标 ×3），再 BILINEAR 缩回 384。
     * 热敏头二值打印，灰边二值化质量取决于超采样密度：3x 比 2x 边缘过渡更细腻。
     * 同时正文字号加大一档（body 24 / table 20），提升 200dpi 出片的最小笔画宽度。
     */
    private const val SS = 3f

    /** 计算 text 在 maxWidth 内按 breakText 规则换行后的行数（与绘制逻辑保持一致：续行去前导空格） */
    private fun countWrappedLines(text: String, maxWidth: Float, paint: Paint): Int {
        var remain = text
        var lines = 1
        while (remain.isNotEmpty()) {
            val n = paint.breakText(remain, true, maxWidth, null)
            if (n <= 0) break
            remain = remain.drop(n).trimStart()
            if (remain.isNotEmpty()) lines++
        }
        return lines
    }

    private fun render(list: List<Entry>): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.BLACK
        val pageW = (PAGE_WIDTH * SS).toInt()
        val marginX = MARGIN_X * SS
        val maxWidth = pageW - 2 * marginX
        val colNamePx = COL_W[0] * maxWidth

        fun entryHeight(e: Entry): Float = when (e) {
            is Line -> {
                val lineH = e.size * SS
                val lines = if (e.wrap && e.align == Paint.Align.LEFT) {
                    paint.textSize = e.size * SS
                    countWrappedLines(e.text, maxWidth, paint)
                } else 1
                lines * lineH + lineH * e.spacingAfter
            }
            is TableLine -> {
                paint.textSize = e.size * SS
                var remain = e.name
                var lines = 1
                while (remain.isNotEmpty()) {
                    val n = paint.breakText(remain, true, colNamePx, null)
                    if (n <= 0) break
                    remain = remain.drop(n)
                    if (remain.isNotEmpty()) lines++
                }
                val rowH = e.size * SS * 1.35f
                lines * rowH + 6f * SS
            }
        }

        var height = 30f * SS
        for (e in list) height += entryHeight(e)
        height += 30f * SS

        val big = Bitmap.createBitmap(pageW, height.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(big)
        canvas.drawColor(Color.WHITE)

        var y = 30f * SS
        for (e in list) {
            when (e) {
                is Line -> {
                    paint.textSize = e.size * SS
                    paint.isFakeBoldText = e.bold
                    paint.textAlign = e.align
                    val x = when (e.align) {
                        Paint.Align.CENTER -> pageW / 2f
                        Paint.Align.RIGHT -> pageW - marginX
                        else -> marginX
                    }
                    val lineH = e.size * SS
                    if (e.isRule) {
                        // 虚线按可用宽度铺满
                        val unit = paint.measureText("-")
                        val text = if (unit > 0) "-".repeat((maxWidth / unit).toInt().coerceAtLeast(1)) else ""
                        canvas.drawText(text, x, y + lineH, paint)
                        y += lineH * (1f + e.spacingAfter)
                    } else if (e.wrap && e.align == Paint.Align.LEFT) {
                        // 超宽自动换行（仅左对齐）：breakText 分行绘制，续行去前导空格
                        var remain = e.text
                        var yy = y
                        while (remain.isNotEmpty()) {
                            val n = paint.breakText(remain, true, maxWidth, null)
                            if (n <= 0) break
                            canvas.drawText(remain.take(n), x, yy + lineH, paint)
                            remain = remain.drop(n).trimStart()
                            yy += lineH
                        }
                        y = yy + lineH * e.spacingAfter
                    } else {
                        // 普通行超宽截断
                        var text = e.text
                        while (text.isNotEmpty() && paint.measureText(text) > maxWidth) {
                            text = text.dropLast(1)
                        }
                        canvas.drawText(text, x, y + lineH, paint)
                        y += lineH * (1f + e.spacingAfter)
                    }
                }
                is TableLine -> {
                    paint.textSize = e.size * SS
                    paint.isFakeBoldText = e.header
                    val rowH = e.size * SS * 1.35f
                    // 名称列左对齐，超宽 breakText 换行（只允许名称换行）
                    paint.textAlign = Paint.Align.LEFT
                    var remain = e.name
                    var yy = y
                    while (remain.isNotEmpty()) {
                        val n = paint.breakText(remain, true, colNamePx, null)
                        if (n <= 0) break
                        canvas.drawText(remain.take(n), marginX, yy + e.size * SS, paint)
                        remain = remain.drop(n)
                        yy += rowH
                    }
                    // 数量/零售价/折扣价 居中（对齐详情表格），超宽降字号兜底
                    paint.textAlign = Paint.Align.CENTER
                    var cx = marginX + colNamePx
                    val cells = arrayOf(e.qty, e.retail, e.discount)
                    for (i in 0..2) {
                        val text = cells[i]
                        var ts = e.size * SS
                        val colPx = COL_W[i + 1] * maxWidth
                        while (ts > 13f * SS && paint.measureText(text) > colPx - 4f * SS) {
                            ts -= 1f * SS
                            paint.textSize = ts
                        }
                        canvas.drawText(text, cx + colPx / 2f, y + e.size * SS, paint)
                        paint.textSize = e.size * SS
                        cx += colPx
                    }
                    y += entryHeight(e)
                }
            }
        }

        return Bitmap.createScaledBitmap(
            big, PAGE_WIDTH, (height / SS).toInt(), true
        )
    }

    private fun emitFrame(out: ByteArrayOutputStream, cmd: Int, payload: ByteArray) {
        out.write(0x51); out.write(0x78); out.write(cmd)
        out.write(0x00); out.write(payload.size); out.write(0x00)
        out.write(payload)
        out.write(crc8(payload))
        out.write(0xFF)
    }

    private fun toV5GFrames(bitmap: Bitmap, energy: Int): ByteArray {
        val w = bitmap.width          // 384
        val h = bitmap.height
        val bpr = w / 8               // 48
        val out = ByteArrayOutputStream()

        emitFrame(out, 0xA4, byteArrayOf(0x33))                       // 质量 quality=3
        emitFrame(out, 0xA6, byteArrayOf(                             // 点阵开始 printLattice
            0xAA.toByte(), 0x55, 0x17, 0x38, 0x44,
            0x5F, 0x5F, 0x5F, 0x44, 0x38, 0x2C
        ))
        emitFrame(                                                    // 能量 energy（2 字节小端）
            out, 0xAF,
            byteArrayOf((energy and 0xFF).toByte(), ((energy shr 8) and 0xFF).toByte())
        )
        emitFrame(out, 0xBE, byteArrayOf(0x00))                       // 打印模式 img
        emitFrame(out, 0xBD, byteArrayOf(0x50))                       // 速度 speed=80（块内）

        // 二值化亮度阈值：热敏头为二值（每点只有加热/不加热），MX11 固件忽略 AF 能量缩放，
        // 浓度通过黑点密度模拟——阈值越低只有字体深色核心变黑（笔画细=浅），阈值越高灰边全部变黑（浓黑）
        val threshold = darkThreshold(energy)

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
                    if (x < w) {
                        val px = argb[x]
                        val lum = (px shr 16 and 0xFF) * 299 +
                            (px shr 8 and 0xFF) * 587 +
                            (px and 0xFF) * 114
                        if (lum / 1000 < threshold) b = b or (1 shl bit)
                    }
                }
                rowPayload[bx] = b.toByte()
            }
            emitFrame(out, 0xA2, rowPayload)
        }

        emitFrame(out, 0xBD, byteArrayOf(0x50))                       // 速度（块后再追加一次）
        emitFrame(out, 0xA1, byteArrayOf(0x30, 0x00))                 // 走纸 ×1
        emitFrame(out, 0xA6, byteArrayOf(                             // 点阵结束 finishLattice
            0xAA.toByte(), 0x55, 0x17, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x17
        ))
        emitFrame(out, 0xA3, byteArrayOf(0x00))                       // getDevState

        return out.toByteArray()
    }

    /**
     * 浓度（能量值）→ 二值化亮度阈值（0-255），6000~12000 线性映射到 128~250：
     * 浅 6000→128（仅深色核心变黑，笔画最细）、中 8400→176、深 10800→225、默认 12000→250（灰边全黑）。
     */
    private fun darkThreshold(energy: Int): Int {
        val e = energy.coerceIn(6000, 12000)
        return 128 + (e - 6000) * (250 - 128) / (12000 - 6000)
    }
}
