package com.business.shopcart

import android.app.Application
import com.business.shopcart.data.AppDatabase
import com.business.shopcart.data.InventoryManager
import com.business.shopcart.data.OrderManager
import com.business.shopcart.data.SeedImporter
import com.business.shopcart.data.ShoppingCart
import com.business.shopcart.data.UserManager
import com.business.shopcart.data.ZipMigrator
import com.business.shopcart.data.entity.User
import com.business.shopcart.util.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 全局 Application：单例持有数据库、各业务管理器与内存购物车；启动时恢复登录态并导入种子数据 */
class App : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var db: AppDatabase
        private set
    lateinit var prefs: Prefs
        private set
    lateinit var userManager: UserManager
        private set
    lateinit var orderManager: OrderManager
        private set
    lateinit var inventoryManager: InventoryManager
        private set
    lateinit var seedImporter: SeedImporter
        private set
    lateinit var printerManager: com.business.shopcart.printer.BluetoothPrinterManager
        private set
    lateinit var zipMigrator: ZipMigrator
        private set

    val cart = ShoppingCart()

    /** 当前登录用户（内存态，登录成功后赋值） */
    var currentUser: User? = null

    var appVersion: String = "2.0.0"
        private set

    companion object {
        @Volatile
        private var INSTANCE: App? = null

        fun get(): App = INSTANCE ?: throw IllegalStateException("App not initialized")
    }

    override fun onCreate() {
        super.onCreate()
        INSTANCE = this
        db = AppDatabase.get(this)
        prefs = Prefs(this)
        userManager = UserManager(db.userDao(), db.addressDao())
        orderManager = OrderManager(db, db.orderDao(), db.orderItemDao(), db.productDao())
        inventoryManager = InventoryManager(this, db.categoryDao(), db.productDao())
        seedImporter = SeedImporter(this, db, prefs)
        printerManager = com.business.shopcart.printer.BluetoothPrinterManager(this)
        zipMigrator = ZipMigrator(this, db, inventoryManager)
        appVersion = readVersionName()
        // 恢复持久化登录态
        val uid = prefs.currentUserId
        if (uid >= 0) {
            appScope.launch {
                currentUser = userManager.getUser(uid)
            }
        }
        // 首次启动导入种子数据，随后归一化旧分类名
        appScope.launch(Dispatchers.IO) {
            seedImporter.seedIfEmpty()
            inventoryManager.normalizeLegacyCategories()
        }
        // 上次连接成功的打印机，启动时静默自动重连（失败不打扰用户）
        printerManager.autoConnect()
    }

    private fun readVersionName(): String {
        return try {
            val info = packageManager.getPackageInfo(packageName, 0)
            info.versionName ?: "2.0.0"
        } catch (e: Exception) {
            "2.0.0"
        }
    }

    fun logout() {
        currentUser = null
        prefs.logout()
        cart.clear()
    }
}
