package com.business.shopcart.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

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
