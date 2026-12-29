package com.business.shopcart.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.business.shopcart.data.entity.OrderEntity

/** 订单主表访问：findByUser 按下单时间倒序供「我的订单」展示，updateStatus 供状态编辑 */
@Dao
interface OrderDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(orders: List<OrderEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(order: OrderEntity): Long

    @Query("SELECT * FROM orders")
    suspend fun all(): List<OrderEntity>

    @Query("SELECT * FROM orders WHERE userPhone = :userPhone ORDER BY createdAt DESC")
    suspend fun findByUser(userPhone: String): List<OrderEntity>

    @Query("SELECT * FROM orders WHERE orderId = :orderId LIMIT 1")
    suspend fun findById(orderId: String): OrderEntity?

    @Query("UPDATE orders SET status = :status, updatedAt = :updatedAt WHERE orderId = :orderId")
    suspend fun updateStatus(orderId: String, status: String, updatedAt: String)

    @Query("DELETE FROM orders WHERE orderId = :orderId")
    suspend fun deleteById(orderId: String)

    @Query("DELETE FROM orders")
    suspend fun clear()
}
