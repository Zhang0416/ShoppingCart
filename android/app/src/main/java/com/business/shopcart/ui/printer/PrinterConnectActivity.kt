package com.business.shopcart.ui.printer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.business.shopcart.App
import com.business.shopcart.databinding.ActivityPrinterConnectBinding
import com.business.shopcart.databinding.ItemPrinterDeviceBinding
import com.business.shopcart.printer.BluetoothPrinterManager
import com.business.shopcart.util.Ui

/**
 * 蓝牙打印机连接页：个人中心"打印机"入口与订单详情"连接打印机"入口共用，
 * 逻辑与原个人中心弹窗一致（扫描已配对设备 → 点击连接 → 成功即返回）。
 * 以弹窗形式呈现（Manifest 配 Theme.ShopCart.DialogActivity）；
 * 从订单详情进入时 intent 带 EXTRA_ORDER_ID/EXTRA_SHOW_COST，连接成功 setResult(RESULT_OK) 回传。
 */
class PrinterConnectActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ORDER_ID = "orderId"
        const val EXTRA_SHOW_COST = "showCost"
    }

    private lateinit var binding: ActivityPrinterConnectBinding
    private val app: App get() = App.get()
    private lateinit var adapter: PrinterDeviceAdapter

    private val bluetoothPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants.values.all { it }) {
                startScan()
            } else {
                Ui.error(binding.root, "需要蓝牙权限才能扫描设备")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPrinterConnectBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = PrinterDeviceAdapter { device -> connectPrinter(device) }
        binding.rvPrinterDevices.layoutManager = LinearLayoutManager(this)
        binding.rvPrinterDevices.adapter = adapter

        binding.btnScanPrinter.setOnClickListener { requestPermissionAndScan() }
        binding.btnDisconnectPrinter.setOnClickListener {
            app.printerManager.disconnect()
            refreshUi(BluetoothPrinterManager.State.DISCONNECTED, null, "")
            adapter.submit(emptyList())
        }

        app.printerManager.setStateCallback { state, device, error -> refreshUi(state, device, error) }
        refreshUi(
            app.printerManager.state,
            app.printerManager.connectedDevice,
            app.printerManager.lastError
        )
    }

    /** 弹窗 Activity：宽度 92% 屏，高度自适应 */
    override fun onStart() {
        super.onStart()
        window.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    override fun onDestroy() {
        app.printerManager.setStateCallback(null)
        super.onDestroy()
    }

    private fun refreshUi(
        state: BluetoothPrinterManager.State,
        device: BluetoothPrinterManager.DeviceInfo?,
        error: String
    ) {
        binding.tvPrinterStatus.text = when (state) {
            BluetoothPrinterManager.State.DISCONNECTED -> "状态: 未连接"
            BluetoothPrinterManager.State.SCANNING -> "状态: 正在扫描..."
            BluetoothPrinterManager.State.CONNECTING -> "状态: 正在连接..."
            BluetoothPrinterManager.State.CONNECTED -> "状态: 已连接"
            BluetoothPrinterManager.State.ERROR -> "状态: 错误 - ${error.ifBlank { "未知错误" }}"
        }
        binding.tvPrinterDevice.text = when {
            device != null && state == BluetoothPrinterManager.State.CONNECTED ->
                "设备: ${device.name} (${device.address})"
            state == BluetoothPrinterManager.State.SCANNING -> "正在搜索附近的蓝牙设备..."
            else -> "设备: 无"
        }
    }

    private fun requestPermissionAndScan() {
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
            startScan()
        } else {
            bluetoothPermissionLauncher.launch(needed)
        }
    }

    private fun startScan() {
        if (!app.printerManager.isBluetoothEnabled()) {
            Ui.error(binding.root, "请先开启手机蓝牙")
            return
        }
        binding.tvPrinterStatus.text = "状态: 正在扫描..."
        app.printerManager.scanDevices { devices ->
            if (devices.isEmpty()) {
                Ui.info(this, "未发现已配对设备，请先在系统设置中配对打印机")
            }
            adapter.submit(devices)
        }
    }

    private fun connectPrinter(device: BluetoothPrinterManager.DeviceInfo) {
        binding.tvPrinterStatus.text = "状态: 正在连接 ${device.name}..."
        app.printerManager.connect(device) { success, msg ->
            if (success) {
                Ui.ok(binding.root, "已连接: ${device.name}")
                returnToCaller()
                finish()
            } else {
                Ui.error(binding.root, "连接失败: $msg")
                adapter.submit(emptyList())
            }
        }
    }

    /** 从订单详情进入时回传 orderId/showCost，调用方据此重开订单详情 */
    private fun returnToCaller() {
        val orderId = intent.getStringExtra(EXTRA_ORDER_ID) ?: return
        val result = android.content.Intent()
        result.putExtra(EXTRA_ORDER_ID, orderId)
        result.putExtra(EXTRA_SHOW_COST, intent.getBooleanExtra(EXTRA_SHOW_COST, false))
        setResult(RESULT_OK, result)
    }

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
