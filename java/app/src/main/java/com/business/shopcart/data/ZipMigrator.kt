package com.business.shopcart.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.business.shopcart.data.dao.*
import com.business.shopcart.data.entity.*
import com.business.shopcart.util.AddressCodec
import com.business.shopcart.util.Crypto
import com.business.shopcart.util.ImageStorage
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * ZIP 数据迁移器。
 * 导出：Room → Python 兼容 JSON + 图片 → ZIP → /sdcard/Download/
 * 导入：解压 ZIP → 整表替换 Room + 复制图片到 files/images/
 */
class ZipMigrator(
    private val context: Context,
    private val db: AppDatabase,
    private val inventoryManager: InventoryManager
) {

    companion object {
        private const val ZIP_PREFIX = "shoppingcart_backup_"
        private val TIME_FMT_ZIP = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    }

    private val gson = Gson()

    data class ExportSelection(
        val categories: Boolean = false,
        val products: Boolean = false,
        val orders: Boolean = false,
        val users: Boolean = false,
        val assets: Boolean = false
    )

    // ===== 导出 =====

    suspend fun export(selection: ExportSelection): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        try {
            val tmp = File(context.cacheDir, "export_${System.currentTimeMillis()}.zip")
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { zos ->

                if (selection.categories) {
                    writeJsonEntry(zos, "data/categories.json", exportCategories())
                }
                if (selection.products) {
                    writeJsonEntry(zos, "data/products.json", exportProducts())
                }
                if (selection.orders) {
                    writeJsonEntry(zos, "data/orders.json", exportOrders())
                }
                if (selection.users) {
                    writeJsonEntry(zos, "data/users.json", exportUsers())
                }
                if (selection.assets) {
                    writeAssetsToZip(zos)
                }
            }

            val filename = "$ZIP_PREFIX${TIME_FMT_ZIP.format(Date())}.zip"
            val savedPath = saveZipToDownload(tmp, filename)
            tmp.delete()
            true to "已保存到: $savedPath"
        } catch (e: Exception) {
            false to "导出失败: ${e.message}"
        }
    }

    private fun writeJsonEntry(zos: ZipOutputStream, path: String, json: String) {
        zos.putNextEntry(ZipEntry(path))
        zos.write(json.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    // --- 各表导出为 Python 兼容 JSON ---

    private fun exportCategories(): String {
        val cats = db.categoryDao().allBlocking()
        val list = cats.map {
            mapOf(
                "id" to it.id,
                "name" to it.name,
                "icon" to it.icon,
                "description" to it.description,
                "created_at" to it.createdAt
            )
        }
        return gson.toJson(list)
    }

    private fun exportProducts(): String {
        val prods = db.productDao().allBlocking()
        val list = prods.map {
            mapOf(
                "id" to it.id,
                "name" to it.name,
                "description" to it.description,
                "price" to it.price,
                "suggest" to it.suggest,
                "category" to it.category,
                "stock" to it.stock,
                "unit" to it.unit,
                "images" to ImageStorage.parseImages(it.imagesJson),
                "specifications" to parseSpecJson(it.specificationsJson),
                "rating" to it.rating,
                "sales_count" to it.salesCount,
                "is_featured" to it.isFeatured,
                "created_at" to it.createdAt
            )
        }
        return gson.toJson(list)
    }

    private fun exportOrders(): String {
        val orders = db.orderDao().allBlocking()
        val list = orders.map { order ->
            val items = db.orderItemDao().findByOrderBlocking(order.orderId).map { item ->
                mapOf(
                    "product_id" to item.productId,
                    "product_name" to item.productName,
                    "price" to item.price,
                    "quantity" to item.quantity,
                    "image" to item.image,
                    "specifications" to parseSpecJson(item.specificationsJson),
                    "discount_price" to item.discountPrice,
                    "suggest" to item.suggest
                )
            }
            mapOf(
                "order_id" to order.orderId,
                "user_name" to order.userName,
                "user_phone" to order.userPhone,
                "items" to items,
                "subtotal" to order.subtotal,
                "discount" to order.discount,
                "total" to order.total,
                "address" to order.address,
                "payment_method" to order.paymentMethod,
                "status" to order.status,
                "created_at" to order.createdAt,
                "updated_at" to order.updatedAt
            )
        }
        return gson.toJson(list)
    }

    private fun exportUsers(): String {
        val users = db.userDao().allBlocking()
        val list = users.map { user ->
            val addresses = db.addressDao().findByUserBlocking(user.id).map {
                AddressCodec.encode(it.name, it.phone, it.address)
            }
            mapOf(
                "username" to user.username,
                "phone" to user.phone,
                "password" to user.passwordHash,
                "salt" to user.salt,
                "email" to user.email,
                "usual_address" to addresses,
                "register_time" to user.registerTime,
                "last_login_time" to user.lastLoginTime,
                "name" to user.name
            )
        }
        return gson.toJson(list)
    }

    private fun parseSpecJson(json: String): Map<String, String> {
        if (json.isBlank() || json == "{}") return emptyMap()
        val type = object : TypeToken<Map<String, String>>() {}.type
        return try {
            gson.fromJson<Map<String, String>>(json, type) ?: emptyMap()
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun writeAssetsToZip(zos: ZipOutputStream) {
        val imagesDir = ImageStorage.imagesDir(context)
        imagesDir.walkTopDown().filter { it.isFile }.forEach { file ->
            val relPath = file.relativeTo(imagesDir).path.replace('\\', '/')
            val zipPath = "screens/assets/image/$relPath"
            zos.putNextEntry(ZipEntry(zipPath))
            file.inputStream().use { it.copyTo(zos) }
            zos.closeEntry()
        }
    }

    // --- 保存 ZIP 到 Download ---

    private fun saveZipToDownload(tmp: File, filename: String): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法创建下载文件")
            context.contentResolver.openOutputStream(uri)?.use { output ->
                tmp.inputStream().use { it.copyTo(output) }
            } ?: throw IOException("无法写入下载文件")
            "${Environment.DIRECTORY_DOWNLOADS}/$filename"
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            dir.mkdirs()
            val target = File(dir, filename)
            tmp.inputStream().use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
            target.absolutePath
        }
    }

    // ===== 导入 =====

    suspend fun import(zipPath: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val tmpDir = File(context.cacheDir, "import_${System.currentTimeMillis()}")
        tmpDir.mkdirs()
        try {
            ZipFile(zipPath).use { zf ->
                val entries = zf.entries().toList()
                // 定位 data 目录与 assets 目录
                var dataPrefix: String? = null
                var assetsPrefix: String? = null

                entries.forEach { entry ->
                    if (entry.isDirectory) return@forEach
                    val name = entry.name
                    if (name.endsWith("data/users.json") && dataPrefix == null) {
                        dataPrefix = name.substringBefore("data/users.json")
                    }
                    if (name.contains("screens/assets/image/") && assetsPrefix == null) {
                        assetsPrefix = name.substringBefore("screens/assets/image/")
                    }
                }

                if (dataPrefix == null) {
                    return@withContext false to "备份文件格式不正确：未找到 data 目录"
                }

                // 导入各表
                val skipped = mutableListOf<String>()

                importUsers(zf, dataPrefix!!, skipped)
                importCategories(zf, dataPrefix!!, skipped)
                importProducts(zf, dataPrefix!!, skipped)
                importOrders(zf, dataPrefix!!, skipped)

                // 复制图片
                copyImagesFromZip(zf, assetsPrefix)

                // 旧版备份的分类名归一化（电子产品→电子 等，鞋子并入服装）
                inventoryManager.normalizeLegacyCategories()

                val msg = if (skipped.isEmpty()) "数据导入成功，应用已更新"
                else "数据导入成功（跳过: ${skipped.joinToString(", ")}）"
                true to msg
            }
        } catch (e: Exception) {
            false to "导入失败: ${e.message}"
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private fun readEntry(zf: ZipFile, prefix: String, filename: String): String? {
        val entry = zf.getEntry("$prefix$filename") ?: return null
        return zf.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun importUsers(zf: ZipFile, prefix: String, skipped: MutableList<String>) {
        val json = readEntry(zf, prefix, "data/users.json") ?: return
        val type = object : TypeToken<List<Map<String, Any>>>() {}.type
        val list: List<Map<String, Any>> = try {
            gson.fromJson(json, type) ?: return
        } catch (e: Exception) {
            skipped.add("users.json")
            return
        }

        db.userDao().clearBlocking()
        db.addressDao().clearBlocking()

        list.forEach { map ->
            val phone = map["phone"] as? String ?: return@forEach
            val existingSalt = map["salt"] as? String
            val passwordField = map["password"] as? String ?: ""

            val (passwordHash, salt) = if (existingSalt != null) {
                // 已是哈希密码（Kotlin 导出）
                passwordField to existingSalt
            } else {
                // 明文密码（Python 导出），F3 自动转哈希
                val newSalt = Crypto.generateSalt()
                Crypto.hashPassword(passwordField, newSalt) to newSalt
            }

            val user = User(
                username = map["username"] as? String ?: "",
                phone = phone,
                passwordHash = passwordHash,
                salt = salt,
                email = map["email"] as? String ?: "",
                name = map["name"] as? String ?: "",
                registerTime = map["register_time"] as? String ?: "",
                lastLoginTime = map["last_login_time"] as? String ?: ""
            )
            val userId = db.userDao().insertBlocking(user)

            // 导入地址
            val addresses = map["usual_address"] as? List<String> ?: emptyList()
            addresses.forEachIndexed { index, raw ->
                val decoded = AddressCodec.decode(raw) ?: return@forEachIndexed
                db.addressDao().insertBlocking(
                    Address(
                        userId = userId,
                        name = decoded.first,
                        phone = decoded.second,
                        address = decoded.third,
                        position = index
                    )
                )
            }
        }
    }

    private fun importCategories(zf: ZipFile, prefix: String, skipped: MutableList<String>) {
        val json = readEntry(zf, prefix, "data/categories.json") ?: return
        val type = object : TypeToken<List<Map<String, Any>>>() {}.type
        val list: List<Map<String, Any>> = try {
            gson.fromJson(json, type) ?: return
        } catch (e: Exception) {
            skipped.add("categories.json")
            return
        }

        db.categoryDao().clearBlocking()
        list.forEach { map ->
            db.categoryDao().insertBlocking(
                Category(
                    id = map["id"] as? String ?: return@forEach,
                    name = map["name"] as? String ?: "",
                    icon = map["icon"] as? String ?: "",
                    description = map["description"] as? String ?: "",
                    createdAt = map["created_at"] as? String ?: ""
                )
            )
        }
    }

    private fun importProducts(zf: ZipFile, prefix: String, skipped: MutableList<String>) {
        val json = readEntry(zf, prefix, "data/products.json") ?: return
        val type = object : TypeToken<List<Map<String, Any>>>() {}.type
        val list: List<Map<String, Any>> = try {
            gson.fromJson(json, type) ?: return
        } catch (e: Exception) {
            skipped.add("products.json")
            return
        }

        db.productDao().clearBlocking()
        list.forEach { map ->
            val imagesRaw = map["images"] as? List<String> ?: emptyList()
            val specs = map["specifications"] as? Map<String, Any> ?: emptyMap()

            db.productDao().insertBlocking(
                Product(
                    id = map["id"] as? String ?: return@forEach,
                    name = map["name"] as? String ?: "",
                    description = map["description"] as? String ?: "",
                    price = (map["price"] as? Number)?.toDouble() ?: 0.0,
                    suggest = (map["suggest"] as? Number)?.toDouble() ?: 0.0,
                    category = map["category"] as? String ?: "",
                    stock = (map["stock"] as? Number)?.toInt() ?: 0,
                    unit = map["unit"] as? String ?: "件",
                    imagesJson = ImageStorage.toJson(imagesRaw),
                    specificationsJson = gson.toJson(specs),
                    rating = (map["rating"] as? Number)?.toDouble() ?: 0.0,
                    salesCount = (map["sales_count"] as? Number)?.toInt() ?: 0,
                    isFeatured = map["is_featured"] as? Boolean ?: false,
                    createdAt = map["created_at"] as? String ?: ""
                )
            )
        }
    }

    private fun importOrders(zf: ZipFile, prefix: String, skipped: MutableList<String>) {
        val json = readEntry(zf, prefix, "data/orders.json") ?: return
        val type = object : TypeToken<List<Map<String, Any>>>() {}.type
        val list: List<Map<String, Any>> = try {
            gson.fromJson(json, type) ?: return
        } catch (e: Exception) {
            skipped.add("orders.json")
            return
        }

        db.orderDao().clearBlocking()
        db.orderItemDao().clearBlocking()

        list.forEach { map ->
            val orderId = map["order_id"] as? String ?: return@forEach
            val order = OrderEntity(
                orderId = orderId,
                userName = map["user_name"] as? String ?: "",
                userPhone = map["user_phone"] as? String ?: "",
                subtotal = (map["subtotal"] as? Number)?.toDouble() ?: 0.0,
                discount = (map["discount"] as? Number)?.toDouble() ?: 0.0,
                total = (map["total"] as? Number)?.toDouble() ?: 0.0,
                address = map["address"] as? String ?: "",
                paymentMethod = map["payment_method"] as? String ?: "",
                status = map["status"] as? String ?: "delivered",
                createdAt = map["created_at"] as? String ?: "",
                updatedAt = map["updated_at"] as? String ?: ""
            )
            db.orderDao().insertBlocking(order)

            val items = map["items"] as? List<Map<String, Any>> ?: emptyList()
            items.forEach { itemMap ->
                val specs = itemMap["specifications"] as? Map<String, Any> ?: emptyMap()
                db.orderItemDao().insertBlocking(
                    OrderItemEntity(
                        orderId = orderId,
                        productId = itemMap["product_id"] as? String ?: "",
                        productName = itemMap["product_name"] as? String ?: "",
                        price = (itemMap["price"] as? Number)?.toDouble() ?: 0.0,
                        quantity = (itemMap["quantity"] as? Number)?.toInt() ?: 0,
                        image = itemMap["image"] as? String ?: "",
                        specificationsJson = gson.toJson(specs),
                        discountPrice = (itemMap["discount_price"] as? Number)?.toDouble(),
                        suggest = (itemMap["suggest"] as? Number)?.toDouble() ?: 0.0
                    )
                )
            }
        }
    }

    private fun copyImagesFromZip(zf: ZipFile, assetsPrefix: String?) {
        if (assetsPrefix == null) return
        val imagesDir = ImageStorage.imagesDir(context)
        zf.entries().toList().forEach { entry ->
            if (entry.isDirectory) return@forEach
            if (!entry.name.contains("screens/assets/image/")) return@forEach
            val fileName = entry.name.substringAfterLast('/')
            if (fileName.isBlank()) return@forEach
            val target = File(imagesDir, fileName)
            zf.getInputStream(entry).use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
        }
    }

    // ===== 扫描 Download 目录 ZIP =====

    suspend fun scanDownloadZips(): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val result = mutableListOf<Pair<String, String>>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val projection = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.DATE_ADDED
            )
            val selection = "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?"
            val args = arrayOf("$ZIP_PREFIX%.zip")
            val sort = "${MediaStore.Downloads.DATE_ADDED} DESC"
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection, selection, args, sort
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol)
                    val uri = Uri.withAppendedPath(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        id.toString()
                    )
                    result.add(name to uri.toString())
                }
            }
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            dir.listFiles { f -> f.name.startsWith(ZIP_PREFIX) && f.name.endsWith(".zip") }
                ?.sortedByDescending { it.lastModified() }
                ?.forEach { result.add(it.name to it.absolutePath) }
        }
        result
    }

    // ===== DAO Blocking 辅助 =====

    private fun <T> runBlockingIO(block: suspend () -> T): T =
        kotlinx.coroutines.runBlocking(Dispatchers.IO) { block() }

    private fun UserDao.allBlocking() = runBlockingIO { all() }
    private fun UserDao.insertBlocking(user: User) = runBlockingIO { insert(user) }
    private fun UserDao.clearBlocking() = runBlockingIO { clear() }

    private fun AddressDao.findByUserBlocking(userId: Long) = runBlockingIO { findByUser(userId) }
    private fun AddressDao.insertBlocking(address: Address) = runBlockingIO { insert(address) }
    private fun AddressDao.clearBlocking() = runBlockingIO { clear() }

    private fun CategoryDao.allBlocking() = runBlockingIO { all() }
    private fun CategoryDao.insertBlocking(cat: Category) = runBlockingIO { insert(cat) }
    private fun CategoryDao.clearBlocking() = runBlockingIO { clear() }

    private fun ProductDao.allBlocking() = runBlockingIO { all() }
    private fun ProductDao.insertBlocking(prod: Product) = runBlockingIO { insert(prod) }
    private fun ProductDao.clearBlocking() = runBlockingIO { clear() }

    private fun OrderDao.allBlocking() = runBlockingIO { all() }
    private fun OrderDao.insertBlocking(order: OrderEntity) = runBlockingIO { insert(order) }
    private fun OrderDao.clearBlocking() = runBlockingIO { clear() }

    private fun OrderItemDao.findByOrderBlocking(orderId: String) = runBlockingIO { findByOrder(orderId) }
    private fun OrderItemDao.insertBlocking(item: OrderItemEntity) = runBlockingIO { insert(item) }
    private fun OrderItemDao.clearBlocking() = runBlockingIO { clear() }
}
