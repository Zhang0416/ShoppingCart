package com.business.shopcart.data

import androidx.room.withTransaction
import com.business.shopcart.data.dao.OrderDao
import com.business.shopcart.data.dao.OrderItemDao
import com.business.shopcart.data.dao.ProductDao
import com.business.shopcart.data.entity.OrderEntity
import com.business.shopcart.data.entity.OrderItemEntity
import com.business.shopcart.data.entity.User
import com.business.shopcart.util.OrderIdGen
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** 订单管理：下单（事务内写订单+明细+扣库存）、查询、状态编辑、删除 */
class OrderManager(
    private val db: AppDatabase,
    private val orderDao: OrderDao,
    private val orderItemDao: OrderItemDao,
    private val productDao: ProductDao
) {
    companion object {
        const val STATUS_DELIVERED = "delivered"
        const val STATUS_PENDING = "pending"
        const val STATUS_SHIPPED = "shipped"
        const val STATUS_CANCELLED = "cancelled"

        /** 状态码 → 中文标签，用于列表/详情展示与编辑选择 */
        val STATUS_LABELS = linkedMapOf(
            STATUS_PENDING to "待处理",
            STATUS_SHIPPED to "已发货",
            STATUS_DELIVERED to "已完成",
            STATUS_CANCELLED to "已取消"
        )

        private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }

    fun now(): String = LocalDateTime.now().format(TIME_FMT)

    suspend fun allOrders(): List<OrderEntity> = orderDao.all()

    /** 当前用户订单（按下单时间倒序） */
    suspend fun ordersByUser(phone: String): List<OrderEntity> = orderDao.findByUser(phone)

    suspend fun itemsOf(orderId: String): List<OrderItemEntity> = orderItemDao.findByOrder(orderId)

    suspend fun orderById(orderId: String): OrderEntity? = orderDao.findById(orderId)

    suspend fun deleteOrder(orderId: String) {
        orderItemDao.deleteByOrder(orderId)
        orderDao.deleteById(orderId)
    }

    /** 修改订单状态（同步刷新 updatedAt） */
    suspend fun updateStatus(orderId: String, status: String) {
        orderDao.updateStatus(orderId, status, now())
    }

    /**
     * 下单：写订单 + 明细，扣减库存（下限 0），清空购物车。整体在一个事务中。
     */
    suspend fun placeOrder(user: User, cart: ShoppingCart, address: String, paymentMethod: String): OrderEntity {
        val orderId = OrderIdGen.generate()
        // 口径对齐 Python checkout_screen：subtotal=Σ零售价×数量，discount=商品折扣合计
        val subtotal = cart.items.values.sumOf { it.suggest * it.quantity }
        val discount = cart.itemDiscount
        val order = OrderEntity(
            orderId = orderId,
            userName = user.name.ifBlank { user.username },
            userPhone = user.phone,
            subtotal = subtotal,
            discount = discount,
            total = subtotal - discount,
            address = address,
            paymentMethod = paymentMethod,
            status = STATUS_DELIVERED,
            createdAt = now()
        )
        val items = cart.items.values.map {
            OrderItemEntity(
                orderId = orderId,
                productId = it.productId,
                productName = it.productName,
                price = it.price,
                quantity = it.quantity,
                image = it.image,
                specificationsJson = it.specificationsJson,
                discountPrice = it.discountPrice,
                suggest = it.suggest
            )
        }
        db.withTransaction {
            orderDao.insert(order)
            items.forEach { orderItemDao.insert(it) }
            cart.items.values.forEach { item ->
                val product = productDao.findById(item.productId)
                if (product != null) {
                    val newStock = (product.stock - item.quantity).coerceAtLeast(0)
                    productDao.update(product.copy(stock = newStock))
                }
            }
        }
        cart.clear()
        return order
    }
}
