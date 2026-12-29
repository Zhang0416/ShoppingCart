package com.business.shopcart.data

import android.content.Context
import com.business.shopcart.data.dao.CategoryDao
import com.business.shopcart.data.dao.ProductDao
import com.business.shopcart.data.entity.Category
import com.business.shopcart.data.entity.Product
import com.business.shopcart.util.ImageStorage
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/** 库存管理：分类与商品的增删改查，图片落盘到 files/images 下按分类英文目录归档 */
class InventoryManager(
    private val context: Context,
    private val categoryDao: CategoryDao,
    private val productDao: ProductDao
) {
    companion object {
        private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        /** 分类目录名映射（二字分类名 → 图片英文目录）；未知分类用 cat_<uuid8>（对齐 inventory_screen.py） */
        private val CATEGORY_DIR_MAP = mapOf(
            "电子" to "electronics",
            "食品" to "food",
            "家居" to "home",
            "服装" to "clothing",
            "美妆" to "beauty",
            "个护" to "care",
            "清洁" to "clean",
            "图书" to "books",
            "文具" to "stationery",
            "热门" to "featured"
        )

        fun englishDirName(categoryName: String, categoryId: String): String {
            return CATEGORY_DIR_MAP[categoryName] ?: ("cat_" + categoryId.removePrefix("cat"))
        }

        /** 固定分类清单（键序与 CATEGORY_DIR_MAP 一致） */
        fun fixedCategories(): List<String> = CATEGORY_DIR_MAP.keys.toList()
    }

    /** 分类筛选清单：库中分类按 CATEGORY_DIR_MAP 键序排列，库中新增的未知分类排在后面；两个商品页筛选按钮统一用这份 */
    suspend fun categoriesForFilter(): List<String> {
        val dbNames = categoryDao.all().map { it.name }
        val known = CATEGORY_DIR_MAP.keys.filter { it in dbNames }
        val extra = dbNames.filter { it !in CATEGORY_DIR_MAP }
        return known + extra
    }

    private fun now(): String = LocalDateTime.now().format(TIME_FMT)

    // ===== 分类 =====

    suspend fun categories(): List<Category> = categoryDao.all()

    suspend fun addCategory(name: String, icon: String = "", description: String = ""): Pair<Boolean, String> {
        if (name.isBlank()) return false to "分类名称不能为空"
        if (categoryDao.findByName(name) != null) return false to "分类已存在"
        val id = "cat" + UUID.randomUUID().toString().replace("-", "").take(8)
        categoryDao.insert(Category(id = id, name = name, icon = icon, description = description, createdAt = now()))
        return true to "分类已添加"
    }

    /** F4：分类下存在商品时禁止删除 */
    suspend fun deleteCategory(name: String): Pair<Boolean, String> {
        val category = categoryDao.findByName(name) ?: return false to "分类不存在"
        val products = productDao.findByCategory(name)
        if (products.isNotEmpty()) {
            return false to "该分类下还有 ${products.size} 个商品，无法删除"
        }
        categoryDao.deleteById(category.id)
        return true to "分类已删除"
    }

    suspend fun editCategory(oldName: String, newName: String, newDescription: String = ""): Pair<Boolean, String> {
        if (newName.isBlank()) return false to "分类名称不能为空"
        if (oldName == newName) {
            val c = categoryDao.findByName(oldName) ?: return false to "分类不存在"
            categoryDao.update(c.copy(description = newDescription))
            return true to "分类已更新"
        }
        if (categoryDao.findByName(newName) != null) return false to "分类已存在"
        val category = categoryDao.findByName(oldName) ?: return false to "分类不存在"
        val renamed = category.copy(name = newName, description = newDescription)
        categoryDao.update(renamed)
        productDao.findByCategory(oldName).forEach {
            productDao.update(it.copy(category = newName))
        }
        return true to "分类已更新"
    }

    // ===== 商品 =====

    /** 旧分类名归一化：长名改短名，鞋子并入服装；幂等，启动时和导入备份后执行 */
    suspend fun normalizeLegacyCategories() {
        val renames = linkedMapOf(
            "电子产品" to "电子",
            "食品饮料" to "食品",
            "图书音像" to "图书",
            "家居用品" to "家居",
            "服装服饰" to "服装",
            "鞋子" to "服装"
        )
        for ((old, new) in renames) {
            val oldCat = categoryDao.findByName(old) ?: continue
            if (categoryDao.findByName(new) == null) {
                categoryDao.update(oldCat.copy(name = new))
            } else {
                categoryDao.deleteById(oldCat.id)
            }
            productDao.findByCategory(old).forEach {
                productDao.update(it.copy(category = new))
            }
        }
    }

    suspend fun products(): List<Product> = productDao.all()

    suspend fun productsByCategory(category: String): List<Product> = productDao.findByCategory(category)

    suspend fun featuredProducts(): List<Product> = productDao.findFeatured()

    suspend fun getProduct(id: String): Product? = productDao.findById(id)

    suspend fun addProduct(
        name: String,
        description: String,
        price: Double,
        suggest: Double,
        category: String,
        stock: Int,
        unit: String,
        imageFile: File?,
        specificationsJson: String,
        isFeatured: Boolean
    ): Pair<Boolean, String> {
        if (name.isBlank()) return false to "商品名称不能为空"
        val id = "p" + UUID.randomUUID().toString().replace("-", "").take(8)
        val imagePath = if (imageFile != null && imageFile.exists()) {
            val cat = categoryDao.findByName(category)
            val dirName = englishDirName(category, cat?.id ?: "")
            val ext = imageFile.extension.ifBlank { "jpg" }
            ImageStorage.saveProductImage(context, imageFile, dirName, "$id.$ext")
        } else ""
        productDao.insert(
            Product(
                id = id,
                name = name,
                description = description,
                price = price,
                suggest = suggest,
                category = category,
                stock = stock,
                unit = unit,
                imagesJson = ImageStorage.toJson(listOf(imagePath).filter { it.isNotBlank() }),
                specificationsJson = specificationsJson,
                isFeatured = isFeatured,
                createdAt = now()
            )
        )
        return true to "商品已添加"
    }

    suspend fun updateProduct(product: Product): Pair<Boolean, String> {
        productDao.update(product)
        return true to "商品已更新"
    }

    suspend fun updateStock(productId: String, newStock: Int): Boolean {
        val product = productDao.findById(productId) ?: return false
        productDao.update(product.copy(stock = newStock))
        return true
    }

    suspend fun deleteProduct(productId: String): Boolean {
        val product = productDao.findById(productId) ?: return false
        ImageStorage.parseImages(product.imagesJson).forEach {
            ImageStorage.deleteIfLocal(context, it)
        }
        productDao.deleteById(productId)
        return true
    }
}
