package com.business.shopcart.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.business.shopcart.data.entity.Product

/** 商品表访问：upsertAll 用于数据迁移整表导入，insert/update 用于单品管理 */
@Dao
interface ProductDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(products: List<Product>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(product: Product): Long

    @Update
    suspend fun update(product: Product)

    @Query("SELECT * FROM products")
    suspend fun all(): List<Product>

    @Query("SELECT * FROM products WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): Product?

    @Query("SELECT * FROM products WHERE category = :category")
    suspend fun findByCategory(category: String): List<Product>

    @Query("SELECT * FROM products WHERE isFeatured = 1")
    suspend fun findFeatured(): List<Product>

    @Query("DELETE FROM products WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM products")
    suspend fun clear()
}
