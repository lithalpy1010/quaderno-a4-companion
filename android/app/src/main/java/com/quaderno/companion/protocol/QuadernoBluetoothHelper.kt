package com.quaderno.companion.protocol

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class BluetoothQuadernoDevice(
    val name: String,
    val address: String,
    val isBonded: Boolean,
    val isLikelyQuaderno: Boolean
)

/**
 * Helper for discovering, pairing, and inspecting Fujitsu Quaderno / DPT devices over Bluetooth.
 * Works cleanly on Android 8–15 with proper Android 12+ runtime permission checks.
 */
object QuadernoBluetoothHelper {
    fun requiredPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN
            )
        }
    }

    fun hasPermissions(context: Context): Boolean {
        return requiredPermissions().all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun getAdapter(context: Context): BluetoothAdapter? {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return mgr?.adapter
    }

    fun isBluetoothEnabled(context: Context): Boolean =
        runCatching { getAdapter(context)?.isEnabled == true }.getOrDefault(false)

    private fun isQuadernoName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val upper = name.uppercase()
        return upper.contains("QUADERNO") || upper.contains("FMVDP") || upper.contains("DPT-")
    }

    @SuppressLint("MissingPermission")
    fun getPairedDevices(context: Context): List<BluetoothQuadernoDevice> {
        if (!hasPermissions(context)) return emptyList()
        val adapter = getAdapter(context) ?: return emptyList()
        return runCatching {
            adapter.bondedDevices.orEmpty().map { dev ->
                val name = dev.name ?: "未知藍牙裝置"
                BluetoothQuadernoDevice(
                    name = name,
                    address = dev.address ?: "",
                    isBonded = true,
                    isLikelyQuaderno = isQuadernoName(name)
                )
            }.sortedWith(compareByDescending<BluetoothQuadernoDevice> { it.isLikelyQuaderno }.thenBy { it.name })
        }.getOrDefault(emptyList())
    }

    /**
     * Perform a short Bluetooth discovery scan (default 4.5s) and merge with already-bonded devices.
     */
    @SuppressLint("MissingPermission")
    suspend fun scanDevices(context: Context, durationMs: Long = 4500L): List<BluetoothQuadernoDevice> =
        withContext(Dispatchers.IO) {
            if (!hasPermissions(context)) return@withContext emptyList()
            val adapter = getAdapter(context) ?: return@withContext emptyList()
            if (!adapter.isEnabled) return@withContext emptyList()

            val found = LinkedHashMap<String, BluetoothQuadernoDevice>()
            getPairedDevices(context).forEach { found[it.address] = it }

            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent?.action == BluetoothDevice.ACTION_FOUND) {
                        val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                        if (dev != null && !dev.address.isNullOrBlank()) {
                            val name = runCatching { dev.name }.getOrNull().orEmpty().ifBlank { dev.address }
                            found[dev.address] = BluetoothQuadernoDevice(
                                name = name,
                                address = dev.address,
                                isBonded = runCatching { dev.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false),
                                isLikelyQuaderno = isQuadernoName(name)
                            )
                        }
                    }
                }
            }

            val filter = IntentFilter(BluetoothDevice.ACTION_FOUND)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            try {
                runCatching {
                    if (adapter.isDiscovering) adapter.cancelDiscovery()
                    adapter.startDiscovery()
                }
                delay(durationMs)
            } finally {
                runCatching { adapter.cancelDiscovery() }
                runCatching { context.unregisterReceiver(receiver) }
            }

            found.values.sortedWith(
                compareByDescending<BluetoothQuadernoDevice> { it.isLikelyQuaderno }
                    .thenByDescending { it.isBonded }
                    .thenBy { it.name }
            )
        }

    /**
     * Initiate OS Bluetooth pairing (bonding) with a selected device MAC address.
     */
    @SuppressLint("MissingPermission")
    fun pairDevice(context: Context, address: String): Boolean {
        if (!hasPermissions(context)) return false
        val adapter = getAdapter(context) ?: return false
        return runCatching {
            val device = adapter.getRemoteDevice(address)
            if (device.bondState == BluetoothDevice.BOND_BONDED) {
                true
            } else {
                device.createBond()
            }
        }.getOrDefault(false)
    }
}
