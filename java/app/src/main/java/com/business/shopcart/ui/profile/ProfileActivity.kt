package com.business.shopcart.ui.profile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.business.shopcart.App
import com.business.shopcart.R
import com.business.shopcart.data.ZipMigrator
import com.business.shopcart.data.entity.Address
import com.business.shopcart.data.entity.User
import com.business.shopcart.databinding.ActivityProfileBinding
import com.business.shopcart.databinding.DialogAddressFormBinding
import com.business.shopcart.databinding.DialogPrinterBinding
import com.business.shopcart.databinding.ItemManageAddressBinding
import com.business.shopcart.databinding.ItemPrinterDeviceBinding
import com.business.shopcart.printer.BluetoothPrinterManager
import com.business.shopcart.ui.login.LoginActivity
import com.business.shopcart.util.Ui
import com.business.shopcart.util.showStyled
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProfileActivity : AppCompatActivity() {

    private lateinit var binding: ActivityProfileBinding
    private val app: App get() = App.get()
    private var currentUser: User? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { finish() }

        currentUser = app.currentUser
        refreshUserCard()

        binding.btnChangePassword.setOnClickListener { showChangePasswordDialog() }
        binding.btnChangeInfo.setOnClickListener { showChangeInfoDialog() }
        binding.btnAddresses.setOnClickListener { showAddressesDialog() }
        binding.btnDataMigration.setOnClickListener { showDataMigrationDialog() }
        binding.btnPrinter.setOnClickListener { showPrinterDialog() }

        binding.switchDarkMode.isChecked =
            AppCompatDelegate.getDefaultNightMode() == AppCompatDelegate.MODE_NIGHT_YES
        binding.switchDarkMode.setOnCheckedChangeListener { _, isChecked ->
            AppCompatDelegate.setDefaultNightMode(
                if (isChecked) AppCompatDelegate.MODE_NIGHT_YES
                else AppCompatDelegate.MODE_NIGHT_NO
            )
        }

        binding.switchOtpVerify.isChecked = app.prefs.otpVerifyEnabled
        binding.rowOtpDuration.visibility =
            if (app.prefs.otpVerifyEnabled) android.view.View.VISIBLE else android.view.View.GONE
        refreshOtpDuration()
        binding.switchOtpVerify.setOnCheckedChangeListener { _, isChecked ->
            app.prefs.otpVerifyEnabled = isChecked
            binding.rowOtpDuration.visibility =
                if (isChecked) android.view.View.VISIBLE else android.view.View.GONE
        }
        binding.rowOtpDuration.setOnClickListener { showOtpDurationDialog() }

        binding.btnAbout.setOnClickListener { showAboutDialog() }
        binding.btnHelp.setOnClickListener { showHelpDialog() }
        binding.btnFeedback.setOnClickListener { showFeedbackDialog() }
        binding.btnLogout.setOnClickListener { confirmLogout() }
    }

    private fun refreshOtpDuration() {
        binding.tvOtpDurationValue.text = "${app.prefs.otpVerifyMinutes} 分钟"
    }

    private fun showOtpDurationDialog() {
        val options = intArrayOf(1, 2, 5, 10, 30)
        val labels = options.map { "$it 分钟" }.toTypedArray()
        val current = options.indexOf(app.prefs.otpVerifyMinutes).takeIf { it >= 0 } ?: 1
        MaterialAlertDialogBuilder(this)
            .setTitle("免验证时长")
            .setSingleChoiceItems(labels, current) { dialog, which ->
                app.prefs.otpVerifyMinutes = options[which]
                refreshOtpDuration()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .showStyled()
    }

    private fun refreshUserCard() {        val user = currentUser
        if (user != null) {
            binding.tvUserName.text = user.name.ifBlank { user.username }
            binding.tvUserPhone.text = "手机号：${user.phone}"
            binding.tvUserEmail.text = "邮箱：${user.email.ifBlank { "未设置" }}"
        } else {
            binding.tvUserName.text = "请先登录"
            binding.tvUserPhone.text = "手机号：未登录"
            binding.tvUserEmail.text = "邮箱：未登录"
        }
    }

    // ===== 修改密码 =====

    private fun showChangePasswordDialog() {
        val user = currentUser ?: run {
            Ui.error(binding.root, "请先登录")
            return
        }
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val etOld = android.widget.EditText(this).apply { hint = "旧密码"; inputType = 0x81 }
        val etNew = android.widget.EditText(this).apply { hint = "新密码"; inputType = 0x81 }
        val etConfirm = android.widget.EditText(this).apply { hint = "确认新密码"; inputType = 0x81 }
        container.addView(etOld)
        container.addView(etNew)
        container.addView(etConfirm)

        MaterialAlertDialogBuilder(this)
            .setTitle("修改密码")
            .setView(container)
            .setPositiveButton("确认修改", null)
            .setNegativeButton("取消", null)
            .showStyled()
            .also { dialog ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val old = etOld.text?.toString().orEmpty()
                    val newPwd = etNew.text?.toString().orEmpty()
                    val confirm = etConfirm.text?.toString().orEmpty()
                    if (old.isBlank() || newPwd.isBlank() || confirm.isBlank()) {
                        Ui.error(container, "请填写所有字段")
                        return@setOnClickListener
                    }
                    if (newPwd != confirm) {
                        Ui.error(container, "两次输入的新密码不一致")
                        return@setOnClickListener
                    }
                    lifecycleScope.launch {
                        val (ok, msg) = withContext(Dispatchers.IO) {
                            app.userManager.updatePassword(user.id, old, newPwd)
                        }
                        if (ok) {
                            dialog.dismiss()
                            Ui.ok(binding.root, msg)
                        } else {
                            Ui.error(container, msg)
                        }
                    }
                }
            }
    }

    // ===== 修改个人信息 =====

    private fun showChangeInfoDialog() {
        val user = currentUser ?: run {
            Ui.error(binding.root, "请先登录")
            return
        }
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        fun field(label: String, text: String, inputType: Int = 0x1): com.google.android.material.textfield.TextInputLayout {
            val til = com.google.android.material.textfield.TextInputLayout(this, null, com.google.android.material.R.attr.textInputOutlinedStyle)
            til.hint = label
            val et = com.google.android.material.textfield.TextInputEditText(this)
            et.setText(text)
            et.inputType = inputType
            til.addView(et)
            container.addView(til)
            return til
        }
        val tilName = field("用户名", user.name.ifBlank { user.username })
        val tilPhone = field("手机号", user.phone, 0x3)
        val tilEmail = field("邮箱", user.email)

        MaterialAlertDialogBuilder(this)
            .setTitle("修改个人信息")
            .setView(container)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .showStyled()
            .also { dialog ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val name = tilName.editText?.text?.toString()?.trim().orEmpty()
                    val phone = tilPhone.editText?.text?.toString()?.trim().orEmpty()
                    val email = tilEmail.editText?.text?.toString()?.trim().orEmpty()
                    lifecycleScope.launch {
                        val (ok, msg) = withContext(Dispatchers.IO) {
                            app.userManager.updateUserInfo(user.id, name, phone, email)
                        }
                        if (ok) {
                            dialog.dismiss()
                            val updated = withContext(Dispatchers.IO) {
                                app.userManager.getUser(user.id)
                            }
                            currentUser = updated
                            app.currentUser = updated
                            refreshUserCard()
                            Ui.ok(binding.root, msg)
                        } else {
                            Ui.error(container, msg)
                        }
                    }
                }
            }
    }

    // ===== 收货地址管理 =====

    private fun showAddressesDialog() {
        val user = currentUser ?: run {
            Ui.error(binding.root, "请先登录")
            return
        }
        val dialogView = LayoutInflater.from(this)
            .inflate(com.business.shopcart.R.layout.dialog_address_list, null, false)
        val rv = dialogView.findViewById<RecyclerView>(com.business.shopcart.R.id.rvAddresses)
        rv.layoutManager = LinearLayoutManager(this)

        val adapter = AddressAdapter(
            onEdit = { addr -> showAddressForm(user.id, addr) },
            onDelete = { addr -> confirmDeleteAddress(addr) }
        )
        rv.adapter = adapter

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("收货地址管理")
            .setView(dialogView)
            .setPositiveButton("新增地址", null)
            .setNegativeButton("关闭", null)
            .showStyled()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            showAddressForm(user.id, null)
        }

        lifecycleScope.launch {
            val addresses = withContext(Dispatchers.IO) {
                app.userManager.listAddresses(user.id)
            }
            adapter.submit(addresses)
        }
    }

    private fun showAddressForm(userId: Long, address: Address?) {
        val form = DialogAddressFormBinding.inflate(layoutInflater)
        address?.let {
            form.etAddrName.setText(it.name)
            form.etAddrPhone.setText(it.phone)
            form.etAddrDetail.setText(it.address)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (address == null) "新增地址" else "编辑地址")
            .setView(form.root)
            .setPositiveButton(if (address == null) "新增" else "保存", null)
            .setNegativeButton("取消", null)
            .showStyled()
            .also { dialog ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val name = form.etAddrName.text?.toString()?.trim().orEmpty()
                    val phone = form.etAddrPhone.text?.toString()?.trim().orEmpty()
                    val detail = form.etAddrDetail.text?.toString()?.trim().orEmpty()
                    lifecycleScope.launch {
                        val (ok, msg) = withContext(Dispatchers.IO) {
                            if (address == null) {
                                app.userManager.addAddress(userId, name, phone, detail)
                            } else {
                                app.userManager.updateAddress(address.id, name, phone, detail)
                            }
                        }
                        if (ok) {
                            dialog.dismiss()
                            Ui.ok(binding.root, msg)
                            // 刷新地址列表
                            showAddressesDialog()
                        } else {
                            Ui.error(form.root, msg)
                        }
                    }
                }
            }
    }

    private fun confirmDeleteAddress(address: Address) {
        MaterialAlertDialogBuilder(this)
            .setTitle("确认删除")
            .setMessage("确定要删除该地址吗？")
            .setPositiveButton("确认") { _, _ ->
                lifecycleScope.launch {
                    val (ok, msg) = withContext(Dispatchers.IO) {
                        app.userManager.deleteAddress(address.id)
                    }
                    if (ok) {
                        Ui.ok(binding.root, msg)
                        showAddressesDialog()
                    } else {
                        Ui.error(binding.root, msg)
                    }
                }
            }
            .setNegativeButton("取消", null)
            .showStyled()
    }

    // ===== 关于我们 =====

    private fun showAboutDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("关于购物商城")
            .setMessage(
                "购物商城 v${app.appVersion}\n\n" +
                        "一个功能完整的移动购物应用\n" +
                        "支持用户管理、商品浏览、购物车、订单管理等功能\n\n" +
                        "开发者: ShoppingCart Team\n" +
                        "联系方式: support@shoppingcart.com\n" +
                        "官方网站: https://www.shoppingcart.com"
            )
            .setPositiveButton("确定", null)
            .showStyled()
    }

    // ===== 帮助中心 =====

    private fun showHelpDialog() {
        val helpText = """
            1. 如何添加商品到购物车？
               - 在商品浏览页面点击"加入购物车"按钮

            2. 如何查看历史订单？
               - 在主页面点击"订单管理"

            3. 如何管理用户账号？
               - 在主页点击"个人中心"，可以添加/编辑/删除用户信息

            4. 如何修改个人信息？
               - 在个人中心点击"修改个人信息"

            5. 如何退出登录？
               - 在主页或个人中心都有退出登录选项
        """.trimIndent()
        MaterialAlertDialogBuilder(this)
            .setTitle("帮助中心")
            .setMessage(helpText)
            .setPositiveButton("关闭", null)
            .showStyled()
    }

    // ===== 反馈建议 =====

    private fun showFeedbackDialog() {
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val etFeedback = android.widget.EditText(this).apply {
            hint = "请输入您的反馈建议"
            minLines = 4
            gravity = android.view.Gravity.TOP
        }
        container.addView(etFeedback)

        MaterialAlertDialogBuilder(this)
            .setTitle("反馈建议")
            .setView(container)
            .setPositiveButton("提交", null)
            .setNegativeButton("取消", null)
            .showStyled()
            .also { dialog ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val feedback = etFeedback.text?.toString()?.trim().orEmpty()
                    if (feedback.isBlank()) {
                        Ui.error(container, "请输入反馈内容")
                        return@setOnClickListener
                    }
                    dialog.dismiss()
                    Ui.ok(binding.root, "感谢您的反馈！")
                }
            }
    }

    // ===== 退出登录 =====

    private fun confirmLogout() {
        val user = currentUser
        if (user == null) {
            Ui.error(binding.root, "您还没有登录")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("退出登录")
            .setMessage("确定要退出登录吗？\n当前用户：${user.name.ifBlank { user.username }}")
            .setPositiveButton("确定") { _, _ ->
                app.logout()
                val intent = Intent(this, LoginActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                startActivity(intent)
                finish()
            }
            .setNegativeButton("取消", null)
            .showStyled()
    }

    // ===== 蓝牙打印机 =====

    private lateinit var printerBinding: DialogPrinterBinding
    private lateinit var printerAdapter: PrinterDeviceAdapter
    private var printerDialog: AlertDialog? = null

    private val bluetoothPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            val allGranted = grants.values.all { it }
            if (allGranted) {
                startScanPrinter()
            } else {
                Ui.error(binding.root, "需要蓝牙权限才能扫描设备")
            }
        }

    private fun showPrinterDialog() {
        printerBinding = DialogPrinterBinding.inflate(layoutInflater)
        printerAdapter = PrinterDeviceAdapter { device ->
            connectPrinter(device)
        }
        printerBinding.rvPrinterDevices.layoutManager = LinearLayoutManager(this)
        printerBinding.rvPrinterDevices.adapter = printerAdapter

        printerBinding.btnScanPrinter.setOnClickListener { requestBluetoothPermissionAndScan() }
        printerBinding.btnDisconnectPrinter.setOnClickListener {
            app.printerManager.disconnect()
            printerBinding.tvPrinterStatus.text = "状态: 未连接"
            printerBinding.tvPrinterDevice.text = "设备: 无"
            printerAdapter.submit(emptyList())
        }

        app.printerManager.setStateCallback { state, device, error ->
            updatePrinterUi(state, device, error)
        }

        updatePrinterUi(
            app.printerManager.state,
            app.printerManager.connectedDevice,
            app.printerManager.lastError
        )

        printerDialog = MaterialAlertDialogBuilder(this)
            .setTitle("连接蓝牙打印机")
            .setView(printerBinding.root)
            .setNegativeButton("关闭") { _, _ ->
                app.printerManager.setStateCallback(null)
            }
            .showStyled()
    }

    private fun updatePrinterUi(
        state: BluetoothPrinterManager.State,
        device: BluetoothPrinterManager.DeviceInfo?,
        error: String
    ) {
        if (!::printerBinding.isInitialized) return
        val statusText = when (state) {
            BluetoothPrinterManager.State.DISCONNECTED -> "状态: 未连接"
            BluetoothPrinterManager.State.SCANNING -> "状态: 正在扫描..."
            BluetoothPrinterManager.State.CONNECTING -> "状态: 正在连接..."
            BluetoothPrinterManager.State.CONNECTED -> "状态: 已连接"
            BluetoothPrinterManager.State.ERROR -> "状态: 错误 - ${error.ifBlank { "未知错误" }}"
        }
        printerBinding.tvPrinterStatus.text = statusText

        if (device != null && state == BluetoothPrinterManager.State.CONNECTED) {
            printerBinding.tvPrinterDevice.text = "设备: ${device.name} (${device.address})"
        } else if (state == BluetoothPrinterManager.State.SCANNING) {
            printerBinding.tvPrinterDevice.text = "正在搜索附近的蓝牙设备..."
        } else {
            printerBinding.tvPrinterDevice.text = "设备: 无"
        }
    }

    private fun requestBluetoothPermissionAndScan() {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val allGranted = needed.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        if (allGranted) {
            startScanPrinter()
        } else {
            bluetoothPermissionLauncher.launch(needed)
        }
    }

    private fun startScanPrinter() {
        if (!app.printerManager.isBluetoothEnabled()) {
            Ui.error(binding.root, "请先开启手机蓝牙")
            return
        }
        printerBinding.tvPrinterStatus.text = "状态: 正在扫描..."
        app.printerManager.scanDevices { devices ->
            if (!::printerBinding.isInitialized) return@scanDevices
            if (devices.isEmpty()) {
                Ui.info(this, "未发现已配对设备，请先在系统设置中配对打印机")
            }
            printerAdapter.submit(devices)
        }
    }

    private fun connectPrinter(device: BluetoothPrinterManager.DeviceInfo) {
        if (!::printerBinding.isInitialized) return
        printerBinding.tvPrinterStatus.text = "状态: 正在连接 ${device.name}..."
        app.printerManager.connect(device) { success, msg ->
            if (!::printerBinding.isInitialized) return@connect
            if (success) {
                Ui.ok(binding.root, "已连接: ${device.name}")
                printerDialog?.dismiss()
                app.printerManager.setStateCallback(null)
            } else {
                Ui.error(binding.root, "连接失败: $msg")
                printerAdapter.submit(emptyList())
            }
        }
    }

    // ===== 数据迁移 =====

    private fun showDataMigrationDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_data_migration, null)
        MaterialAlertDialogBuilder(this)
            .setTitle("数据迁移")
            .setView(view)
            .setNegativeButton("关闭", null)
            .showStyled()
            .also { dialog ->
                view.findViewById<android.widget.TextView>(R.id.tvExportOption).setOnClickListener {
                    dialog.dismiss()
                    showExportDialog()
                }
                view.findViewById<android.widget.TextView>(R.id.tvImportOption).setOnClickListener {
                    dialog.dismiss()
                    showImportPickerDialog()
                }
            }
    }

    private fun showExportDialog() {
        val keys = arrayOf("categories", "products", "orders", "users", "assets")
        val labels = arrayOf("类别信息", "商品信息", "订单信息", "用户信息", "字体和图片")
        val checked = booleanArrayOf(true, true, true, true, true)

        MaterialAlertDialogBuilder(this)
            .setTitle("导出数据")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("一键导出") { _, _ ->
                val selection = ZipMigrator.ExportSelection(
                    categories = checked[0],
                    products = checked[1],
                    orders = checked[2],
                    users = checked[3],
                    assets = checked[4]
                )
                if (!selection.categories && !selection.products && !selection.orders &&
                    !selection.users && !selection.assets
                ) {
                    Ui.error(binding.root, "请至少选择一项数据")
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    val (ok, msg) = app.zipMigrator.export(selection)
                    if (ok) Ui.ok(binding.root, msg)
                    else Ui.error(binding.root, msg)
                }
            }
            .setNegativeButton("取消", null)
            .showStyled()
    }

    private fun showImportPickerDialog() {
        lifecycleScope.launch {
            val zips = withContext(Dispatchers.IO) { app.zipMigrator.scanDownloadZips() }
            if (zips.isEmpty()) {
                Ui.error(binding.root, "未在下载目录中找到 ZIP 备份文件")
                return@launch
            }
            val names = zips.map { it.first }.toTypedArray()
            MaterialAlertDialogBuilder(this@ProfileActivity)
                .setTitle("选择备份文件")
                .setItems(names) { _, which ->
                    val (_, path) = zips[which]
                    lifecycleScope.launch {
                        val (ok, msg) = app.zipMigrator.import(path)
                        if (ok) Ui.ok(binding.root, msg)
                        else Ui.error(binding.root, msg)
                    }
                }
                .setNegativeButton("关闭", null)
                .showStyled()
        }
    }

    // ===== 地址列表 Adapter =====

    class AddressAdapter(
        private val onEdit: (Address) -> Unit,
        private val onDelete: (Address) -> Unit
    ) : RecyclerView.Adapter<AddressAdapter.VH>() {

        private var items = listOf<Address>()

        fun submit(list: List<Address>) {
            items = list
            notifyDataSetChanged()
        }

        class VH(val b: ItemManageAddressBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemManageAddressBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return VH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val addr = items[position]
            holder.b.tvAddrName.text = "收货人：${addr.name}"
            holder.b.tvAddrPhone.text = "电话：${addr.phone}"
            holder.b.tvAddrDetail.text = "地址：${addr.address}"
            holder.b.btnAddrEdit.setOnClickListener { onEdit(addr) }
            holder.b.btnAddrDelete.setOnClickListener { onDelete(addr) }
        }
    }

    // ===== 打印机设备 Adapter =====

    class PrinterDeviceAdapter(
        private val onConnect: (BluetoothPrinterManager.DeviceInfo) -> Unit
    ) : RecyclerView.Adapter<PrinterDeviceAdapter.VH>() {

        private var items = listOf<BluetoothPrinterManager.DeviceInfo>()

        fun submit(list: List<BluetoothPrinterManager.DeviceInfo>) {
            items = list
            notifyDataSetChanged()
        }

        class VH(val b: ItemPrinterDeviceBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemPrinterDeviceBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return VH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val dev = items[position]
            val pairedTag = if (dev.paired) " [已配对]" else ""
            holder.b.tvDeviceName.text = "${dev.name}$pairedTag"
            holder.b.tvDeviceAddress.text = dev.address
            holder.b.root.setOnClickListener { onConnect(dev) }
        }
    }
}
