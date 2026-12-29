package com.business.shopcart.data

import android.content.Context
import com.business.shopcart.data.entity.Category
import com.business.shopcart.data.entity.OrderEntity
import com.business.shopcart.data.entity.OrderItemEntity
import com.business.shopcart.data.entity.Product
import com.business.shopcart.data.entity.User
import com.business.shopcart.util.Crypto
import com.business.shopcart.util.Prefs
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject

/** 种子数据导入器：首次启动（或重装后）把 assets 的 data 目录 JSON 灌入空库，密码明文自动转哈希 */
class SeedImporter(
    private val context: Context,
    private val db: AppDatabase,
    private val prefs: Prefs
) {
    private val gson = Gson()

    /** 仅当未标记 seeded 且用户表为空时导入，幂等 */
    suspend fun seedIfEmpty() {
        if (prefs.seeded) return
        if (db.userDao().count() > 0) {
            prefs.seeded = true
            return
        }
        seedUsers()
        seedCategories()
        seedProducts()
        seedOrders()
        prefs.seeded = true
    }

    private fun readAssetJson(name: String): JsonArray? {
        return try {
            val text = context.assets.open("data/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
            gson.fromJson(text, JsonArray::class.java)
        } catch (e: Exception) {
            null
        }
    }

    private fun JsonObject.str(key: String, def: String = ""): String {
        val e = get(key)
        return if (e == null || e.isJsonNull) def else e.asString
    }

    private fun JsonObject.dbl(key: String, def: Double = 0.0): Double {
        val e = get(key)
        return if (e == null || e.isJsonNull) def else e.asDouble
    }

    private fun JsonObject.int(key: String, def: Int = 0): Int {
        val e = get(key)
        return if (e == null || e.isJsonNull) def else e.asInt
    }

    private fun JsonObject.bool(key: String, def: Boolean = false): Boolean {
        val e = get(key)
        return if (e == null || e.isJsonNull) def else e.asBoolean
    }

    private fun JsonObject.objOrNull(key: String): JsonObject? {
        val e = get(key)
        return if (e == null || e.isJsonNull || !e.isJsonObject) null else e.asJsonObject
    }

    private suspend fun seedUsers() {
        val arr = readAssetJson("users.json") ?: return
        for (e in arr) {
            if (!e.isJsonObject) continue
            val o = e.asJsonObject
            val salt = Crypto.generateSalt()
            val plain = o.str("password")
            val user = User(
                username = o.str("username"),
                phone = o.str("phone"),
                passwordHash = Crypto.hashPassword(plain, salt),
                salt = salt,
                email = o.str("email"),
                name = o.str("name").ifBlank { o.str("username") },
                registerTime = o.str("register_time"),
                lastLoginTime = o.str("last_login_time")
            )
            val userId = db.userDao().insert(user)
            val addr = o.get("usual_address")
            if (addr != null && addr.isJsonArray) {
                addr.asJsonArray.forEachIndexed { index, ae ->
                    if (!ae.isJsonPrimitive || !ae.asJsonPrimitive.isString) return@forEachIndexed
                    val raw = ae.asString
                    val parts = raw.split("~")
                    if (parts.size >= 3) {
                        db.addressDao().insert(
                            com.business.shopcart.data.entity.Address(
                                userId = userId,
                                name = parts[0],
                                phone = parts[1],
                                address = parts.drop(2).joinToString("~"),
                                position = index
                            )
                        )
                    }
                }
            }
        }
    }

    private suspend fun seedCategories() {
        val arr = readAssetJson("categories.json") ?: return
        val list = arr.filter { it.isJsonObject }.map {
            val o = it.asJsonObject
            Category(
                id = o.str("id"),
                name = o.str("name"),
                icon = o.str("icon"),
                description = o.str("description"),
                createdAt = o.str("created_at")
            )
        }
        db.categoryDao().upsertAll(list)
    }

    private suspend fun seedProducts() {
        val arr = readAssetJson("products.json") ?: return
        val list = arr.filter { it.isJsonObject }.map {
            val o = it.asJsonObject
            Product(
                id = o.str("id"),
                name = o.str("name"),
                description = o.str("description"),
                price = o.dbl("price"),
                suggest = o.dbl("suggest"),
                category = o.str("category"),
                stock = o.int("stock"),
                unit = o.str("unit", "件"),
                imagesJson = o.get("images")?.takeIf { it.isJsonArray }?.toString() ?: "[]",
                specificationsJson = o.objOrNull("specifications")?.toString() ?: "{}",
                rating = o.dbl("rating"),
                salesCount = o.int("sales_count"),
                isFeatured = o.bool("is_featured"),
                createdAt = o.str("created_at")
            )
        }
        db.productDao().upsertAll(list)
    }

    private suspend fun seedOrders() {
        val arr = readAssetJson("orders.json") ?: return
        for (e in arr) {
            if (!e.isJsonObject) continue
            val o = e.asJsonObject
            val orderId = o.str("order_id")
            db.orderDao().insert(
                OrderEntity(
                    orderId = orderId,
                    userName = o.str("user_name"),
                    userPhone = o.str("user_phone"),
                    subtotal = o.dbl("subtotal"),
                    discount = o.dbl("discount"),
                    total = o.dbl("total"),
                    address = o.str("address"),
                    paymentMethod = o.str("payment_method"),
                    status = o.str("status", OrderManager.STATUS_DELIVERED),
                    createdAt = o.str("created_at"),
                    updatedAt = o.str("updated_at")
                )
            )
            val items = o.get("items")
            if (items != null && items.isJsonArray) {
                for (ie in items.asJsonArray) {
                    if (!ie.isJsonObject) continue
                    val io = ie.asJsonObject
                    val dp = io.get("discount_price")
                    db.orderItemDao().insert(
                        OrderItemEntity(
                            orderId = orderId,
                            productId = io.str("product_id"),
                            productName = io.str("product_name"),
                            price = io.dbl("price"),
                            quantity = io.int("quantity"),
                            image = io.str("image"),
                            specificationsJson = io.objOrNull("specifications")?.toString() ?: "{}",
                            discountPrice = if (dp == null || dp.isJsonNull) null else dp.asDouble,
                            suggest = io.dbl("suggest")
                        )
                    )
                }
            }
        }
    }
}
