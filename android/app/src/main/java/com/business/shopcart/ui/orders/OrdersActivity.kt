package com.business.shopcart.ui.orders

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.business.shopcart.App
import com.business.shopcart.R
import com.business.shopcart.data.OrderManager
import com.business.shopcart.data.entity.OrderEntity
import com.business.shopcart.data.entity.OrderItemEntity
import com.business.shopcart.databinding.ActivityOrdersBinding
import com.business.shopcart.printer.OrderImageGenerator
import com.business.shopcart.ui.common.OrderPickDialog
import com.business.shopcart.ui.printer.PrintPreviewActivity
import com.business.shopcart.ui.printer.PrinterConnectActivity
import com.business.shopcart.util.Ui
import com.business.shopcart.util.showStyled
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class OrdersActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOrdersBinding
    private val app: App get() = App.get()
    private val timeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOrdersBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_refresh -> {
                    Ui.ok(binding.root, "订单已刷新")
                    true
                }
                else -> false
            }
        }

        binding.rowMyOrders.setOnClickListener { showMyOrders() }
        binding.rowHistoryOrders.setOnClickListener { showHistoryOrders() }
        binding.rowProfitStats.setOnClickListener { showProfitSelectYear() }
    }

    // ===== 我的订单 =====

    private fun showMyOrders() {
        val user = app.currentUser ?: run {
            Ui.error(binding.root, "请先登录")
            return
        }
        lifecycleScope.launch {
            val orders = app.orderManager.ordersByUser(user.phone)
            if (orders.isEmpty()) {
                MaterialAlertDialogBuilder(this@OrdersActivity)
                    .setTitle("我的订单")
                    .setMessage("暂无订单记录")
                    .setPositiveButton("关闭", null)
                    .showStyled()
                return@launch
            }
            val countMap = orders.associate { it.orderId to app.orderManager.itemsOf(it.orderId).sumOf { i -> i.quantity } }
            showOrderListDialog("我的订单", orders.asReversed(), countMap)
        }
    }

    private fun showOrderListDialog(title: String, orders: List<OrderEntity>, countMap: Map<String, Int>) {
        OrderPickDialog.show(
            activity = this,
            title = title,
            orders = orders,
            extra = { "共${countMap[it.orderId] ?: 0}件" },
            onLongPress = { showOrderLongPressMenu(it) { showMyOrders() } },
            onPick = { showOrderDetail(it, showCost = false, onBack = { showMyOrders() }) }
        )
    }

    // ===== 历史订单 =====

    private fun showHistoryOrders() {
        lifecycleScope.launch {
            val allOrders = app.orderManager.allOrders()
            if (allOrders.isEmpty()) {
                MaterialAlertDialogBuilder(this@OrdersActivity)
                    .setTitle("历史订单")
                    .setMessage("暂无历史订单记录")
                    .setPositiveButton("关闭", null)
                    .showStyled()
                return@launch
            }
            val totalOrders = allOrders.size
            val totalAmount = allOrders.sumOf { it.total }
            val completedOrders = allOrders.count { it.status == "delivered" }
            val stats = "总订单数：$totalOrders\n总金额：¥${"%.1f".format(totalAmount)}\n已完成订单：$completedOrders"

            val recent = allOrders.sortedByDescending { it.createdAt }.take(5)
            val view = layoutInflater.inflate(R.layout.dialog_history_orders, null)
            view.findViewById<android.widget.TextView>(R.id.tvOrderStats).text = stats
            val rv = view.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvRecentOrders)
            rv.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@OrdersActivity)
            var dialog: androidx.appcompat.app.AlertDialog? = null
            rv.adapter = OrderPickDialog.OrderAdapter(recent, false, null, null, null, null) { order ->
                dialog?.dismiss()
                showOrderDetail(order, showCost = false, onBack = { showHistoryOrders() })
            }
            dialog = MaterialAlertDialogBuilder(this@OrdersActivity)
                .setTitle("历史订单统计")
                .setView(view)
                .setNegativeButton("关闭", null)
                .setPositiveButton("全部订单") { _, _ -> lifecycleScope.launch { showAllOrders(allOrders) } }
                .showStyled()
        }
    }

    private suspend fun showAllOrders(allOrders: List<OrderEntity>) {
        val countMap = allOrders.associate { it.orderId to app.orderManager.itemsOf(it.orderId).sumOf { i -> i.quantity } }
        OrderPickDialog.show(
            activity = this,
            title = "所有订单详情",
            orders = allOrders.asReversed(),
            showUser = true,
            extra = { "共${countMap[it.orderId] ?: 0}件" },
            onLongPress = { showOrderLongPressMenu(it) { reloadAllOrders() } },
            onPick = { showOrderDetail(it, showCost = false, onBack = { reloadAllOrders() }) },
            positiveText = "导出数据",
            onPositive = { exportOrdersCsv() }
        )
    }

    private fun reloadAllOrders() {
        lifecycleScope.launch { showAllOrders(app.orderManager.allOrders()) }
    }

    // ===== 订单导出 =====

    private fun exportOrdersCsv() {
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val orders = app.orderManager.allOrders()
                if (orders.isEmpty()) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        Ui.info(this@OrdersActivity, "暂无订单可导出")
                    }
                    return@launch
                }
                val sb = StringBuilder()
                sb.append('﻿')
                sb.append("订单号,下单人,收货人地址,下单时间,状态,商品名称,数量,零售价,折扣价,商品小计,优惠金额,应付总额\n")
                for (order in orders) {
                    val items = app.orderManager.itemsOf(order.orderId)
                    for (item in items) {
                        val dp = item.discountPrice ?: item.suggest
                        sb.append(csv(order.orderId)).append(',')
                            .append(csv(order.userName)).append(',')
                            .append(csv(order.address)).append(',')
                            .append(csv(order.createdAt)).append(',')
                            .append(OrderManager.STATUS_LABELS[order.status] ?: order.status).append(',')
                            .append(csv(item.productName)).append(',')
                            .append(item.quantity).append(',')
                            .append(item.suggest).append(',')
                            .append(dp).append(',')
                            .append(order.subtotal).append(',')
                            .append(order.discount).append(',')
                            .append(order.total).append('\n')
                    }
                }
                val filename = "orders_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".csv"
                val path = saveTextToDownloads(sb.toString(), filename)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    Ui.ok(binding.root, "已导出到下载/ShopCart/$filename")
                }
            } catch (e: Exception) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    Ui.error(binding.root, "导出失败: ${e.message}")
                }
            }
        }
    }

    private fun csv(v: String): String =
        if (v.contains(',') || v.contains('"') || v.contains('\n')) {
            "\"" + v.replace("\"", "\"\"") + "\""
        } else v

    private fun saveTextToDownloads(content: String, filename: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ShopCart")
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法创建导出文件")
            contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
                ?: throw IllegalStateException("无法写入导出文件")
            return uri.toString()
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ShopCart")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, filename)
            FileOutputStream(file).use { it.write(content.toByteArray()) }
            MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf("text/csv"), null)
            return file.absolutePath
        }
    }

    // ===== 利润统计 =====

    private fun showProfitSelectYear() {
        lifecycleScope.launch {
            val orders = app.orderManager.allOrders()
            val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            // 最早订单年份～明年，默认当前年
            val minYear = orders.mapNotNull { it.createdAt.take(4).toIntOrNull() }.minOrNull() ?: currentYear
            val density = resources.displayMetrics.density
            val picker = android.widget.NumberPicker(this@OrdersActivity).apply {
                this.minValue = minYear
                this.maxValue = currentYear + 1
                value = currentYear
                wrapSelectorWheel = false
            }
            val container = android.widget.LinearLayout(this@OrdersActivity).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                val padH = (24 * density).toInt()
                setPadding(padH, (8 * density).toInt(), padH, 0)
                addView(
                    picker,
                    android.widget.LinearLayout.LayoutParams(
                        (140 * density).toInt(),
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL }
                )
            }
            MaterialAlertDialogBuilder(this@OrdersActivity)
                .setTitle("利润统计")
                .setView(container)
                .setNegativeButton("关闭", null)
                .setPositiveButton("查看详情") { _, _ -> showProfitStats(picker.value.toString()) }
                .showStyled()
        }
    }

    private fun calcOrderProfit(order: OrderEntity, items: List<OrderItemEntity>): Double {
        val cost = items.sumOf { it.price * it.quantity }
        return order.total - cost
    }

    private data class MonthStat(var count: Int = 0, var amount: Double = 0.0, var profit: Double = 0.0, val ids: MutableList<String> = mutableListOf())

    private fun showProfitStats(year: String) {
        lifecycleScope.launch {
            val allOrders = app.orderManager.allOrders().sortedByDescending { it.createdAt }
            val monthly = Array(13) { MonthStat() }
            for (order in allOrders) {
                if (order.createdAt.take(4) != year) continue
                val month = order.createdAt.substring(5, 7).toIntOrNull() ?: continue
                val items = app.orderManager.itemsOf(order.orderId)
                monthly[month].count += 1
                monthly[month].amount += order.total
                monthly[month].profit += calcOrderProfit(order, items)
                monthly[month].ids.add(order.orderId)
            }
            val yearProfit = monthly.sumOf { it.profit }
            val yearAmount = monthly.sumOf { it.amount }
            val yearCount = monthly.sumOf { it.count }

            val summary = "年度订单数: $yearCount\n年度销售额: ¥${"%.1f".format(yearAmount)}\n年度总利润: ¥${"%.1f".format(yearProfit)}"

            // 年度汇总 + 按月卡片同屏展示，点卡片看当月订单明细
            val months = (1..12).filter { monthly[it].count > 0 }
            val view = layoutInflater.inflate(R.layout.dialog_yearly_stats, null)
            view.findViewById<android.widget.TextView>(R.id.tvYearSummary).text = summary
            val rv = view.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvYearMonths)
            rv.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@OrdersActivity)
            rv.adapter = MonthlyStatAdapter(months, monthly) { m ->
                showMonthOrderDetail(m, monthly[m].ids, monthly[m].profit)
            }
            MaterialAlertDialogBuilder(this@OrdersActivity)
                .setTitle("${year}年利润统计")
                .setView(view)
                .setNegativeButton("关闭", null)
                .showStyled()
        }
    }

    private inner class MonthlyStatAdapter(
        private val months: List<Int>,
        private val monthly: Array<MonthStat>,
        private val onClick: (Int) -> Unit
    ) : androidx.recyclerview.widget.RecyclerView.Adapter<MonthlyStatAdapter.VH>() {

        inner class VH(val b: com.business.shopcart.databinding.ItemMonthStatBinding) :
            androidx.recyclerview.widget.RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int) =
            VH(com.business.shopcart.databinding.ItemMonthStatBinding.inflate(layoutInflater, parent, false))

        override fun getItemCount() = months.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val m = months[position]
            val s = monthly[m]
            h.b.tvMonth.text = "${m}月"
            h.b.tvMonthCount.text = "订单数：${s.count}"
            h.b.tvMonthAmount.text = "销售额：¥${"%.1f".format(s.amount)}"
            h.b.tvMonthProfit.text = "利润：¥${"%.1f".format(s.profit)}"
            h.b.root.setOnClickListener { onClick(m) }
        }
    }

    private fun showMonthOrderDetail(month: Int, idList: List<String>, monthProfit: Double) {
        lifecycleScope.launch {
            val monthOrders = app.orderManager.allOrders().filter { it.orderId in idList }
            val profitMap = monthOrders.associate { order ->
                order.orderId to calcOrderProfit(order, app.orderManager.itemsOf(order.orderId))
            }
            OrderPickDialog.show(
                activity = this@OrdersActivity,
                title = "${month}月订单明细(利润¥${"%.1f".format(monthProfit)})",
                orders = monthOrders.asReversed(),
                extra = { order -> "利润：¥${"%.1f".format(profitMap[order.orderId] ?: 0.0)}" },
                onPick = {
                    showOrderDetail(it, showCost = true, onBack = { showMonthOrderDetail(month, idList, monthProfit) })
                }
            )
        }
    }

    // ===== 订单详情 =====

    /** 最近一次订单详情的"返回"回调：连接打印机/打印成功后重开详情时复用 */
    private var detailOnBack: (() -> Unit)? = null

    /** 打印预览返回（打印成功 RESULT_OK）：重开订单详情，打印按钮显示"打印完成"并禁用 */
    private val printPreviewLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) reopenOrderDetail(result.data, justPrinted = true)
        }

    /** 从订单详情跳连接打印机的返回：成功后重开当前订单详情，按钮自动变为"打印" */
    private val printerConnectLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) reopenOrderDetail(result.data)
        }

    /** 连接/打印成功回传 orderId+showCost，按缓存的 onBack 重开订单详情；justPrinted=true 时打印按钮显示"打印完成"并禁用 */
    private fun reopenOrderDetail(data: android.content.Intent?, justPrinted: Boolean = false) {
        if (data == null) return
        val orderId = data.getStringExtra(com.business.shopcart.ui.printer.PrinterConnectActivity.EXTRA_ORDER_ID)
            ?: return
        val showCost = data.getBooleanExtra(
            com.business.shopcart.ui.printer.PrinterConnectActivity.EXTRA_SHOW_COST, false
        )
        lifecycleScope.launch {
            val o = app.orderManager.orderById(orderId) ?: return@launch
            showOrderDetail(o, showCost, detailOnBack ?: {}, justPrinted)
        }
    }

    private fun showOrderDetail(order: OrderEntity, showCost: Boolean, onBack: () -> Unit, justPrinted: Boolean = false) {
        detailOnBack = onBack
        lifecycleScope.launch {
            val items = app.orderManager.itemsOf(order.orderId)

            val view = layoutInflater.inflate(R.layout.dialog_import_order_detail, null)
            view.findViewById<android.widget.TextView>(R.id.tvOrderInfo).text = buildOrderInfoText(order)
            val table = view.findViewById<android.widget.LinearLayout>(R.id.llItemsTable)
            if (showCost) {
                val weights = floatArrayOf(0.28f, 0.12f, 0.35f, 0.25f)
                table.addView(makeTableRow(listOf("名称", "数量", "成本/零售", "折扣价"), weights, bold = true))
                for (item in items) {
                    val retail = item.suggest
                    val cost = item.price
                    val dp = item.discountPrice ?: retail
                    table.addView(makeTableRow(listOf(
                        "• ${item.productName}", "×${item.quantity}",
                        "¥${"%.1f".format(cost * item.quantity)}/¥${"%.1f".format(retail * item.quantity)}",
                        "¥${"%.1f".format(dp * item.quantity)}"
                    ), weights))
                }
            } else {
                val weights = floatArrayOf(0.35f, 0.15f, 0.25f, 0.25f)
                table.addView(makeTableRow(listOf("名称", "数量", "零售价", "折扣价"), weights, bold = true))
                for (item in items) {
                    val retail = item.suggest
                    val dp = item.discountPrice ?: retail
                    table.addView(makeTableRow(listOf(
                        "• ${item.productName}", "×${item.quantity}",
                        "¥${"%.1f".format(retail * item.quantity)}",
                        "¥${"%.1f".format(dp * item.quantity)}"
                    ), weights))
                }
            }
            view.findViewById<android.widget.TextView>(R.id.tvOrderSummary).text = buildOrderSummaryText(order, items)

            val printerConnected = app.printerManager.isConnected()
            // 打印完成后本次详情显示"打印完成"（禁用）；其他情况按连接状态切换
            val printLabel = when {
                justPrinted -> "打印完成"
                printerConnected -> "打印"
                else -> "连接打印机"
            }
            val builder = MaterialAlertDialogBuilder(this@OrdersActivity)
                .setTitle("订单详情")
                .setView(view)
                .setNeutralButton("返回") { _, _ -> onBack() }
                .setPositiveButton(printLabel) { dialog, _ ->
                    if (justPrinted) return@setPositiveButton
                    if (printerConnected) {
                        openPrintPreview(order, showCost)
                    } else {
                        dialog.dismiss()
                        val intent = Intent(this@OrdersActivity, PrinterConnectActivity::class.java)
                        intent.putExtra(PrinterConnectActivity.EXTRA_ORDER_ID, order.orderId)
                        intent.putExtra(PrinterConnectActivity.EXTRA_SHOW_COST, showCost)
                        printerConnectLauncher.launch(intent)
                    }
                }
                .setNegativeButton("保存") { _, _ -> saveOrderImage(order, items) }
            builder.showStyled().also { dialog ->
                // 打印完成后禁用"打印完成"按钮，防重复打印
                if (justPrinted) {
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)?.isEnabled = false
                }
                // 三按钮全改自然宽度 + Space 推开，防"连接打印机"5 字在均分宽度下被截断
                val bar = listOfNotNull(
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE),
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL),
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                ).firstOrNull()?.parent as? android.widget.LinearLayout ?: return@also
                val visible = (0 until bar.childCount)
                    .map { bar.getChildAt(it) }
                    .filter { it.visibility == android.view.View.VISIBLE && it is android.widget.Button }
                if (visible.size == 3) {
                    for (v in visible) {
                        v.layoutParams = android.widget.LinearLayout.LayoutParams(
                            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                    }
                    for (i in 1..2) {
                        bar.addView(
                            android.widget.Space(bar.context),
                            bar.indexOfChild(visible[i]),
                            android.widget.LinearLayout.LayoutParams(0, 1, 1f)
                        )
                    }
                }
            }
        }
    }

    private fun openPrintPreview(order: OrderEntity, showCost: Boolean) {
        val intent = Intent(this, PrintPreviewActivity::class.java)
        intent.putExtra(PrintPreviewActivity.EXTRA_ORDER_ID, order.orderId)
        intent.putExtra(PrintPreviewActivity.EXTRA_SHOW_COST, showCost)
        printPreviewLauncher.launch(intent)
    }

    private fun buildOrderInfoText(order: OrderEntity): android.text.SpannableString {
        val sb = StringBuilder()
        val parts = order.address.split("~")
        val recipient = if (parts.size >= 2) parts.dropLast(1).joinToString("~") else order.address
        val addr = if (parts.size >= 2) parts.last() else order.address
        sb.append("收货人: $recipient\n")
        sb.append("收货地址: $addr\n")
        sb.append("下单时间: ${order.userName}~${order.createdAt}\n")
        sb.append("订单号: ${order.orderId.take(20)}\n")
        val statusLabel = OrderManager.STATUS_LABELS[order.status] ?: order.status
        sb.append("状态: $statusLabel")
        val spanStart = sb.length - statusLabel.length
        return android.text.SpannableString(sb.toString()).apply {
            setSpan(
                android.text.style.ForegroundColorSpan(Ui.orderStatusColor(order.status)),
                spanStart, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            setSpan(
                android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                spanStart, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private fun buildOrderSummaryText(order: OrderEntity, items: List<OrderItemEntity>): String {
        val counts = items.sumOf { it.quantity }
        return "\n----------- 金额汇总 -----------\n" +
            "商品总数: $counts\n" +
            "商品小计: ¥${"%.1f".format(order.subtotal)}\n" +
            "优惠金额: ¥${"%.1f".format(order.discount)}\n" +
            "应付总额: ¥${"%.1f".format(order.total)}"
    }

    /** 与结算页商品详情一致的四列表格行：名称列左对齐可换行，其余列水平垂直居中 */
    private fun makeTableRow(cols: List<String>, weights: FloatArray, bold: Boolean = false): android.widget.LinearLayout {
        val row = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        for (i in cols.indices) {
            val tv = android.widget.TextView(this).apply {
                text = cols[i]
                textSize = 11f
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, weights[i])
                gravity = if (i == 0) (android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START) else android.view.Gravity.CENTER
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(2, 4, 2, 4)
            }
            row.addView(tv)
        }
        return row
    }

    /** 长按订单条目：修改状态 / 删除订单，两个按钮分别浅蓝、浅红底 */
    private fun showOrderLongPressMenu(order: OrderEntity, onChanged: () -> Unit) {
        val density = resources.displayMetrics.density
        var dialog: androidx.appcompat.app.AlertDialog? = null
        fun menuButton(
            label: String,
            bg: Int,
            fg: Int,
            onClick: (androidx.appcompat.app.AlertDialog) -> Unit
        ) = com.google.android.material.button.MaterialButton(this).apply {
            text = label
            textSize = 14f
            setTextColor(fg)
            backgroundTintList = android.content.res.ColorStateList.valueOf(bg)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * density).toInt() }
            setOnClickListener { dialog?.let(onClick) }
        }
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val padH = (24 * density).toInt()
            setPadding(padH, (8 * density).toInt(), padH, 0)
            addView(menuButton("修改状态", 0xFFE3F2FD.toInt(), 0xFF1565C0.toInt()) { d ->
                d.dismiss(); showStatusPicker(order, onChanged)
            })
            addView(menuButton("删除订单", 0xFFFFEBEE.toInt(), 0xFFC62828.toInt()) { d ->
                d.dismiss(); confirmDeleteOrder(order, onChanged)
            })
        }
        dialog = MaterialAlertDialogBuilder(this)
            .setTitle("订单号：${order.orderId.take(20)}")
            .setView(container)
            .setNegativeButton("取消", null)
            .showStyled()
    }

    /** 单选状态列表，选中即更新并刷新来源列表 */
    private fun showStatusPicker(order: OrderEntity, onChanged: () -> Unit) {
        val statuses = OrderManager.STATUS_LABELS.keys.toList()
        val labels = OrderManager.STATUS_LABELS.values.toTypedArray()
        val checked = statuses.indexOf(order.status).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("修改订单状态")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val newStatus = statuses[which]
                dialog.dismiss()
                lifecycleScope.launch {
                    app.orderManager.updateStatus(order.orderId, newStatus)
                    Ui.ok(binding.root, "状态已更新为：${OrderManager.STATUS_LABELS[newStatus]}")
                    onChanged()
                }
            }
            .setNegativeButton("取消", null)
            .showStyled()
    }

    private fun confirmDeleteOrder(order: OrderEntity, onDeleted: () -> Unit = {}) {
        MaterialAlertDialogBuilder(this)
            .setTitle("确认删除")
            .setMessage("订单号：${order.orderId.take(20)}\n收货人信息：${order.address}\n金额：¥${"%.1f".format(order.total)} | 时间：${order.createdAt.take(16)}")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认") { _, _ ->
                lifecycleScope.launch {
                    app.orderManager.deleteOrder(order.orderId)
                    Ui.ok(binding.root, "订单已删除")
                    onDeleted()
                }
            }
            .showStyled()
    }

    // ===== 保存长图 =====

    private fun saveOrderImage(order: OrderEntity, items: List<OrderItemEntity>) {
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                val filename = "order_${order.orderId.take(8)}_$timestamp.png"
                val bitmap = OrderImageGenerator.generate(order, items)
                val path = saveBitmapToGallery(bitmap, filename)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    Ui.ok(binding.root, "已保存到相册/ShopCart/$filename")
                }
            } catch (e: Exception) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    Ui.error(binding.root, "保存失败: ${e.message}")
                }
            }
        }
    }

    private fun saveBitmapToGallery(bitmap: Bitmap, filename: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ShopCart")
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法创建媒体文件")
            contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                ?: throw IllegalStateException("无法写入媒体文件")
            return uri.toString()
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "ShopCart")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, filename)
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf("image/png"), null)
            return file.absolutePath
        }
    }
}
