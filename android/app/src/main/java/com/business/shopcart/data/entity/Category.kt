package com.business.shopcart.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 商品分类表 */
@Entity(tableName = "categories")
data class Category(
    @PrimaryKey val id: String,
    val name: String,
    val icon: String = "",
    val description: String = "",
    val createdAt: String
)
