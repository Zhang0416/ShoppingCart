package com.business.shopcart.ui.home

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.business.shopcart.App
import com.business.shopcart.R
import com.business.shopcart.databinding.ActivityHomeBinding
import com.business.shopcart.ui.cart.CartActivity
import com.business.shopcart.ui.inventory.InventoryActivity
import com.business.shopcart.ui.orders.OrdersActivity
import com.business.shopcart.ui.product.ProductListActivity
import com.business.shopcart.ui.profile.ProfileActivity
import com.business.shopcart.util.OtpHelper
import com.business.shopcart.util.Ui
import com.business.shopcart.util.showStyled
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** 首页：商品/订单/库存/个人中心四大入口，右上角购物车带数量徽章 */
class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding
    private val app: App get() = App.get()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener {
            Ui.info(this, "菜单功能开发中")
        }
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                com.business.shopcart.R.id.action_cart -> {
                    startActivity(Intent(this, CartActivity::class.java))
                    true
                }
                else -> false
            }
        }

        binding.cardProducts.setOnClickListener {
            startActivity(Intent(this, ProductListActivity::class.java))
        }
        binding.cardOrders.setOnClickListener { enterWithOtp(OrdersActivity::class.java) }
        binding.cardProfile.setOnClickListener {
            startActivity(Intent(this, ProfileActivity::class.java))
        }
        binding.cardInventory.setOnClickListener { enterWithOtp(InventoryActivity::class.java) }
    }

    override fun onResume() {
        super.onResume()
        val user = app.currentUser
        binding.tvUser.text = if (user != null) "欢迎回来，${user.name.ifBlank { user.username }}"
        else "请先登录"
        invalidateOptionsMenu()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_home, menu)
        val item = menu.findItem(R.id.action_cart)
        item?.actionView?.setOnClickListener {
            startActivity(Intent(this, CartActivity::class.java))
        }
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val actionView = menu.findItem(R.id.action_cart)?.actionView
        actionView?.setOnClickListener {
            startActivity(Intent(this, CartActivity::class.java))
        }
        // 更新购物车徽章
        val badge = actionView?.findViewById<TextView>(R.id.tvBadge)
        val count = app.cart.itemCount
        if (badge != null) {
            if (count > 0) {
                badge.visibility = View.VISIBLE
                badge.text = if (count > 99) "99+" else count.toString()
            } else {
                badge.visibility = View.GONE
            }
        }
        return super.onPrepareOptionsMenu(menu)
    }

    /** 订单管理 / 库存管理入口：动态口令验证，有效期内免重复验证；开关关闭则免验证 */
    private fun enterWithOtp(target: Class<*>) {
        if (!app.prefs.otpVerifyEnabled) {
            startActivity(Intent(this, target))
            return
        }
        if (OtpHelper.isVerified(app.prefs.otpVerifiedAtMs, app.prefs.otpVerifyMinutes)) {
            startActivity(Intent(this, target))
            return
        }
        val input = EditText(this).apply {
            hint = "请输入动态口令"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("动态口令验证")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("验证") { _, _ ->
                val userCode = input.text.toString().trim().toIntOrNull() ?: -1
                if (userCode == OtpHelper.currentCode()) {
                    app.prefs.otpVerifiedAtMs = System.currentTimeMillis()
                    startActivity(Intent(this, target))
                } else {
                    Ui.error(binding.root, "口令错误，请检查口令是否正确")
                }
            }
            .showStyled()
    }
}
