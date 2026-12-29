package com.business.shopcart.ui.checkout

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.business.shopcart.App
import com.business.shopcart.databinding.ActivityCheckoutBinding
import com.business.shopcart.ui.orders.OrdersActivity
import com.business.shopcart.util.AddressCodec
import com.business.shopcart.util.Ui
import com.business.shopcart.util.showStyled
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/** 结算页：确认收货人、商品明细四列表格、金额汇总，提交下单（事务写库+扣库存）后跳订单页 */
class CheckoutActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ADDRESS = "extra_address"
        const val PAYMENT_CASH = "cash"
    }

    private lateinit var binding: ActivityCheckoutBinding
    private val app: App get() = App.get()
    private var address: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCheckoutBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { finish() }

        address = intent.getStringExtra(EXTRA_ADDRESS) ?: ""
        updateOrderInfo()

        binding.btnSubmit.setOnClickListener { submitOrder() }
    }

    private fun updateOrderInfo() {
        val decoded = AddressCodec.decode(address)
        if (decoded != null) {
            binding.tvReceiverName.text = "收货人：${decoded.first}"
            binding.tvReceiverPhone.text = "电话：${decoded.second}"
            binding.tvReceiverAddress.text = "地址：${decoded.third}"
        } else {
            binding.tvReceiverName.text = "收货人：--"
            binding.tvReceiverPhone.text = "电话：--"
            binding.tvReceiverAddress.text = "地址：--"
        }

        val subtotal = app.cart.items.values.sumOf { it.suggest * it.quantity }
        val discount = app.cart.itemDiscount
        binding.tvSubtotal.text = "商品总价: ¥${"%.1f".format(subtotal)}"
        binding.tvDiscount.text = "优惠金额: ¥${"%.1f".format(discount)}"
        binding.tvTotal.text = "应付总额: ¥${"%.1f".format(subtotal - discount)}"

        renderItemsTable()
    }

    private fun renderItemsTable() {
        binding.itemsContainer.removeAllViews()
        if (app.cart.items.isEmpty()) {
            val empty = TextView(this).apply {
                text = "暂无商品"
                gravity = Gravity.CENTER
                textSize = 12f
            }
            binding.itemsContainer.addView(empty)
            return
        }
        binding.itemsContainer.addView(makeRow("名称", "数量", "零售价", "折扣价", bold = true))
        for (item in app.cart.items.values) {
            val original = item.suggest * item.quantity
            val dp = item.discountPrice ?: item.suggest
            val discounted = dp * item.quantity
            binding.itemsContainer.addView(
                makeRow("• ${item.productName}", "×${item.quantity}",
                    "¥${"%.1f".format(original)}", "¥${"%.1f".format(discounted)}")
            )
        }
    }

    private fun makeRow(c1: String, c2: String, c3: String, c4: String, bold: Boolean = false): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        fun cell(text: String, weight: Float, center: Boolean) {
            val tv = TextView(this).apply {
                this.text = text
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight)
                gravity = if (center) Gravity.CENTER else (Gravity.CENTER_VERTICAL or Gravity.START)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(2, 4, 2, 4)
            }
            row.addView(tv)
        }
        cell(c1, 0.35f, false)
        cell(c2, 0.15f, true)
        cell(c3, 0.25f, true)
        cell(c4, 0.25f, true)
        return row
    }

    /** 提交前逐项校验库存，通过则调用 OrderManager.placeOrder 事务下单 */
    private fun submitOrder() {
        val user = app.currentUser ?: run {
            Ui.error(binding.root, "请先登录")
            return
        }
        if (app.cart.itemCount == 0) {
            Ui.error(binding.root, "购物车为空")
            return
        }
        lifecycleScope.launch {
            // 库存检查
            for (item in app.cart.items.values) {
                val product = app.inventoryManager.getProduct(item.productId)
                if (product == null || product.stock < item.quantity) {
                    Ui.error(binding.root, "商品 ${item.productName} 库存不足")
                    return@launch
                }
            }
            val order = app.orderManager.placeOrder(user, app.cart, address, PAYMENT_CASH)
            showOrderCreatedDialog(order.orderId, order.total, order.address, order.paymentMethod)
        }
    }

    private fun showOrderCreatedDialog(orderId: String, total: Double, address: String, payment: String) {
        val message = "订单号：${orderId.take(20)}\n" +
            "支付金额：¥${"%.1f".format(total)}\n" +
            "收货地址：$address\n" +
            "支付方式：$payment\n" +
            "订单状态：已完成"
        MaterialAlertDialogBuilder(this)
            .setTitle("订单创建成功")
            .setMessage(message)
            .setPositiveButton("查看订单") { _, _ ->
                startActivity(Intent(this, OrdersActivity::class.java))
                finish()
            }
            .setNegativeButton("返回购物车") { _, _ -> finish() }
            .showStyled()
    }
}
