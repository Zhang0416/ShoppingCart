package com.business.shopcart.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 订单明细表：下单时刻的商品快照（名称/价格/折扣），与商品表后续变动无关 */
@Entity(tableName = "order_items", indices = [Index("orderId")])
data class OrderItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val orderId: String,
    val productId: String,
    val productName: String,
    val price: Double,
    val quantity: Int,
    val image: String = "",
    val specificationsJson: String = "{}",
    val discountPrice: Double?,
    val suggest: Double
)
