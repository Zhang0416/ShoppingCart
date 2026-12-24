package com.business.shopcart.printer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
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

/**
 * 蓝牙打印机管理器。
 * 连接策略对齐 Python AndroidBackend：insecure SPP UUID → secure SPP UUID
 * → insecure channel 1-2 → secure channel 1-2 → DUAL 回退 BLE L2CAP。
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

    var connectedDevice: DeviceInfo? = null
        private set

    @Volatile
    var lastError: String = ""
        private set

    private var stateCallback: ((State, DeviceInfo?, String) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val adapter: BluetoothAdapter? get() = BluetoothAdapter.getDefaultAdapter()

    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private var socket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null

    companion object {
        private val BLE_L2CAP_PSMS = intArrayOf(0x80, 0x81, 0x82, 0x83)
    }

    fun setStateCallback(cb: ((State, DeviceInfo?, String) -> Unit)?) {
        stateCallback = cb
    }

    private fun setState(newState: State, device: DeviceInfo? = null, error: String = "") {
        state = newState
        if (device != null) connectedDevice = device
        if (error.isNotBlank()) lastError = error
        stateCallback?.invoke(newState, connectedDevice, error)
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

        setState(State.CONNECTING, device)

        scope.launch(Dispatchers.IO) {
            val (success, errorMsg) = doConnect(device)
            withContext(Dispatchers.Main) {
                if (success) {
                    setState(State.CONNECTED, device)
                    onResult?.invoke(true, "")
                } else {
                    setState(State.ERROR, device, errorMsg)
                    onResult?.invoke(false, errorMsg)
                }
            }
        }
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

        // 纯 BLE 设备
        if (devType == BluetoothDevice.DEVICE_TYPE_LE) {
            val bleOk = connectBleL2cap(remoteDevice)
            if (bleOk) {
                return true to ""
            }
            return false to "该 BLE 打印机无法连接（L2CAP 失败）"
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

        // DUAL 设备回退 BLE L2CAP
        if (devType == BluetoothDevice.DEVICE_TYPE_DUAL) {
            val bleOk = connectBleL2cap(remoteDevice)
            if (bleOk) return true to ""
            return false to "经典蓝牙与 BLE 均连接失败，请确认打印机已开启并在范围内"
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
    }

    // ===== 打印 =====

    fun printOrder(order: OrderEntity, items: List<OrderItemEntity>): Pair<Boolean, String> {
        if (!isConnected()) {
            return false to "蓝牙打印机未连接"
        }
        return try {
            val data = EscPosGenerator.generateOrderReceipt(order, items)
            val stream = outputStream ?: return false to "蓝牙未连接"
            // 分块写入，对齐 Python _send_classic
            val chunkSize = 1024
            var offset = 0
            while (offset < data.size) {
                val end = minOf(offset + chunkSize, data.size)
                stream.write(data, offset, end - offset)
                stream.flush()
                offset = end
            }
            true to ""
        } catch (e: Exception) {
            disconnectInternal()
            setState(State.DISCONNECTED)
            false to "发送失败: ${e.message}"
        }
    }

    fun isConnected(): Boolean = state == State.CONNECTED && socket?.isConnected == true

    fun getConnectedDeviceName(): String = connectedDevice?.name ?: ""
}
