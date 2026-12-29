package com.business.shopcart.ui.login

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.business.shopcart.App
import com.business.shopcart.databinding.ActivityLoginBinding
import com.business.shopcart.databinding.DialogRegisterBinding
import com.business.shopcart.ui.home.HomeActivity
import com.business.shopcart.util.Ui
import com.business.shopcart.util.showStyled
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/** 登录页：手机号+密码登录、注册、演示登录三个入口 */
class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private val app: App get() = App.get()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnLogin.setOnClickListener { doLogin() }
        binding.btnRegister.setOnClickListener { showRegisterDialog() }
        binding.btnDemoLogin.setOnClickListener { doDemoLogin() }
    }

    private fun doLogin() {
        val phone = binding.etPhone.text.toString().trim()
        val password = binding.etPassword.text.toString()
        if (phone.isBlank() || password.isBlank()) {
            Ui.error(binding.root, "请输入手机号和密码")
            return
        }
        lifecycleScope.launch {
            val result = app.userManager.login(phone, password)
            if (result.success) {
                app.prefs.currentUserId = result.user!!.id
                app.currentUser = result.user
                Ui.ok(binding.root, result.message)
                startActivity(Intent(this@LoginActivity, HomeActivity::class.java))
                finish()
            } else {
                Ui.error(binding.root, result.message)
            }
        }
    }

    private fun doDemoLogin() {
        lifecycleScope.launch {
            val result = app.userManager.demoLogin()
            if (result.success) {
                app.prefs.currentUserId = result.user!!.id
                app.currentUser = result.user
                Ui.ok(binding.root, result.message)
                startActivity(Intent(this@LoginActivity, HomeActivity::class.java))
                finish()
            } else {
                Ui.error(binding.root, result.message)
            }
        }
    }

    private fun showRegisterDialog() {
        val dialogBinding = DialogRegisterBinding.inflate(layoutInflater)
        MaterialAlertDialogBuilder(this)
            .setTitle("注册账号")
            .setView(dialogBinding.root)
            .setNegativeButton("取消", null)
            .setPositiveButton("注册") { _, _ ->
                val phone = dialogBinding.etRegPhone.text.toString().trim()
                val password = dialogBinding.etRegPassword.text.toString()
                val name = dialogBinding.etRegName.text.toString().trim()
                lifecycleScope.launch {
                    val result = app.userManager.register(phone, password, name)
                    if (result.success) {
                        Ui.ok(binding.root, result.message)
                        binding.etPhone.setText(phone)
                        binding.etPassword.setText(password)
                    } else {
                        Ui.error(binding.root, result.message)
                    }
                }
            }
            .showStyled()
    }
}
