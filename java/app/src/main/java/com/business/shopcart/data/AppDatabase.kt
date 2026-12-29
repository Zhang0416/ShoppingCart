package com.business.shopcart.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.business.shopcart.data.dao.AddressDao
import com.business.shopcart.data.dao.CategoryDao
import com.business.shopcart.data.dao.OrderDao
import com.business.shopcart.data.dao.OrderItemDao
import com.business.shopcart.data.dao.ProductDao
import com.business.shopcart.data.dao.UserDao
import com.business.shopcart.data.entity.Address
import com.business.shopcart.data.entity.Category
import com.business.shopcart.data.entity.OrderEntity
import com.business.shopcart.data.entity.OrderItemEntity
import com.business.shopcart.data.entity.Product
import com.business.shopcart.data.entity.User

/** Room 数据库入口：6 张表，单例模式 */
@Database(
    entities = [User::class, Address::class, Category::class, Product::class, OrderEntity::class, OrderItemEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao
    abstract fun addressDao(): AddressDao
    abstract fun categoryDao(): CategoryDao
    abstract fun productDao(): ProductDao
    abstract fun orderDao(): OrderDao
    abstract fun orderItemDao(): OrderItemDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "shopcart.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
