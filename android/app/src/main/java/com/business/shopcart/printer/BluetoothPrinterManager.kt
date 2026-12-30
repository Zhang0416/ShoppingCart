package com.business.shopcart.printer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.business.shopcart.data.entity.OrderEntity
import com.business.shopcart.data.entity.OrderItemEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 蓝牙打印机管理器。
 * 连接策略对齐 Python AndroidBackend，并为纯 BLE 打印机补充官方 GATT 写特征通道：
 * 经典蓝牙 insecure/secure SPP UUID → 反射 channel 1-2 → BLE GATT（写特征）→ BLE L2CAP 回退。
 */
class BluetoothPrinterManager(private val context: Context) {

    enum class State { DISCONNECTED, SCANNING, CONNECTING, CONNECTED, ERROR }

    data class DeviceInfo(
        val name: String,
        val address: String,
        val paired: Boolean = false,
        val type: String = "UNKNOWN"
    )

    @Volatile
    var state: State = State.DISCONNECTED
        private set

    @Volatile
    private var connecting = false

    var connectedDevice: DeviceInfo? = null
        private set

    @Volatile
    var lastError: String = ""
        private set

    private var stateCallback: ((State, DeviceInfo?, String) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val adapter: BluetoothAdapter? get() = BluetoothAdapter.getDefaultAdapter()

    /** 与 Prefs 共用同一 SharedPreferences 文件，避免依赖注入时序问题 */
    private val sp: SharedPreferences =
        context.getSharedPreferences("shopcart_prefs", Context.MODE_PRIVATE)

    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private var socket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null

    // ===== BLE GATT =====
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var dataChar: BluetoothGattCharacteristic? = null  // 数据通道：MXW 系=ae03，其余（MX11 等）=ae01（对齐喵学王 getGattService 分流）
    private var notifyChar: BluetoothGattCharacteristic? = null
    @Volatile private var gattConnected = false
    @Volatile private var mtu = 23
    @Volatile private var gattConnectOk = false
    private var gattConnectLatch: CountDownLatch? = null
    private var writeLatch: CountDownLatch? = null
    private var mtuLatch: CountDownLatch? = null
    @Volatile private var writeSuccess = false

    companion object {
        private const val TAG = "PrinterMgr"
        private val BLE_L2CAP_PSMS = intArrayOf(0x80, 0x81, 0x82, 0x83)
        /** 常见 BLE 打印机写入服务：喵学王/错题机 AE30、国产 FFE0 模块、Nordic UART 等 */
        private val BLE_WRITE_SERVICE_UUIDS = listOf(
            "0000ae30-0000-1000-8000-00805f9b34fb",
            "0000ae3a-0000-1000-8000-00805f9b34fb",
            "0000ffe0-0000-1000-8000-00805f9b34fb",
            "0000ffe5-0000-1000-8000-00805f9b34fb",
            "0000fff0-0000-1000-8000-00805f9b34fb",
            "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
        )
        /** 标准 GAP/GATT 服务虽可能可写（如设备名 2a00），但绝不能作为打印通道 */
        private val BLE_SKIP_SERVICE_UUIDS = setOf(
            "00001800-0000-1000-8000-00805f9b34fb",
            "00001801-0000-1000-8000-00805f9b34fb"
        )
        private val SERVICE_AE30: UUID = UUID.fromString("0000ae30-0000-1000-8000-00805f9b34fb")
        private val NOTIFY_AE02: UUID = UUID.fromString("0000ae02-0000-1000-8000-00805f9b34fb")
        private val CCC_DESCRIPTOR: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        // 喵学王 V5G 握手/查询帧（9 字节定值，与 APP print_hex 硬编码串逐字节一致，CRC8([0x00])=0x00）
        private val V5G_HANDSHAKE_A8 = byteArrayOf(0x51, 0x78, 0xA8.toByte(), 0x00, 0x01, 0x00, 0x00, 0x00, 0xFF.toByte())
        private val V5G_QUERY_A3 = byteArrayOf(0x51, 0x78, 0xA3.toByte(), 0x00, 0x01, 0x00, 0x00, 0x00, 0xFF.toByte())
        /** 喵学王协议：5178 帧头；ae02 回传应答帧。数据帧由 BitmapReceiptGenerator 按 V5G 协议封装 */
    }

    fun setStateCallback(cb: ((State, DeviceInfo?, String) -> Unit)?) {
        stateCallback = cb
    }

    private fun setState(newState: State, device: DeviceInfo? = null, error: String = "") {
        state = newState
        if (device != null) connectedDevice = device
        if (error.isNotBlank()) lastError = error
        // 回调统一切主线程：GATT 回调跑在 binder 线程
        mainHandler.post { stateCallback?.invoke(newState, connectedDevice, error) }
    }

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    // ===== 权限 =====

    private fun hasScanPermission(): Boolean {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_SCAN) ==
                        PackageManager.PERMISSION_GRANTED &&
                        ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) ==
                        PackageManager.PERMISSION_GRANTED
            }
            else -> {
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                        PackageManager.PERMISSION_GRANTED
            }
        }
    }

    private fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) ==
                    PackageManager.PERMISSION_GRANTED
        } else true
    }

    // ===== 扫描 =====

    @SuppressLint("MissingPermission")
    fun scanDevices(onFound: (List<DeviceInfo>) -> Unit) {
        if (!hasScanPermission()) {
            setState(State.ERROR, error = "缺少蓝牙扫描权限")
            onFound(emptyList())
            return
        }
        if (!isBluetoothEnabled()) {
            setState(State.ERROR, error = "蓝牙未启用")
            onFound(emptyList())
            return
        }

        setState(State.SCANNING)

        scope.launch(Dispatchers.IO) {
            val devices = mutableListOf<DeviceInfo>()
            try {
                val bonded = adapter?.bondedDevices
                bonded?.forEach { device ->
                    try {
                        val typeStr = when (device.type) {
                            BluetoothDevice.DEVICE_TYPE_CLASSIC -> "CLASSIC"
                            BluetoothDevice.DEVICE_TYPE_LE -> "LE"
                            BluetoothDevice.DEVICE_TYPE_DUAL -> "DUAL"
                            else -> "UNKNOWN"
                        }
                        devices.add(
                            DeviceInfo(
                                name = device.name ?: "Unknown",
                                address = device.address ?: "",
                                paired = true,
                                type = typeStr
                            )
                        )
                    } catch (e: Exception) {
                        // 单个设备读取失败不中断
                    }
                }
            } catch (e: Exception) {
                // getBondedDevices 失败
            }

            withContext(Dispatchers.Main) {
                setState(if (isConnected()) State.CONNECTED else State.DISCONNECTED)
                onFound(devices)
            }
        }
    }

    // ===== 连接 =====

    @SuppressLint("MissingPermission")
    fun connect(device: DeviceInfo, onResult: ((Boolean, String) -> Unit)? = null) {
        if (connecting) {
            onResult?.invoke(false, "正在连接中，请稍候")
            return
        }
        if (!hasConnectPermission()) {
            setState(State.ERROR, device, "缺少蓝牙连接权限")
            onResult?.invoke(false, "缺少蓝牙连接权限")
            return
        }
        if (!isBluetoothEnabled()) {
            setState(State.ERROR, device, "蓝牙未启用")
            onResult?.invoke(false, "蓝牙未启用")
            return
        }

        connecting = true
        setState(State.CONNECTING, device)
        scope.launch(Dispatchers.IO) {
            val (success, errorMsg) = doConnect(device)
            connecting = false
            withContext(Dispatchers.Main) {
                if (success) {
                    // 记住上次连接成功的设备，下次启动 APP 自动重连
                    sp.edit()
                        .putString("last_printer_address", device.address)
                        .putString("last_printer_name", device.name)
                        .apply()
                    setState(State.CONNECTED, device)
                    onResult?.invoke(true, "")
                } else {
                    setState(State.ERROR, device, errorMsg)
                    onResult?.invoke(false, errorMsg)
                }
            }
        }
    }

    /** APP 启动时调用：上次连接成功且蓝牙可用则静默自动重连，失败不打扰用户 */
    @SuppressLint("MissingPermission")
    fun autoConnect() {
        if (isConnected() || connecting) return
        val addr = sp.getString("last_printer_address", "") ?: return
        if (addr.isBlank()) return
        if (!hasConnectPermission() || !isBluetoothEnabled()) return
        val name = sp.getString("last_printer_name", "") ?: ""
        Log.i(TAG, "自动重连上次打印机: $name ($addr)")
        connect(DeviceInfo(name = name, address = addr))
    }

    @SuppressLint("MissingPermission")
    private fun doConnect(device: DeviceInfo): Pair<Boolean, String> {
        disconnectInternal()

        val remoteDevice: BluetoothDevice = try {
            adapter?.getRemoteDevice(device.address) ?: return false to "无法获取蓝牙设备"
        } catch (e: Exception) {
            return false to "设备地址无效: ${e.message}"
        }

        if (adapter?.isDiscovering == true) {
            adapter?.cancelDiscovery()
        }

        val devType = remoteDevice.type
        Log.i(TAG, "连接 ${device.name} (${device.address}) 类型=$devType (1=CLASSIC 2=LE 3=DUAL)")

        // 纯 BLE 设备：主流 BLE 打印机走 GATT 写特征，仅少数模块支持 L2CAP socket
        if (devType == BluetoothDevice.DEVICE_TYPE_LE) {
            val (gattOk, gattErr) = connectGattSync(remoteDevice)
            if (gattOk) {
                Log.i(TAG, "BLE GATT 连接成功，写入特征=${writeChar?.uuid}")
                return true to ""
            }
            Log.w(TAG, "BLE GATT 失败: $gattErr")
            val bleOk = connectBleL2cap(remoteDevice)
            if (bleOk) {
                return true to ""
            }
            return false to "该 BLE 打印机无法连接（GATT 与 L2CAP 均失败，请确认打印机已开机）"
        }

        // 经典蓝牙：4 策略回退
        var sock: BluetoothSocket? = null

        // 策略 1: insecure SPP UUID
        if (sock == null) {
            sock = tryConnectSocket {
                remoteDevice.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
            }
        }

        // 策略 2: secure SPP UUID
        if (sock == null) {
            sock = tryConnectSocket {
                remoteDevice.createRfcommSocketToServiceRecord(SPP_UUID)
            }
        }

        // 策略 3: insecure RFCOMM channel 1-2
        if (sock == null) {
            for (ch in 1..2) {
                sock = tryConnectSocket {
                    createRfcommSocketHidden(remoteDevice, ch, insecure = true)
                }
                if (sock != null) break
            }
        }

        // 策略 4: secure RFCOMM channel 1-2
        if (sock == null) {
            for (ch in 1..2) {
                sock = tryConnectSocket {
                    createRfcommSocketHidden(remoteDevice, ch, insecure = false)
                }
                if (sock != null) break
            }
        }

        if (sock != null) {
            socket = sock
            outputStream = sock.outputStream
            return true to ""
        }

        // DUAL 设备回退：先 BLE GATT，再 L2CAP
        if (devType == BluetoothDevice.DEVICE_TYPE_DUAL) {
            val (gattOk, _) = connectGattSync(remoteDevice)
            if (gattOk) return true to ""
            val bleOk = connectBleL2cap(remoteDevice)
            if (bleOk) return true to ""
            return false to "经典蓝牙、BLE GATT 与 L2CAP 均连接失败，请确认打印机已开启并在范围内"
        }

        return false to "所有经典蓝牙连接方式均失败，请确认打印机已开启并在范围内"
    }

    private fun tryConnectSocket(create: () -> BluetoothSocket): BluetoothSocket? {
        var sock: BluetoothSocket? = null
        try {
            sock = create()
            sock.connect()
            return sock
        } catch (e: Exception) {
            try {
                sock?.close()
            } catch (closeEx: Exception) {
                // ignore
            }
            return null
        }
    }

    /** createInsecureRfcommSocket/createRfcommSocket(Int) 是 @hide API，需反射调用 */
    private fun createRfcommSocketHidden(device: BluetoothDevice, channel: Int, insecure: Boolean): BluetoothSocket {
        val methodName = if (insecure) "createInsecureRfcommSocket" else "createRfcommSocket"
        val method = device.javaClass.getMethod(methodName, Int::class.javaPrimitiveType)
        return method.invoke(device, channel) as BluetoothSocket
    }

    /** createInsecureL2capSocket(Int) 是 @hide API（API 29+），需反射调用 */
    private fun createL2capSocketHidden(device: BluetoothDevice, psm: Int): BluetoothSocket {
        val method = device.javaClass.getMethod("createInsecureL2capSocket", Int::class.javaPrimitiveType)
        return method.invoke(device, psm) as BluetoothSocket
    }

    @SuppressLint("MissingPermission")
    private fun connectBleL2cap(device: BluetoothDevice): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        for (psm in BLE_L2CAP_PSMS) {
            var sock: BluetoothSocket? = null
            try {
                sock = createL2capSocketHidden(device, psm)
                sock.connect()
                socket = sock
                outputStream = sock.outputStream
                return true
            } catch (e: Exception) {
                try {
                    sock?.close()
                } catch (closeEx: Exception) {
                    // ignore
                }
            }
        }
        return false
    }

    // ===== BLE GATT =====

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                gattConnected = true
                // 系统会缓存旧服务列表，导致新设备发现不到服务，先刷新缓存再发现
                refreshDeviceCache(g)
                Thread.sleep(300)
                if (!g.discoverServices()) {
                    gattConnectOk = false
                    gattConnectLatch?.countDown()
                }
            } else {
                gattConnected = false
                gattConnectOk = false
                Log.w(TAG, "GATT 连接断开 status=$status")
                if (state == State.CONNECTED) setState(State.DISCONNECTED)
                gattConnectLatch?.countDown()
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) this@BluetoothPrinterManager.mtu = mtu
            Log.i(TAG, "BLE MTU=$mtu status=$status")
            mtuLatch?.countDown()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                dumpServices(g)
                pickWriteChar(g)
                gattConnectOk = writeChar != null
            } else {
                gattConnectOk = false
                Log.w(TAG, "GATT 服务发现失败 status=$status")
            }
            gattConnectLatch?.countDown()
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            Log.i(TAG, "CCC 描述符写入完成 status=$status")
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            writeSuccess = status == BluetoothGatt.GATT_SUCCESS
            writeLatch?.countDown()
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            val data = characteristic.value ?: return
            val hex = data.joinToString("") { "%02x".format(it) }
            Log.i(TAG, "BLE notify: $hex")
        }
    }

    /** 订阅 ae02 通知并写 CCC 描述符：打印机的流控/应答帧从这里回来 */
    @SuppressLint("MissingPermission")
    private fun enablePrinterNotify(g: BluetoothGatt) {
        try {
            val svc = g.getService(SERVICE_AE30) ?: return
            val ch = svc.getCharacteristic(NOTIFY_AE02) ?: return
            g.setCharacteristicNotification(ch, true)
            val dsc = ch.getDescriptor(CCC_DESCRIPTOR)
            if (dsc != null) {
                dsc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(dsc)
            }
            notifyChar = ch
            Log.i(TAG, "已订阅打印机通知 ae02")
        } catch (e: Exception) {
            Log.w(TAG, "订阅打印机通知失败: ${e.message}")
        }
    }

    /** 诊断用：列出设备全部服务与特征，便于为新型号打印机补充 UUID 白名单 */
    private fun dumpServices(g: BluetoothGatt) {
        val svcs = g.services
        if (svcs.isEmpty()) {
            Log.w(TAG, "GATT 服务列表为空，疑似系统服务缓存未刷新")
        }
        for (svc in svcs) {
            for (ch in svc.characteristics) {
                Log.i(TAG, "svc=${svc.uuid} char=${ch.uuid} props=${ch.properties}")
            }
        }
    }

    /** BluetoothGatt.refresh() 是 @hide API：清空系统侧服务缓存，解决发现结果为空/过期的问题 */
    private fun refreshDeviceCache(g: BluetoothGatt): Boolean {
        return try {
            val ok = g.javaClass.getMethod("refresh").invoke(g) as Boolean
            Log.i(TAG, "GATT 服务缓存刷新=$ok")
            ok
        } catch (e: Exception) {
            Log.w(TAG, "GATT 服务缓存刷新失败: ${e.message}")
            false
        }
    }

    /** 优先在常见打印服务 UUID 中找可写特征；喵学王 ae30 服务 ae01=控制通道、ae03=数据通道（dex 证据） */
    private fun pickWriteChar(g: BluetoothGatt) {
        fun writable(ch: BluetoothGattCharacteristic): Boolean =
            ch.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0

        fun skippable(svc: BluetoothGattService): Boolean =
            svc.uuid.toString().lowercase() in BLE_SKIP_SERVICE_UUIDS

        dataChar = null
        for (uuidStr in BLE_WRITE_SERVICE_UUIDS) {
            val svc: BluetoothGattService = g.getService(UUID.fromString(uuidStr)) ?: continue
            // ae30 服务（对齐喵学王 ytbBleFastV2Module.getGattService 字节码）：
            //   MXW 前缀设备 → ae01=控制(ForCmd)、ae03=数据(charactristicWriteWithNotResponse)
            //   其他（MX11 等）→ 走通用分支：ForCmd 保持 null，命令与数据都用第一个
            //   WRITE_NO_RESPONSE 特征（实为 ae01）。数据写 ae03 会被这类固件静默丢弃。
            //   ae02 → 通知
            if (uuidStr == "0000ae30-0000-1000-8000-00805f9b34fb") {
                val devName = try { g.device?.name ?: "" } catch (e: Exception) { "" }
                if (devName.uppercase().startsWith("MXW")) {
                    val ctrl = svc.characteristics.firstOrNull { it.uuid.toString().lowercase().startsWith("0000ae01") }
                    val data = svc.characteristics.firstOrNull { it.uuid.toString().lowercase().startsWith("0000ae03") }
                    if (ctrl != null && data != null) {
                        writeChar = ctrl
                        dataChar = data
                        return
                    }
                }
                val noResp = svc.characteristics.firstOrNull {
                    it.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
                }
                if (noResp != null) {
                    writeChar = noResp
                    dataChar = noResp
                    return
                }
            } else {
                val ch = svc.characteristics.firstOrNull { writable(it) }
                if (ch != null) {
                    writeChar = ch
                    dataChar = ch
                    return
                }
            }
        }
        for (svc in g.services) {
            if (skippable(svc)) continue
            val ch = svc.characteristics.firstOrNull { writable(it) }
            if (ch != null) {
                writeChar = ch
                dataChar = ch
                return
            }
        }
        writeChar = null
    }

    /** GATT 是异步回调，用闩锁把连接+服务发现同步化；status 133 堆栈繁忙时 close 后重试一次 */
    @SuppressLint("MissingPermission")
    private fun connectGattSync(device: BluetoothDevice): Pair<Boolean, String> {
        repeat(2) { attempt ->
            gattConnected = false
            gattConnectOk = false
            writeChar = null
            mtu = 23
            val latch = CountDownLatch(1)
            gattConnectLatch = latch
            gatt = device.connectGatt(context, false, gattCallback)
            if (gatt == null) {
                gattConnectLatch = null
                return false to "无法创建 GATT 连接"
            }
            latch.await(15, TimeUnit.SECONDS)
            gattConnectLatch = null
            if (gattConnectOk && writeChar != null) {
                // 喵学王 APP 在连接后先调 setMtu(503) 再订阅通知。必须先协商 MTU：
                // 与写 CCC 描述符并发会把 MTU 协商冲掉，退回默认 23（chunk=20B，NO_RESPONSE 大量丢包导致打印失败）
                val mtuWait = CountDownLatch(1)
                mtuLatch = mtuWait
                val ok = gatt?.requestMtu(503) == true
                Log.i(TAG, "requestMtu(503) 已调用 return=$ok")
                mtuWait.await(2, TimeUnit.SECONDS)
                mtuLatch = null
                Log.i(TAG, "MTU 协商结束 mtu=$mtu")
                enablePrinterNotify(gatt ?: return false to "GATT 句柄异常")
                // 喵学王 V5G 握手：连接+订阅后发 A8 唤醒打印机，否则固件静默丢弃 ae03 数据（连流控 notify 都没有）
                sendHandshake(V5G_HANDSHAKE_A8, "A8")
                Thread.sleep(300)
                return true to ""
            }
            Log.w(TAG, "GATT 尝试 ${attempt + 1} 失败 connected=$gattConnected")
            try {
                gatt?.disconnect()
            } catch (e: Exception) {
            }
            try {
                gatt?.close()
            } catch (e: Exception) {
            }
            gatt = null
            if (attempt == 0) Thread.sleep(800)
        }
        return false to "未发现可写的打印服务，请确认是支持 BLE 打印的固件"
    }

    // ===== 断开 =====

    fun disconnect() {
        disconnectInternal()
        connectedDevice = null
        setState(State.DISCONNECTED)
    }

    private fun disconnectInternal() {
        try {
            outputStream?.close()
        } catch (e: Exception) {
            // ignore
        }
        outputStream = null
        try {
            socket?.close()
        } catch (e: Exception) {
            // ignore
        }
        socket = null
        if (gatt != null) {
            try {
                gatt?.disconnect()
            } catch (e: Exception) {
            }
            try {
                gatt?.close()
            } catch (e: Exception) {
            }
            gatt = null
        }
        writeChar = null
        gattConnected = false
    }

    // ===== 打印 =====

    /**
     * 必须在 IO 线程调用：发现断连会先自动重连（BLE 闲置易被对端断开），再发送打印数据。
     * copies 为份数（逐份顺序发送），energy 为 V5G AF 能量值（浓度），默认 12000。
     */
    fun printOrder(
        order: OrderEntity,
        items: List<OrderItemEntity>,
        copies: Int = 1,
        energy: Int = BitmapReceiptGenerator.DEFAULT_ENERGY
    ): Pair<Boolean, String> {
        if (!isConnected()) {
            val dev = connectedDevice
                ?: return false to "蓝牙打印机未连接，请先在个人中心连接打印机"
            Log.i(TAG, "打印时发现断连，自动重连 ${dev.name}")
            val (ok, err) = doConnect(dev)
            if (!ok) {
                setState(State.ERROR, dev, err)
                return false to "打印机已断连，重连失败: $err"
            }
            setState(State.CONNECTED, dev)
        }
        return try {
            repeat(copies.coerceAtLeast(1)) { i ->
                val data = BitmapReceiptGenerator.generateOrderReceipt(order, items, energy)
                Log.i(TAG, "发送打印数据 ${data.size} 字节 (第 ${i + 1}/$copies 份, energy=$energy)")
                val ok: Boolean
                val err: String
                if (gatt != null && writeChar != null) {
                    // 喵学王打印前先查一次设备状态（对齐 case 11 的 A3），再发数据
                    sendHandshake(V5G_QUERY_A3, "A3")
                    val r = writeBle(data)
                    ok = r.first
                    err = r.second
                } else {
                    val r = writeClassic(data)
                    ok = r.first
                    err = r.second
                }
                if (!ok) return false to err
            }
            true to ""
        } catch (e: Exception) {
            disconnectInternal()
            setState(State.DISCONNECTED)
            false to "发送失败: ${e.message}"
        }
    }

    /** 经典蓝牙分块写入，对齐 Python _send_classic */
    private fun writeClassic(data: ByteArray): Pair<Boolean, String> {
        val stream = outputStream ?: return false to "蓝牙未连接"
        val chunkSize = 1024
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + chunkSize, data.size)
            stream.write(data, offset, end - offset)
            stream.flush()
            offset = end
        }
        return true to ""
    }

    /** 喵学王系 BLE 打印：写入被拒时重连重试一轮 */
    private fun writeBle(data: ByteArray): Pair<Boolean, String> {
        val r = writeBleOnce(data)
        if (r.first) return r
        val dev = connectedDevice ?: return r
        Log.i(TAG, "写入被拒（${r.second}），重建连接重试")
        disconnectInternal()
        val (ok, err) = doConnect(dev)
        if (!ok) return false to "打印机断连，重连失败: $err"
        setState(State.CONNECTED, dev)
        return writeBleOnce(data)
    }

    /** 喵学王系 BLE 打印：数据已含 A4/A6/AF/BE/BD/A2/A1/A3 完整 5178 命令帧（见 BitmapReceiptGenerator），直接分包发送 */
    private fun writeBleOnce(data: ByteArray): Pair<Boolean, String> {
        val g = gatt ?: return false to "BLE 未连接"
        val dch = dataChar ?: writeChar ?: return false to "未找到打印机的写入特征"
        dch.writeType = if (dch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        val chunkSize = (mtu - 3).coerceIn(20, 512)
        var offset = 0
        var chunkIndex = 0
        val t0 = System.currentTimeMillis()
        while (offset < data.size) {
            val end = minOf(offset + chunkSize, data.size)
            val chunk = data.copyOfRange(offset, end)
            if (!writeRaw(g, dch, chunk)) return false to "数据发送中断(offset=$offset)"
            offset = end
            chunkIndex++
            // 对齐喵学王 FlowWrite 节奏：每片写完等 30ms 再发下一片，防打印机缓冲溢出
            Thread.sleep(30)
            if (chunkIndex % 100 == 0 || offset == data.size) {
                Log.i(TAG, "分片 $chunkIndex 已发 offset=$offset/${data.size} 耗时=${System.currentTimeMillis() - t0}ms")
            }
        }
        Log.i(TAG, "数据发送完成，共 $chunkIndex 片，耗时 ${System.currentTimeMillis() - t0}ms")
        return true to ""
    }

    /** 喵学王 V5G 握手/查询帧写控制通道 ae01（等价 print_hex 的 is_command=true 路径） */
    private fun sendHandshake(frame: ByteArray, desc: String): Boolean {
        val g = gatt ?: return false
        val ctrl = writeChar ?: return false
        val ok = writeRaw(g, ctrl, frame)
        Log.i(TAG, "握手帧 $desc 写入=${if (ok) "OK" else "失败"}")
        return ok
    }

    /** 写一块数据：所有写入都等 onCharacteristicWrite 回调串行——NO_RESPONSE 特征在栈层同样只允许一个在途写入，连发会返回 false */
    private fun writeRaw(g: BluetoothGatt, ch: BluetoothGattCharacteristic, chunk: ByteArray): Boolean {
        repeat(3) { attempt ->
            writeSuccess = false
            val latch = CountDownLatch(1)
            writeLatch = latch
            ch.value = chunk
            val queued = g.writeCharacteristic(ch)
            if (!queued) {
                writeLatch = null
                Log.w(TAG, "writeCharacteristic 入队失败(尝试${attempt + 1}) gattConnected=$gattConnected props=${ch.properties}")
                Thread.sleep(120)
                return@repeat
            }
            val done = latch.await(3, TimeUnit.SECONDS)
            writeLatch = null
            if (done && writeSuccess) return true
            Log.w(TAG, "写入超时/失败 done=$done success=$writeSuccess(尝试${attempt + 1}) hex=${chunk.toHexString()}")
            Thread.sleep(120)
        }
        return false
    }

    private fun ByteArray.toHexString(): String =
        take(16).joinToString("") { "%02x".format(it) } + if (size > 16) "..." else ""

    fun isConnected(): Boolean =
        (socket?.isConnected == true) || (gatt != null && gattConnected)
}
