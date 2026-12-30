package com.business.shopcart.ui.printer

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.business.shopcart.App
import com.business.shopcart.data.entity.OrderEntity
import com.business.shopcart.data.entity.OrderItemEntity
import com.business.shopcart.databinding.ActivityPrintPreviewBinding
import com.business.shopcart.printer.BitmapReceiptGenerator
import com.business.shopcart.util.Ui
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 打印预览页：上方小票位图预览（与打印输出一致），下方浓度/份数选择，底部返回/打印。
 * Intent 传 orderId，进入后在 IO 线程从数据库查订单与明细再渲染预览。
 */
class PrintPreviewActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPrintPreviewBinding
    private val app: App get() = App.get()

    private var order: OrderEntity? = null
    private var items: List<OrderItemEntity> = emptyList()
    private var printing = false

    companion object {
        const val EXTRA_ORDER_ID = "orderId"
        const val EXTRA_SHOW_COST = "showCost"
        private const val DEFAULT_COPIES = 1
        private const val MAX_COPIES = 99
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPrintPreviewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { finish() }

        val orderId = intent.getStringExtra(EXTRA_ORDER_ID)
        if (orderId.isNullOrBlank()) {
            Ui.error(binding.root, "订单号缺失")
            finish()
            return
        }

        binding.btnBack.setOnClickListener { finish() }
        binding.btnPrint.setOnClickListener { doPrint() }
        binding.btnMinus.setOnClickListener { adjustCopies(-1) }
        binding.btnPlus.setOnClickListener { adjustCopies(1) }
        binding.etCopies.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) normalizeCopies()
        }

        loadOrder(orderId)
    }

    private fun loadOrder(orderId: String) {
        lifecycleScope.launch {
            val (o, list) = withContext(Dispatchers.IO) {
                app.orderManager.orderById(orderId) to app.orderManager.itemsOf(orderId)
            }
            if (o == null) {
                Ui.error(binding.root, "订单不存在")
                finish()
                return@launch
            }
            order = o
            items = list
            val bitmap = withContext(Dispatchers.IO) {
                BitmapReceiptGenerator.renderReceiptBitmap(o, list)
            }
            binding.ivReceiptPreview.setImageBitmap(bitmap)
        }
    }

    private fun currentCopies(): Int =
        binding.etCopies.text?.toString()?.toIntOrNull() ?: DEFAULT_COPIES

    private fun adjustCopies(delta: Int) {
        val next = (currentCopies() + delta).coerceIn(1, MAX_COPIES)
        binding.etCopies.setText(next.toString())
    }

    private fun normalizeCopies() {
        binding.etCopies.setText(currentCopies().coerceIn(1, MAX_COPIES).toString())
    }

    private fun selectedEnergy(): Int = when (binding.rgDensity.checkedRadioButtonId) {
        com.business.shopcart.R.id.rbLight -> 6000
        com.business.shopcart.R.id.rbDark -> 10800
        else -> 8400
    }

    private fun doPrint() {
        if (printing) return
        val o = order ?: return
        if (!app.printerManager.isConnected()) {
            Ui.error(binding.root, "打印机未连接，请返回订单详情先连接打印机")
            return
        }
        printing = true
        binding.btnPrint.isEnabled = false
        binding.btnPrint.text = "打印中..."
        val copies = currentCopies().coerceIn(1, MAX_COPIES)
        val energy = selectedEnergy()
        lifecycleScope.launch {
            val (success, error) = withContext(Dispatchers.IO) {
                app.printerManager.printOrder(o, items, copies, energy)
            }
            printing = false
            if (success) {
                Ui.ok(binding.root, "已发送 $copies 份到打印机")
                // 打印成功自动返回订单详情，详情页按钮将显示"打印完成"（禁用）
                returnToCaller()
                finish()
            } else {
                binding.btnPrint.isEnabled = true
                binding.btnPrint.text = "打印"
                Ui.error(binding.root, "打印失败: $error")
            }
        }
    }

    /** 打印成功后回传 orderId/showCost，OrdersActivity 据此重开订单详情 */
    private fun returnToCaller() {
        val orderId = intent.getStringExtra(EXTRA_ORDER_ID) ?: return
        val result = android.content.Intent()
        result.putExtra(EXTRA_ORDER_ID, orderId)
        result.putExtra(EXTRA_SHOW_COST, intent.getBooleanExtra(EXTRA_SHOW_COST, false))
        setResult(RESULT_OK, result)
    }
}
