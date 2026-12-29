package com.business.shopcart.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 商品表：price 成本价、suggest 零售价，图片与规格以 JSON 字符串存储 */
@Entity(tableName = "products")
data class Product(
    @PrimaryKey val id: String,
    val name: String,
    val description: String = "",
    val price: Double,
    val suggest: Double,
    val category: String,
    val stock: Int = 0,
    val unit: String = "件",
    val imagesJson: String = "[]",
    val specificationsJson: String = "{}",
    val rating: Double = 0.0,
    val salesCount: Int = 0,
    val isFeatured: Boolean = false,
    val createdAt: String
)
