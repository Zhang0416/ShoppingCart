package com.business.shopcart.ui.cart

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.business.shopcart.App
import com.business.shopcart.R
import com.business.shopcart.data.CartItem
import com.business.shopcart.data.entity.Address
import com.business.shopcart.data.entity.OrderEntity
import com.business.shopcart.data.entity.OrderItemEntity
import com.business.shopcart.databinding.ActivityCartBinding
import com.business.shopcart.ui.checkout.CheckoutActivity
import com.business.shopcart.ui.common.AddressFormDialog
import com.business.shopcart.ui.common.OrderPickDialog
import com.business.shopcart.ui.product.ProductListActivity
import com.business.shopcart.util.AddressCodec
import com.business.shopcart.util.ImageLoader
import com.business.shopcart.util.Ui
import com.business.shopcart.util.showStyled
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

class CartActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCartBinding
    private val app: App get() = App.get()
    private lateinit var adapter: CartAdapter

    private var hasSelectedAddress = false
    private var selectedAddress: String = ""
    /** 当前选中收件人是否存在匹配的历史订单（决定导入折扣是否可用） */
    private var addressHasOrders = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCartBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_refresh -> {
                    Ui.ok(binding.root, "购物车已刷新")
                    updateCart()
                    true
                }
                else -> false
            }
        }

        adapter = CartAdapter()
        binding.rvCart.layoutManager = LinearLayoutManager(this)
        binding.rvCart.adapter = adapter

        binding.btnSelectAddress.setOnClickListener { openAddressMenu() }
        binding.btnImport.setOnClickListener { showImportOrders() }
        binding.btnCheckout.setOnClickListener { checkout() }
    }

    override fun onResume() {
        super.onResume()
        updateCart()
    }

    private fun updateCart() {
        if (app.cart.itemCount == 0) {
            binding.rvCart.visibility = View.GONE
            binding.cardAddress.visibility = View.GONE
            binding.tvEmpty.visibility = View.VISIBLE
            binding.tvTotal.text = " 购物车为空 "
            binding.btnCheckout.text = "去选购"
            binding.btnImport.isEnabled = false
            binding.btnImport.backgroundTintList =
                android.content.res.ColorStateList.valueOf(0xFF808080.toInt())
            return
        }
        binding.rvCart.visibility = View.VISIBLE
        binding.cardAddress.visibility = View.VISIBLE
        binding.tvEmpty.visibility = View.GONE
        binding.btnCheckout.text = "去结算"
        applyImportButtonState()

        adapter.refresh()

        val itemDiscount = app.cart.itemDiscount
        val couponDiscount = app.cart.discount
        val total = app.cart.total
        binding.tvTotal.text = if (itemDiscount > 0 || couponDiscount > 0) {
            val d = itemDiscount + couponDiscount
            "数量: ${app.cart.itemCount}\n优惠: ¥${"%.1f".format(d)}\n总价: ¥${"%.1f".format(total)}"
        } else {
            "数量: ${app.cart.itemCount}\n总价: ¥${"%.1f".format(total)}"
        }
    }

    // ===== 地址 =====

    private fun openAddressMenu(preselectId: Long? = null) {
        val user = app.currentUser ?: return
        lifecycleScope.launch {
            val addresses = app.userManager.listAddresses(user.id)
            val dialog = MaterialAlertDialogBuilder(this@CartActivity)
                .setTitle("选择收件人信息")
                .setView(R.layout.dialog_address_pick)
                .setPositiveButton("新增地址", null)
                .setNegativeButton("取消", null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    dialog.dismiss()
                    AddressFormDialog.show(this@CartActivity, user.id) { newAddr ->
                        openAddressMenu(newAddr?.id)
                    }
                }
                val rv = dialog.findViewById<RecyclerView>(R.id.rvPickAddresses)
                rv?.layoutManager = LinearLayoutManager(this@CartActivity)
                rv?.adapter = AddressPickAdapter(addresses, preselectId) { addr ->
                    dialog.dismiss()
                    selectedAddress = AddressCodec.encode(addr.name, addr.phone, addr.address)
                    hasSelectedAddress = true
                    binding.tvAddress.text = selectedAddress
                    lifecycleScope.launch {
                        addressHasOrders = loadRecipientOrders().isNotEmpty()
                        applyImportButtonState()
                    }
                }
            }
            dialog.show()
            Ui.styleDialogButtons(dialog)
        }
    }

    /** 导入折扣可用性：选了收件人且其存在匹配的历史订单时橙色可点，否则灰色不可点 */
    private fun applyImportButtonState() {
        val enabled = hasSelectedAddress && addressHasOrders
        binding.btnImport.isEnabled = enabled
        binding.btnImport.backgroundTintList =
            android.content.res.ColorStateList.valueOf(if (enabled) 0xFFE5801A.toInt() else 0xFF808080.toInt())
    }

    // ===== 导入历史订单 =====

    private suspend fun loadRecipientOrders(): List<OrderEntity> {
        val user = app.currentUser ?: return emptyList()
        val orders = app.orderManager.ordersByUser(user.phone)
        if (!hasSelectedAddress) return orders
        val currentParts = selectedAddress.split(AddressCodec.SEPARATOR)
        if (currentParts.size < 3) return orders
        return orders.filter { order ->
            val orderParts = order.address.split(AddressCodec.SEPARATOR)
            if (orderParts.size < 3) return@filter false
            val currentRecipient = currentParts.dropLast(1).joinToString(AddressCodec.SEPARATOR)
            val orderRecipient = orderParts.dropLast(1).joinToString(AddressCodec.SEPARATOR)
            currentRecipient == orderRecipient && currentParts.last() == orderParts.last()
        }
    }

    private fun showImportOrders() {
        if (!hasSelectedAddress || selectedAddress.isBlank()) return
        lifecycleScope.launch {
            val orders = loadRecipientOrders()
            if (orders.isEmpty()) {
                MaterialAlertDialogBuilder(this@CartActivity)
                    .setTitle("导入历史订单")
                    .setMessage("暂无历史订单")
                    .setPositiveButton("关闭", null)
                    .showStyled()
                return@launch
            }
            // 预计算每个订单的可导入折扣商品（有折扣且购物车已有），列表条目以表格显示
            val tableRows = mutableMapOf<String, List<List<String>>>()
            for (order in orders) {
                val items = app.orderManager.itemsOf(order.orderId)
                val matched = items.filter {
                    it.discountPrice != null && it.discountPrice < it.suggest &&
                        app.cart.items.containsKey(it.productId)
                }
                tableRows[order.orderId] = matched.map {
                    val retail = it.suggest
                    val dp = it.discountPrice ?: retail
                    listOf(
                        "• ${it.productName}", "×${it.quantity}",
                        "¥${"%.1f".format(retail * it.quantity)}",
                        "¥${"%.1f".format(dp * it.quantity)}"
                    )
                }
            }
            OrderPickDialog.show(
                activity = this@CartActivity,
                title = "选择要导入的订单",
                orders = orders.asReversed(),
                table = { order ->
                    val rows = tableRows[order.orderId].orEmpty()
                    if (rows.isEmpty()) emptyList()
                    else listOf(listOf("名称", "数量", "零售价", "折扣价")) + rows
                },
                negativeText = "关闭",
                positiveText = "全部导入",
                onPositive = { importAllOrders() },
                onPick = { showImportOrderDetail(it) }
            )
        }
    }

    private fun showImportOrderDetail(order: OrderEntity) {
        lifecycleScope.launch {
            val items = app.orderManager.itemsOf(order.orderId)
            // 是否存在可导入商品（有折扣且购物车已有），仅控制"导入"按钮
            val hasImportable = items.any {
                it.discountPrice != null && it.discountPrice < it.suggest &&
                    app.cart.items.containsKey(it.productId)
            }

            val view = layoutInflater.inflate(R.layout.dialog_import_order_detail, null)
            view.findViewById<TextView>(R.id.tvOrderInfo).text =
                "下单时间: ${order.userName}~${order.createdAt}\n订单号: ${order.orderId.take(20)}"
            val table = view.findViewById<LinearLayout>(R.id.llItemsTable)
            table.addView(makeTableRow(listOf("名称", "数量", "零售价", "折扣价"), bold = true))
            for (it in items) {
                val retail = it.suggest
                val dp = it.discountPrice ?: retail
                table.addView(makeTableRow(listOf(
                    "• ${it.productName}", "×${it.quantity}",
                    "¥${"%.1f".format(retail * it.quantity)}",
                    "¥${"%.1f".format(dp * it.quantity)}"
                )))
            }
            view.findViewById<TextView>(R.id.tvOrderSummary).text =
                "\n----------- 金额汇总 -----------\n" +
                    "商品总数: ${items.sumOf { it.quantity }}\n" +
                    "商品小计: ¥${"%.1f".format(order.subtotal)}\n" +
                    "优惠金额: ¥${"%.1f".format(order.discount)}\n" +
                    "应付总额: ¥${"%.1f".format(order.total)}"

            val builder = MaterialAlertDialogBuilder(this@CartActivity)
                .setTitle("订单详情")
                .setView(view)
                .setNeutralButton("关闭", null)
                .setNegativeButton("后退") { _, _ -> showImportOrders() }
            if (hasImportable) {
                builder.setPositiveButton("导入") { _, _ -> importOrder(order) }
            }
            builder.showStyled()
        }
    }

    /** 与结算页商品详情一致的四列表格行：名称列左对齐可换行，其余列水平垂直居中 */
    private fun makeTableRow(cols: List<String>, bold: Boolean = false): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val weights = floatArrayOf(0.35f, 0.15f, 0.25f, 0.25f)
        for (i in cols.indices) {
            val tv = TextView(this).apply {
                text = cols[i]
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weights[i])
                gravity = if (i == 0) (Gravity.CENTER_VERTICAL or Gravity.START) else Gravity.CENTER
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(2, 4, 2, 4)
            }
            row.addView(tv)
        }
        return row
    }

    private fun applyDiscountToCart(discounts: Map<String, Double>): Int {
        var imported = 0
        for ((productId, price) in discounts) {
            if (app.cart.items.containsKey(productId)) {
                app.cart.updateDiscountPrice(productId, price)
                imported++
            }
        }
        return imported
    }

    private fun importOrder(order: OrderEntity) {
        lifecycleScope.launch {
            val items = app.orderManager.itemsOf(order.orderId)
            // F2 修复：导入条件为 折扣价 < 零售价(suggest)，原版错写为 < 成本价(price)
            val map = items.filter { it.discountPrice != null && it.discountPrice < it.suggest }
                .associate { it.productId to it.discountPrice!! }
            val imported = applyDiscountToCart(map)
            updateCart()
            Ui.ok(binding.root, "成功导入 $imported 个商品的折扣价")
        }
    }

    private fun importAllOrders() {
        lifecycleScope.launch {
            val orders = loadRecipientOrders()
            if (orders.isEmpty()) return@launch
            val minMap = mutableMapOf<String, Double>()
            for (order in orders) {
                val items = app.orderManager.itemsOf(order.orderId)
                for (it in items) {
                    val dp = it.discountPrice ?: continue
                    // F2 修复：与零售价比较而非成本价
                    if (dp >= it.suggest) continue
                    val prev = minMap[it.productId]
                    if (prev == null || dp < prev) minMap[it.productId] = dp
                }
            }
            val imported = applyDiscountToCart(minMap)
            updateCart()
            Ui.ok(binding.root, "全部导入成功，共导入 $imported 个商品的最低折扣价")
        }
    }

    // ===== 结算 =====

    private fun checkout() {
        if (app.cart.itemCount == 0) {
            Ui.error(binding.root, "购物车为空")
            return
        }
        if (!hasSelectedAddress || selectedAddress == "选择收件人信息") {
            Ui.error(binding.root, "收件人信息为空")
            return
        }
        val intent = Intent(this, CheckoutActivity::class.java)
        intent.putExtra(CheckoutActivity.EXTRA_ADDRESS, selectedAddress)
        startActivity(intent)
    }

    fun goShopping() {
        startActivity(Intent(this, ProductListActivity::class.java))
    }

    // ===== 适配器 =====

    /** 收件人选择列表：卡片 + 单选标记 */
    inner class AddressPickAdapter(
        private val addresses: List<Address>,
        preselectId: Long?,
        private val onPick: (Address) -> Unit
    ) : RecyclerView.Adapter<AddressPickAdapter.VH>() {

        private var selectedId: Long = preselectId ?: addresses.firstOrNull()?.id ?: -1L

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val tvName: TextView = view.findViewById(R.id.tvPickName)
            val tvPhone: TextView = view.findViewById(R.id.tvPickPhone)
            val tvDetail: TextView = view.findViewById(R.id.tvPickDetail)
            val rb: android.widget.RadioButton = view.findViewById(R.id.rbPick)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH = VH(
            LayoutInflater.from(parent.context).inflate(R.layout.item_select_address, parent, false)
        )

        override fun getItemCount() = addresses.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val addr = addresses[position]
            holder.tvName.text = addr.name
            holder.tvPhone.text = addr.phone
            holder.tvDetail.text = addr.address
            holder.rb.isChecked = addr.id == selectedId
            holder.itemView.setOnClickListener {
                selectedId = addr.id
                notifyDataSetChanged()
                onPick(addr)
            }
        }
    }

    inner class CartAdapter : RecyclerView.Adapter<CartAdapter.VH>() {

        private var items: List<CartItem> = emptyList()

        fun refresh() {
            items = app.cart.items.values.toList()
            notifyDataSetChanged()
        }

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val iv: ImageView = view.findViewById(R.id.ivCart)
            val tvName: TextView = view.findViewById(R.id.tvCartName)
            val tvPrice: TextView = view.findViewById(R.id.tvCartPrice)
            val tvSubtotal: TextView = view.findViewById(R.id.tvCartSubtotal)
            val btnMinus: ImageView = view.findViewById(R.id.btnMinus)
            val btnPlus: ImageView = view.findViewById(R.id.btnPlus)
            val etQty: EditText = view.findViewById(R.id.etQty)
            val etDiscount: EditText = view.findViewById(R.id.etDiscount)
            val btnSet: MaterialButton = view.findViewById(R.id.btnSetDiscount)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_cart, parent, false)
            return VH(view)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            ImageLoader.load(holder.iv, item.image)
            holder.tvName.text = item.productName
            holder.tvPrice.text = "¥${"%.1f".format(item.suggest)}"
            holder.tvSubtotal.text = "小计: ¥${"%.1f".format(item.unitPrice * item.quantity)}"

            holder.etQty.removeTextChangedListener(holder.etQty.tag as? TextWatcher)
            holder.etQty.setText(item.quantity.toString())
            holder.etDiscount.setText(item.discountPrice?.let { "%.1f".format(it) } ?: "")

            val qtyWatcher = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s.toString().toIntOrNull() ?: 1
                    changeQuantity(item, q, holder)
                }
            }
            holder.etQty.addTextChangedListener(qtyWatcher)
            holder.etQty.tag = qtyWatcher

            holder.btnMinus.setOnClickListener {
                if (item.quantity > 1) {
                    changeQuantity(item, item.quantity - 1, holder)
                } else {
                    confirmDelete(item)
                }
            }
            holder.btnPlus.setOnClickListener {
                changeQuantity(item, item.quantity + 1, holder)
            }
            holder.btnSet.setOnClickListener {
                setDiscount(item, holder)
            }
        }

        private fun changeQuantity(item: CartItem, quantity: Int, holder: VH) {
            lifecycleScope.launch {
                val product = app.inventoryManager.getProduct(item.productId)
                if (product != null && quantity > product.stock) {
                    Ui.error(binding.root, "库存不足，最多可购买 ${product.stock} 件")
                    holder.etQty.setText(item.quantity.toString())
                    return@launch
                }
                app.cart.updateQuantity(item.productId, quantity)
                refreshAfterItemChange(holder, item)
            }
        }

        private fun refreshAfterItemChange(holder: VH, item: CartItem) {
            if (app.cart.itemCount == 0) {
                updateCart()
                return
            }
            holder.tvSubtotal.text = "小计: ¥${"%.1f".format(item.unitPrice * item.quantity)}"
            updateCart()
        }

        private fun confirmDelete(item: CartItem) {
            MaterialAlertDialogBuilder(this@CartActivity)
                .setTitle("删除商品")
                .setMessage("确认删除 ${item.productName} 吗？")
                .setNegativeButton("点错了返回", null)
                .setPositiveButton("确认删除") { _, _ ->
                    app.cart.removeItem(item.productId)
                    updateCart()
                }
                .showStyled()
        }

        private fun setDiscount(item: CartItem, holder: VH) {
            val text = holder.etDiscount.text.toString().trim()
            if (text.isEmpty()) {
                app.cart.updateDiscountPrice(item.productId, null)
                refreshAfterItemChange(holder, item)
                return
            }
            val value = text.toDoubleOrNull()
            if (value == null) {
                Ui.error(binding.root, "请输入有效的数字")
                return
            }
            val minPrice = item.price * 0.3
            if (value <= 0 || value > item.suggest) {
                Ui.error(binding.root, "折扣价必须大于0且不超过 ¥${"%.1f".format(item.suggest)}")
                return
            }
            if (value < minPrice) {
                Ui.error(binding.root, "折扣价不能低于成本价的30% (¥${"%.1f".format(minPrice)})")
                return
            }
            app.cart.updateDiscountPrice(item.productId, value)
            refreshAfterItemChange(holder, item)
        }
    }
}
