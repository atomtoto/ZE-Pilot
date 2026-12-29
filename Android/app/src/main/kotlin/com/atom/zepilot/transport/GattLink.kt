package com.atom.zepilot.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import com.atom.zepilot.core.BluetoothUuid
import com.atom.zepilot.core.DiscoveredCharacteristic
import com.atom.zepilot.core.DiscoveredService
import com.atom.zepilot.core.GattCandidate
import com.atom.zepilot.core.GattProperty
import com.atom.zepilot.core.GattWriteType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One connection to a Bluetooth LE device. Android accepts a single operation at a time and reports
 * its end through a callback: here each one is a suspending function that waits for it.
 */
@SuppressLint("MissingPermission") // Checked before a link is made. A later refusal is a lost link.
internal class GattLink private constructor() : BluetoothGattCallback() {
    private lateinit var gatt: BluetoothGatt
    private val turn = Mutex()

    /** Ends with the status of the operation under way. */
    @Volatile
    private var operation: CompletableDeferred<Int>? = null
    private val connected = CompletableDeferred<Unit>()
    private val disconnected = CompletableDeferred<Unit>()
    private val received = Channel<ByteArray>(Channel.UNLIMITED)

    /** Bytes that fit in one write. */
    @Volatile
    private var writeSize = 20

    val isClosed: Boolean get() = disconnected.isCompleted

    /** Bytes notified by the device. Ends when the link does. */
    val incoming: ReceiveChannel<ByteArray> get() = received

    // Operations

    suspend fun services(): List<DiscoveredService> {
        perform("discovery", DISCOVERY_TIME) { gatt.discoverServices() }
        return gatt.services.map { service ->
            DiscoveredService(
                service.uuid.toString(),
                service.characteristics.map { DiscoveredCharacteristic(it.uuid.toString(), properties(it)) },
            )
        }
    }

    private fun properties(characteristic: BluetoothGattCharacteristic): Set<GattProperty> =
        PROPERTIES.filterKeys { characteristic.properties and it != 0 }.values.toSet()

    /** Longer writes and a faster link. The adapter may refuse both: it then works as it is. */
    suspend fun speedUp() {
        try {
            perform("MTU", MTU_TIME) { gatt.requestMtu(LARGEST_MTU) }
        } catch (error: IOException) {
            if (disconnected.isCompleted) throw error
        }
        gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
    }

    /** Turns the notifications of the characteristic on or off, on the phone and on the device. */
    suspend fun setNotifying(candidate: GattCandidate, isOn: Boolean) {
        val characteristic = characteristic(candidate.service, candidate.notify)
        if (!gatt.setCharacteristicNotification(characteristic, isOn)) throw IOException("No notification")
        // Some copies notify without this descriptor.
        val descriptor = characteristic.getDescriptor(CLIENT_CONFIGURATION) ?: return
        val canNotify = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
        val value = when {
            !isOn -> BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            canNotify -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        perform("subscription", OPERATION_TIME) { write(descriptor, value) }
    }

    /** Sends [bytes] in as many pieces as needed. */
    suspend fun write(candidate: GattCandidate, bytes: ByteArray) {
        val characteristic = characteristic(candidate.service, candidate.write)
        val type = when (candidate.writeType) {
            GattWriteType.WITH_RESPONSE -> BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            GattWriteType.WITHOUT_RESPONSE -> BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        for (start in bytes.indices step writeSize) {
            val piece = bytes.copyOfRange(start, minOf(start + writeSize, bytes.size))
            perform("write", OPERATION_TIME) { write(characteristic, piece, type) }
        }
    }

    private fun characteristic(service: String, characteristic: String): BluetoothGattCharacteristic =
        gatt.getService(uuid(service))?.getCharacteristic(uuid(characteristic))
            ?: throw IOException("Characteristic $characteristic is gone")

    private fun uuid(text: String): UUID = UUID.fromString(BluetoothUuid.long(text))

    private fun write(descriptor: BluetoothGattDescriptor, value: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }

    private fun write(characteristic: BluetoothGattCharacteristic, value: ByteArray, type: Int): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, value, type) == BluetoothStatusCodes.SUCCESS
        } else {
            characteristic.writeType = type
            @Suppress("DEPRECATION")
            characteristic.value = value
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }

