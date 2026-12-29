package com.business.shopcart.ui.common

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.business.shopcart.R
import com.business.shopcart.data.OrderManager
import com.business.shopcart.data.entity.OrderEntity
import com.business.shopcart.util.Ui
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 通用订单选择对话框：卡片列表展示订单（订单号/收货人/金额/时间），
 * 对齐 Kivy ThreeLineListItem 的三行信息结构，用卡片间距区分相邻订单。
 */
object OrderPickDialog {

    fun show(
        activity: AppCompatActivity,
        title: String,
        orders: List<OrderEntity>,
        showUser: Boolean = false,
        extra: ((OrderEntity) -> String?)? = null,
        addrText: ((OrderEntity) -> String?)? = null,
        table: ((OrderEntity) -> List<List<String>>?)? = null,
        negativeText: String = "关闭",
        positiveText: String? = null,
        onPositive: (() -> Unit)? = null,
        onLongPress: ((OrderEntity) -> Unit)? = null,
        onPick: (OrderEntity) -> Unit
    ) {
        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(R.layout.dialog_order_list)
            .setNegativeButton(negativeText, null)
        if (positiveText != null) {
            builder.setPositiveButton(positiveText) { _, _ -> onPositive?.invoke() }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            val rv = dialog.findViewById<RecyclerView>(R.id.rvOrders)
            rv?.layoutManager = LinearLayoutManager(activity)
            val longPress: ((OrderEntity) -> Unit)? = onLongPress?.let { cb ->
                { order -> dialog.dismiss(); cb(order) }
            }
            rv?.adapter = OrderAdapter(orders, showUser, extra, addrText, table, longPress) { order ->
                dialog.dismiss()
                onPick(order)
            }
        }
        dialog.show()
        Ui.styleDialogButtons(dialog)
    }

    class OrderAdapter(
        private val orders: List<OrderEntity>,
        private val showUser: Boolean,
        private val extra: ((OrderEntity) -> String?)?,
        private val addrText: ((OrderEntity) -> String?)?,
        private val table: ((OrderEntity) -> List<List<String>>?)?,
        private val onLongPress: ((OrderEntity) -> Unit)?,
        private val onClick: (OrderEntity) -> Unit
    ) : RecyclerView.Adapter<OrderAdapter.VH>() {

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val tvId: TextView = view.findViewById(R.id.tvOrderId)
            val tvStatus: TextView = view.findViewById(R.id.tvOrderStatus)
            val tvAddr: TextView = view.findViewById(R.id.tvOrderAddr)
            val llTable: LinearLayout = view.findViewById(R.id.llOrderTable)
            val tvAmount: TextView = view.findViewById(R.id.tvOrderAmount)
            val tvTime: TextView = view.findViewById(R.id.tvOrderTime)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH = VH(
            LayoutInflater.from(parent.context).inflate(R.layout.item_order, parent, false)
        )

        override fun getItemCount(): Int = orders.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val order = orders[position]
            holder.tvId.text = "订单号：${order.orderId.take(20)}"
            val statusLabel = OrderManager.STATUS_LABELS[order.status] ?: order.status
            holder.tvStatus.text = "状态：$statusLabel"
            holder.tvStatus.setTextColor(Ui.orderStatusColor(order.status))
            val rows = table?.invoke(order)
            if (rows == null) {
                holder.llTable.visibility = View.GONE
                holder.tvAddr.visibility = View.VISIBLE
                holder.tvAddr.text = addrText?.invoke(order) ?: if (showUser) {
                    "用户：${order.userName} | 收货人：${order.address}"
                } else {
                    "收货人：${order.address}"
                }
            } else if (rows.isEmpty()) {
                holder.llTable.visibility = View.GONE
                holder.tvAddr.visibility = View.VISIBLE
                holder.tvAddr.text = "无可导入折扣商品"
            } else {
                holder.tvAddr.visibility = View.GONE
                holder.llTable.visibility = View.VISIBLE
                holder.llTable.removeAllViews()
                for ((i, cols) in rows.withIndex()) {
                    holder.llTable.addView(makeRow(holder.llTable.context, cols, bold = i == 0))
                }
            }
            val extraText = extra?.invoke(order)
            holder.tvAmount.text = "金额：¥${"%.1f".format(order.total)}" +
                    (if (extraText.isNullOrBlank()) "" else " | $extraText")
            holder.tvTime.text = order.createdAt.take(16)
            holder.itemView.setOnClickListener { onClick(order) }
            if (onLongPress != null) {
                holder.itemView.setOnLongClickListener {
                    onLongPress.invoke(order)
                    true
                }
            }
        }

        /** 与结算页商品详情一致的四列表格行：名称列左对齐可换行，其余列垂直居中 */
        private fun makeRow(ctx: Context, cols: List<String>, bold: Boolean): LinearLayout {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val weights = floatArrayOf(0.35f, 0.15f, 0.25f, 0.25f)
            for (i in cols.indices) {
                val tv = TextView(ctx).apply {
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
    }
}
