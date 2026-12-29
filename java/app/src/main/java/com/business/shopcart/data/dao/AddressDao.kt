package com.business.shopcart.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.business.shopcart.data.entity.Address

/** 收货地址表访问：findByUser 按 position 升序即列表展示顺序 */
@Dao
interface AddressDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(address: Address): Long

    @Query("SELECT * FROM addresses WHERE userId = :userId ORDER BY position ASC")
    suspend fun findByUser(userId: Long): List<Address>

    @Query("SELECT * FROM addresses WHERE id = :id")
    suspend fun findById(id: Long): Address?

    @Query("SELECT COUNT(*) FROM addresses WHERE userId = :userId")
    suspend fun countByUser(userId: Long): Int

    @Query("DELETE FROM addresses WHERE userId = :userId")
    suspend fun deleteByUser(userId: Long)

    @Update
    suspend fun update(address: Address)

    @Query("DELETE FROM addresses WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM addresses")
    suspend fun clear()
}