    /** Starts an operation and waits for its end. Throws when it fails or when the link is lost. */
    private suspend fun perform(name: String, time: Duration, start: () -> Boolean) = turn.withLock {
        val end = CompletableDeferred<Int>()
        operation = end
        try {
            if (disconnected.isCompleted) throw IOException("The link is closed")
            if (!start()) throw IOException("Bluetooth refused the $name")
            val status = withTimeoutOrNull(time) { end.await() } ?: throw IOException("No end to the $name")
            if (status != BluetoothGatt.GATT_SUCCESS) throw IOException("The $name failed ($status)")
        } finally {
            operation = null
        }
    }

    /** Frees the link in every case: Android has few of them. */
    suspend fun close() = withContext(NonCancellable) {
        if (!disconnected.isCompleted) {
            gatt.disconnect()
            withTimeoutOrNull(CLOSING_TIME) { disconnected.await() }
        }
        gatt.close()
        end("The link is closed")
    }

    private fun end(reason: String) {
        val error = IOException(reason)
        disconnected.complete(Unit)
        connected.completeExceptionally(error)
        operation?.completeExceptionally(error)
        received.close(error)
    }

    // Callbacks, on a thread of the system

    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
        if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
            connected.complete(Unit)
        } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
            end("The adapter disconnected ($status)")
        }
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = finish(status)

    override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
        if (status == BluetoothGatt.GATT_SUCCESS) writeSize = mtu - ATT_HEADER
        finish(status)
    }

    override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = finish(status)

    override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
        finish(status)

    private fun finish(status: Int) {
        operation?.complete(status)
    }

    override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ) {
        received.trySend(value)
    }

    @Deprecated("The way of Android 12 and older")
    override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        // Newer versions call the function above instead.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        @Suppress("DEPRECATION")
        characteristic.value?.let { received.trySend(it.copyOf()) }
    }

    companion object {
        private val CLIENT_CONFIGURATION: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private val PROPERTIES = mapOf(
            BluetoothGattCharacteristic.PROPERTY_READ to GattProperty.READ,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY to GattProperty.NOTIFY,
            BluetoothGattCharacteristic.PROPERTY_INDICATE to GattProperty.INDICATE,
            BluetoothGattCharacteristic.PROPERTY_WRITE to GattProperty.WRITE,
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE to GattProperty.WRITE_WITHOUT_RESPONSE,
        )
        private const val LARGEST_MTU = 517
        private const val ATT_HEADER = 3

        /** The first attempts often fail for no reason that lasts. */
        private const val ATTEMPTS = 3
        private val CONNECTION_TIME = 10.seconds
        private val DISCOVERY_TIME = 10.seconds
        private val MTU_TIME = 3.seconds
        private val OPERATION_TIME = 4.seconds
        private val CLOSING_TIME = 1.seconds

        suspend fun connect(context: Context, device: BluetoothDevice): GattLink {
            repeat(ATTEMPTS - 1) {
                try {
                    return connectOnce(context, device)
                } catch (_: IOException) {
                    // Tried again.
                }
            }
            return connectOnce(context, device)
        }

        private suspend fun connectOnce(context: Context, device: BluetoothDevice): GattLink {
            val link = GattLink()
            @Suppress("DEPRECATION") // Its replacement needs Android 17.
            link.gatt = device.connectGatt(context, false, link, BluetoothDevice.TRANSPORT_LE)
                ?: throw IOException("Bluetooth is not ready")
            var isConnected = false
            try {
                withTimeoutOrNull(CONNECTION_TIME) { link.connected.await() }
                    ?: throw IOException("The device does not answer")
                isConnected = true
            } finally {
                if (!isConnected) link.close()
            }
            return link
        }
    }
}
