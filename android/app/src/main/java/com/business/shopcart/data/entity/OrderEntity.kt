package com.business.shopcart.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 订单主表：address 为「收货人~电话~地址」编码串，status 取值见 OrderManager.STATUS_LABELS */
@Entity(tableName = "orders")
data class OrderEntity(
    @PrimaryKey val orderId: String,
    val userName: String,
    val userPhone: String,
    val subtotal: Double,
    val discount: Double,
    val total: Double,
    val address: String,
    val paymentMethod: String,
    val status: String,
    val createdAt: String,
    val updatedAt: String = ""
)
