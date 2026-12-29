package com.business.shopcart.data

import com.business.shopcart.data.dao.AddressDao
import com.business.shopcart.data.dao.UserDao
import com.business.shopcart.data.entity.Address
import com.business.shopcart.data.entity.User
import com.business.shopcart.util.AddressCodec
import com.business.shopcart.util.Crypto
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** 用户与收货地址管理：注册/登录/改密/资料/地址 CRUD，密码一律哈希+盐存储 */
class UserManager(private val userDao: UserDao, private val addressDao: AddressDao) {

    companion object {
        val PHONE_REGEX = Regex("^1[3-9]\\d{9}$")
        const val MAX_ADDRESSES = 100
        private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }

    fun now(): String = LocalDateTime.now().format(TIME_FMT)

    data class Result(val success: Boolean, val message: String, val user: User? = null)

    suspend fun register(phone: String, password: String, name: String): Result {
        if (phone.isBlank() || password.isBlank() || name.isBlank()) {
            return Result(false, "请填写所有字段")
        }
        if (!PHONE_REGEX.matches(phone)) {
            return Result(false, "手机号格式不正确")
        }
        if (password.length < 6) {
            return Result(false, "密码长度至少6位")
        }
        if (AddressCodec.containsSeparator(name)) {
            return Result(false, "昵称不能包含 ~ 字符")
        }
        if (userDao.findByPhone(phone) != null) {
            return Result(false, "手机号已注册")
        }
        val salt = Crypto.generateSalt()
        val user = User(
            username = name,
            phone = phone,
            passwordHash = Crypto.hashPassword(password, salt),
            salt = salt,
            name = name,
            registerTime = now()
        )
        return try {
            userDao.insert(user)
            Result(true, "注册成功！请登录")
        } catch (e: Exception) {
            Result(false, "注册失败：${e.message}")
        }
    }

    suspend fun login(phone: String, password: String): Result {
        if (phone.isBlank() || password.isBlank()) {
            return Result(false, "请输入手机号和密码")
        }
        if (!PHONE_REGEX.matches(phone)) {
            return Result(false, "手机号格式不正确")
        }
        val user = userDao.findByPhone(phone) ?: return Result(false, "用户不存在")
        if (!Crypto.verifyPassword(password, user.salt, user.passwordHash)) {
            return Result(false, "密码错误")
        }
        val updated = user.copy(lastLoginTime = now())
        userDao.update(updated)
        return Result(true, "欢迎回来，${user.username}！", updated)
    }

    /** 演示账号登录：不存在则创建（13800138000 / 123456），存在直接登 */
    suspend fun demoLogin(): Result {
        var demo = userDao.findByPhone("13800138000")
        if (demo == null) {
            val salt = Crypto.generateSalt()
            demo = User(
                username = "demo",
                phone = "13800138000",
                passwordHash = Crypto.hashPassword("123456", salt),
                salt = salt,
                name = "demo",
                registerTime = now()
            )
            userDao.insert(demo)
        }
        val updated = demo.copy(lastLoginTime = now())
        userDao.update(updated)
        return Result(true, "演示登录成功！欢迎${demo.username}", updated)
    }

    suspend fun getUser(id: Long): User? = userDao.findById(id)

    suspend fun updatePassword(userId: Long, oldPassword: String, newPassword: String): Pair<Boolean, String> {
        val user = userDao.findById(userId) ?: return false to "用户不存在"
        if (!Crypto.verifyPassword(oldPassword, user.salt, user.passwordHash)) {
            return false to "旧密码输入错误"
        }
        if (newPassword.length < 6) {
            return false to "密码长度至少6位"
        }
        val newSalt = Crypto.generateSalt()
        userDao.update(
            user.copy(
                passwordHash = Crypto.hashPassword(newPassword, newSalt),
                salt = newSalt
            )
        )
        return true to "密码修改成功"
    }

    suspend fun updateUserInfo(userId: Long, name: String, phone: String, email: String): Pair<Boolean, String> {
        if (name.isBlank()) return false to "用户名不能为空"
        if (!PHONE_REGEX.matches(phone)) return false to "手机号格式不正确"
        if (email.isNotBlank() && !email.contains("@")) return false to "请正确填写邮箱名称与后缀"
        val existing = userDao.findByPhone(phone)
        if (existing != null && existing.id != userId) return false to "手机号已被其他账号使用"
        val user = userDao.findById(userId) ?: return false to "用户不存在"
        userDao.update(user.copy(username = name, name = name, phone = phone, email = email))
        return true to "个人信息更新成功"
    }

    suspend fun listAddresses(userId: Long): List<Address> = addressDao.findByUser(userId)

    suspend fun addAddress(userId: Long, name: String, phone: String, address: String): Pair<Boolean, String> {
        if (name.isBlank() || phone.isBlank() || address.isBlank()) {
            return false to "请填写完整的收货信息"
        }
        if (AddressCodec.containsSeparator(name)) {
            return false to "收货人不能包含 ~ 字符"
        }
        val count = addressDao.countByUser(userId)
        if (count >= MAX_ADDRESSES) {
            return false to "地址数量已达上限（$MAX_ADDRESSES）"
        }
        addressDao.insert(Address(userId = userId, name = name, phone = phone, address = address, position = count))
        return true to "地址已添加"
    }

    suspend fun updateAddress(addressId: Long, name: String, phone: String, address: String): Pair<Boolean, String> {
        if (name.isBlank() || phone.isBlank() || address.isBlank()) {
            return false to "请填写完整的收货信息"
        }
        if (AddressCodec.containsSeparator(name)) {
            return false to "收货人不能包含 ~ 字符"
        }
        if (AddressCodec.containsSeparator(address)) {
            return false to "地址中不能包含特殊字符'~'"
        }
        val old = addressDao.findById(addressId) ?: return false to "地址不存在"
        addressDao.update(old.copy(name = name, phone = phone, address = address))
        return true to "地址已更新"
    }

    suspend fun deleteAddress(addressId: Long): Pair<Boolean, String> {
        addressDao.deleteById(addressId)
        return true to "地址已删除"
    }

    suspend fun importAddresses(userId: Long, raws: List<String>) {
        addressDao.deleteByUser(userId)
        raws.forEachIndexed { index, raw ->
            val decoded = AddressCodec.decode(raw) ?: return@forEachIndexed
            addressDao.insert(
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

    suspend fun exportAddresses(userId: Long): List<String> {
        return addressDao.findByUser(userId).map { AddressCodec.encode(it.name, it.phone, it.address) }
    }
}
