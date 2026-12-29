package com.atom.zepilot.transport

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.atom.zepilot.model.FoundDevice
import com.atom.zepilot.model.LinkException
import com.atom.zepilot.model.LinkProblem
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

/** Whether this phone can look for Bluetooth LE adapters now. */
enum class BluetoothAvailability {
    READY,
    MISSING,
    OFF,

    /** The permission is not granted. */
    DENIED,

    /** Android 11 and older find no device while the location is off. */
    LOCATION_OFF,
}

/** The phone's Bluetooth: its state, and the devices around. */
@SuppressLint("MissingPermission") // Every use checks [availability] first, or handles the refusal.
class BluetoothRadio(private val context: Context) {
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val location: LocationManager? = context.getSystemService(LocationManager::class.java)
    private val mutableAvailability = MutableStateFlow(currentAvailability())

    val availability: StateFlow<BluetoothAvailability> = mutableAvailability.asStateFlow()

    /** Devices already heard: they can be connected to without looking for them again. */
    private val devices = ConcurrentHashMap<String, BluetoothDevice>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    init {
        val changes = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** No longer follows the state of the phone. */
    fun close() = context.unregisterReceiver(receiver)

    /** A permission changes without any signal: call it when the app comes back on screen. */
    fun refresh() {
        mutableAvailability.value = currentAvailability()
    }

    private fun currentAvailability(): BluetoothAvailability = when {
        adapter == null || !context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) ->
            BluetoothAvailability.MISSING
        PERMISSIONS.any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED } ->
            BluetoothAvailability.DENIED
        !adapter.isEnabled -> BluetoothAvailability.OFF
        NEEDS_LOCATION && location?.isLocationEnabled == false -> BluetoothAvailability.LOCATION_OFF
        else -> BluetoothAvailability.READY
    }

    /** Devices as they are heard, again at each announcement. Scans only while it is collected. */
    fun scan(): Flow<FoundDevice> = scan(emptyList())

    private fun scan(filters: List<ScanFilter>): Flow<FoundDevice> = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner ?: throw IOException("Bluetooth is off")
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                devices[result.device.address] = result.device
                val name = result.scanRecord?.deviceName ?: nameOf(result.device)
                trySend(FoundDevice(result.device.address, name?.trim()?.ifEmpty { null }, result.rssi))
            }

            override fun onScanFailed(errorCode: Int) {
                close(IOException("The Bluetooth scan failed ($errorCode)"))
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(filters, settings, callback)
        } catch (error: IllegalStateException) {
            throw IOException("Bluetooth was just turned off", error)
        }
        awaitClose {
            try {
                scanner.stopScan(callback)
            } catch (_: IllegalStateException) {
                // Bluetooth was turned off meanwhile, which ended the scan.
            } catch (_: SecurityException) {
                // So did taking the permission back.
            }
        }
    }

    private fun nameOf(device: BluetoothDevice): String? = try {
        device.name
    } catch (_: SecurityException) {
        null
    }

    /** Throws [LinkException] with what the owner can do about it. */
    fun requireReady() {
        refresh()
        val problem = when (availability.value) {
            BluetoothAvailability.READY -> return
            // A device already known can be reached without the location.
            BluetoothAvailability.LOCATION_OFF -> return
            BluetoothAvailability.MISSING -> LinkProblem.BluetoothMissing
            BluetoothAvailability.DENIED -> LinkProblem.BluetoothDenied
            BluetoothAvailability.OFF -> LinkProblem.BluetoothOff
        }
        throw LinkException(problem)
    }

    /**
     * The device with this address. One that was never heard is looked for first: Android can only
     * connect to it once it knows which kind of address it uses.
     */
    suspend fun device(address: String): BluetoothDevice {
        devices[address]?.let { return it }
        val known = checkNotNull(adapter).getRemoteDevice(address)
        if (known.type != BluetoothDevice.DEVICE_TYPE_UNKNOWN) return known
        if (availability.value == BluetoothAvailability.LOCATION_OFF) throw LinkException(LinkProblem.LocationOff)
        val filter = ScanFilter.Builder().setDeviceAddress(address).build()
        withTimeoutOrNull(SEARCH_TIME) { scan(listOf(filter)).first() }
        return devices[address] ?: throw IOException("$address is not within reach")
    }

    companion object {
        private val SEARCH_TIME = 12.seconds
        private val NEEDS_LOCATION = Build.VERSION.SDK_INT < Build.VERSION_CODES.S

        /** What to ask the owner for. */
        val PERMISSIONS: List<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }
}
