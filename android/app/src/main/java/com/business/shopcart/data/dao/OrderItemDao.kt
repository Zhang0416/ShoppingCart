package com.business.shopcart.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.business.shopcart.data.entity.OrderItemEntity

/** 订单明细表访问：随订单整体写入/删除 */
@Dao
interface OrderItemDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<OrderItemEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: OrderItemEntity): Long

    @Query("SELECT * FROM order_items WHERE orderId = :orderId")
    suspend fun findByOrder(orderId: String): List<OrderItemEntity>

    @Query("DELETE FROM order_items WHERE orderId = :orderId")
    suspend fun deleteByOrder(orderId: String)

    @Query("DELETE FROM order_items")
    suspend fun clear()
}
