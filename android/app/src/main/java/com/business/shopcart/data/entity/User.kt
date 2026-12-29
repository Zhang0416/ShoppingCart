package com.business.shopcart.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 用户账号表，phone 唯一，密码仅存哈希+盐 */
@Entity(tableName = "users", indices = [Index(value = ["phone"], unique = true)])
data class User(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val username: String,
    val phone: String,
    val passwordHash: String,
    val salt: String,
    val email: String = "",
    val name: String = "",
    val registerTime: String,
    val lastLoginTime: String = ""
)
