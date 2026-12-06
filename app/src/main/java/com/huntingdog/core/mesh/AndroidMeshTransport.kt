// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.os.Build
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class DiscoveredMeshPeer(
    val key: String,
    val bearer: MeshBearer,
    val label: String,
    val detail: String
)

internal object BleAdvertisedKey {
    fun bytesForPeer(peerId: String): ByteArray {
        if (peerId.isBlank()) return ByteArray(0)
        return MessageDigest.getInstance("SHA-256")
            .digest(peerId.toByteArray(Charsets.UTF_8)).copyOf(6)
    }

    fun hexForPeer(peerId: String): String = MeshKeyMaterial.hex(bytesForPeer(peerId))
}

internal object RadioRecipientBinding {
    fun bleTargetMatches(selectedKey: String, recipientPeerId: String): Boolean =
        recipientPeerId.isNotBlank() && selectedKey == BleAdvertisedKey.hexForPeer(recipientPeerId)

    fun canSendViaRadio(
        bearer: MeshBearer,
        selectedKey: String,
        recipientPeerId: String,
        recipientConfirmed: Boolean
    ): Boolean = when (bearer) {
        MeshBearer.BLE -> bleTargetMatches(selectedKey, recipientPeerId)
        MeshBearer.WIFI_DIRECT -> recipientConfirmed && selectedKey.isNotBlank() && recipientPeerId.isNotBlank()
        MeshBearer.MESHTASTIC_LORA, MeshBearer.QR_OFFLINE -> false
    }
}

internal class BleReassemblyBuffer(
    private val maxAssemblies: Int = 4,
    private val maxBytes: Int = MantlePacketCodec.MAX_PACKET_BYTES,
    private val ttlNanos: Long = 30_000_000_000L
) {
    private class Assembly(var total: Int, val startedNanos: Long) {
        val chunks = mutableMapOf<Int, ByteArray>()
        var storedBytes: Int = 0
    }

    private val assemblies = mutableMapOf<String, Assembly>()

    @Synchronized
    fun clear() {
        assemblies.clear()
    }

    @Synchronized
    fun remove(address: String?) {
        if (address != null) assemblies.remove(address)
    }

    @Synchronized
    fun offer(address: String, sequence: Int, total: Int, chunk: ByteArray, nowNanos: Long): ByteArray? {
        dropStale(nowNanos)
        if (total !in 1..4096 || sequence !in 0 until total || chunk.isEmpty()) return null
        val existing = assemblies[address]
        if (existing == null && assemblies.size >= maxAssemblies) return null
        val assembly = existing ?: Assembly(total, nowNanos).also { assemblies[address] = it }
        if (assembly.total != total) {
            assembly.total = total
            assembly.chunks.clear()
            assembly.storedBytes = 0
        }
        val previous = assembly.chunks[sequence]
        val delta = chunk.size - (previous?.size ?: 0)
        if (assembly.storedBytes + delta > maxBytes) return null
        assembly.chunks[sequence] = chunk.copyOf()
        assembly.storedBytes += delta
        if (assembly.chunks.size == total && (0 until total).all(assembly.chunks::containsKey)) {
            assemblies.remove(address)
            val output = ByteArrayOutputStream(assembly.storedBytes)
            for (index in 0 until total) output.write(assembly.chunks.getValue(index))
            return output.toByteArray().takeIf { it.isNotEmpty() && it.size <= maxBytes }
        }
        return null
    }

    private fun dropStale(nowNanos: Long) {
        val iterator = assemblies.entries.iterator()
        while (iterator.hasNext()) {
            if (nowNanos - iterator.next().value.startedNanos > ttlNanos) iterator.remove()
        }
    }
}

internal fun chunkBlePacket(bytes: ByteArray, mtu: Int): List<ByteArray> {
    val payloadSize = (mtu - 3 - 4).coerceIn(16, 244)
    val chunks = mutableListOf<ByteArray>()
    var offset = 0
    var sequence = 0
    val total = ((bytes.size + payloadSize - 1) / payloadSize).coerceAtLeast(1)
    require(total <= 0xFFFF)
    while (offset < bytes.size) {
        val end = minOf(bytes.size, offset + payloadSize)
        val chunk = ByteArray(4 + end - offset)
        chunk[0] = (sequence shr 8).toByte()
        chunk[1] = sequence.toByte()
        chunk[2] = (total shr 8).toByte()
        chunk[3] = total.toByte()
        bytes.copyInto(chunk, 4, offset, end)
        chunks += chunk
        offset = end
        sequence++
    }
    if (chunks.isEmpty()) {
        chunks += byteArrayOf(0, 0, 0, 1)
    }
    return chunks
}

internal fun parseArpIpv4(lines: List<String>, macAddress: String): String? {
    val target = macAddress.trim().lowercase()
    if (target.isBlank()) return null
    for (line in lines.drop(1)) {
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size >= 4 && parts[3].equals(target, ignoreCase = true)) return parts[0]
    }
    return null
}

internal fun p2pCandidateIps(goIpv4: String?): List<String> {
    if (goIpv4 == null) return emptyList()
    val parts = goIpv4.trim().split('.')
    if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 }) return emptyList()
    val base = parts.dropLast(1).joinToString(".")
    return listOf("$base.2", "$base.3")
}

internal const val MESH_RETRY_MAX_ATTEMPTS = 5
internal const val MESH_RETRY_BACKOFF_MS = 1_000L

internal suspend fun <T> boundedMeshRetry(
    maxAttempts: Int = MESH_RETRY_MAX_ATTEMPTS,
    backoffMs: Long = MESH_RETRY_BACKOFF_MS,
    block: suspend (attempt: Int) -> T?
): T? {
    require(maxAttempts >= 1) { "bounded retry requires at least one attempt" }
    var attempt = 0
    while (attempt < maxAttempts) {
        val value = try {
            block(attempt)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (value != null) return value
        attempt++
        if (attempt < maxAttempts) delay(backoffMs)
    }
    return null
}

internal fun parseArpP2pIpv4(lines: List<String>): String? {
    val candidates = lines.drop(1).mapNotNull { line ->
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size >= 6 && parts[5] == "p2p0" && parts[3] != "00:00:00:00:00:00") parts[0] else null
    }
    return candidates.singleOrNull()
}

class AndroidMeshTransport(
    context: Context,
    private val localPeerIdProvider: () -> String = { "" }
) : MantleMeshTransport {
    private val application = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val incomingMutable = MutableSharedFlow<SignedMeshPacket>(extraBufferCapacity = 64)
    override val incomingPackets = incomingMutable.asSharedFlow()

    private val discoveredMutable = MutableStateFlow<List<DiscoveredMeshPeer>>(emptyList())
    val discoveredPeers = discoveredMutable.asStateFlow()
    private val activeMutable = MutableStateFlow<Set<MeshBearer>>(emptySet())
    val activeBearers = activeMutable.asStateFlow()
    private val messageMutable = MutableStateFlow("Mesh radios are stopped. Discovery is foreground-only and user initiated.")
    val capabilityMessage = messageMutable.asStateFlow()

    private var foreground = false
    private var generation = 0
    private var scannerCallback: ScanCallback? = null
    private var advertiserCallback: AdvertiseCallback? = null
    private var gattServerCallback: BluetoothGattServerCallback? = null
    private var gattServer: BluetoothGattServer? = null
    private var gattClient: BluetoothGatt? = null
    private var wifiChannel: WifiP2pManager.Channel? = null
    private var wifiReceiver: BroadcastReceiver? = null
    private var wifiServerSocket: ServerSocket? = null
    private var wifiServerJob: Job? = null
    private var wifiAutoJoinAddress: String? = null
    private var wifiOwnGroupCreated = false
    private val wifiPeerStatuses = mutableMapOf<String, Int>()
    private var gattClientDisconnected: CompletableDeferred<Unit>? = null
    private val bleConnectMutex = Mutex()
    private val bleAddressByAdvertisedKey = mutableMapOf<String, String>()
    private val bleReassemblyBuffer = BleReassemblyBuffer()

    fun setForeground(active: Boolean) {
        foreground = active
        if (!active) scope.launch { stopDiscovery() }
    }

    override suspend fun startDiscovery(bearers: Set<MeshBearer>) {
        withContext(Dispatchers.Main.immediate) {
            if (!foreground) {
                messageMutable.value = "Mesh discovery requires the app to be in the foreground."
                return@withContext
            }
            generation++
            bearers.forEach { bearer ->
                when (bearer) {
                    MeshBearer.BLE -> startBle()
                    MeshBearer.WIFI_DIRECT -> startWifiDirect()
                    MeshBearer.QR_OFFLINE -> messageMutable.value = "QR packs are created and imported as text; no radio is started for QR."
                    MeshBearer.MESHTASTIC_LORA -> messageMutable.value = "Meshtastic LoRa hardware is not attached or advertised by this build."
                }
            }
        }
    }

    override suspend fun stopDiscovery() {
        withContext(Dispatchers.Main.immediate) {
            generation++
            stopBle()
            gattClient?.let { client ->
                val disconnected = gattClientDisconnected
                if (disconnected != null) {
                    closeGattAfterDisconnect(client, disconnected)
                } else {
                    runCatching { client.disconnect() }
                    runCatching { client.close() }
                }
            }
            gattClient = null
            gattClientDisconnected = null
            synchronized(this@AndroidMeshTransport) { wifiAutoJoinAddress = null }
            wifiServerJob?.cancel()
            wifiServerJob = null
            runCatching { wifiServerSocket?.close() }
            wifiServerSocket = null
            val channel = wifiChannel
            val manager = wifiManager()
            if (manager != null && channel != null) {
                runCatching {
                    manager.stopPeerDiscovery(channel, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() = Unit
                        override fun onFailure(reason: Int) = Unit
                    })
                }
                runCatching {
                    manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            closeWifiChannel(channel)
                        }

                        override fun onFailure(reason: Int) {
                            closeWifiChannel(channel)
                        }
                    })
                }.onFailure {
                    closeWifiChannel(channel)
                }
                wifiChannel = null
            } else if (channel != null) {
                closeWifiChannel(channel)
                wifiChannel = null
            }
            wifiReceiver?.let { receiver -> runCatching { application.unregisterReceiver(receiver) } }
            synchronized(this@AndroidMeshTransport) {
                scannerCallback = null
                advertiserCallback = null
                gattServerCallback = null
                gattServer = null
                gattClient = null
                gattClientDisconnected = null
                wifiChannel = null
                wifiReceiver = null
                wifiServerSocket = null
                wifiServerJob = null
                wifiAutoJoinAddress = null
                wifiOwnGroupCreated = false
                wifiPeerStatuses.clear()
                bleAddressByAdvertisedKey.clear()
            }
            bleReassemblyBuffer.clear()
            discoveredMutable.value = emptyList()
            activeMutable.value = emptySet()
            messageMutable.value = "Mesh discovery stopped. No Bluetooth or Wi-Fi Direct radio work continues in the background."
        }
    }

    override suspend fun sendEncrypted(peerId: String, packet: SignedMeshPacket): Result<Unit> {
        if (!foreground) return Result.failure(IllegalStateException("Mesh sending requires foreground use"))
        val header = try {
            MantlePacketCodec.decodeHeader(packet.cborPayload).header
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return Result.failure(IllegalStateException("Mesh packet header is invalid"))
        }
        return when (packet.bearer) {
            MeshBearer.BLE -> {
                if (peerId.isNotBlank() && peerId != header.recipientPeerId) {
                    Result.failure(IllegalStateException("BLE recipient mismatch"))
                } else {
                    sendBle(header.recipientPeerId, packet.cborPayload)
                }
            }
            MeshBearer.WIFI_DIRECT -> sendWifiDirect(peerId, packet.cborPayload)
            MeshBearer.QR_OFFLINE -> Result.failure(
                IllegalStateException("QR_OFFLINE packets are shown/imported as text, not sent by a radio")
            )
            MeshBearer.MESHTASTIC_LORA -> Result.failure(
                IllegalStateException("Meshtastic LoRa hardware is not attached or advertised by this build")
            )
        }
    }

    private fun startBle() {
        if (scannerCallback != null || advertiserCallback != null || gattServer != null) stopBle()
        val adapter = bluetoothAdapter()
        if (adapter == null) {
            messageMutable.value = "Bluetooth adapter unavailable on this device. QR packs remain available."
            return
        }
        val permissionState = blePermissionState(adapter)
        if (permissionState != MeshPermissionState.READY) {
            messageMutable.value = MeshPermissionPolicy.userMessage(permissionState, MeshRadioKind.BLE)
            return
        }
        if (!adapter.isEnabled) {
            messageMutable.value = "Bluetooth is off. Turn it on to discover partners, or use QR packs."
            return
        }
        val currentGeneration = generation
        var started = false
        try {
            val scannerCallback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult?) {
                    if (generation != currentGeneration) return
                    val scanResult = result ?: return
                    val address = scanResult.device?.address ?: return
                    if (scanResult.scanRecord?.serviceUuids?.contains(ParcelUuid(SERVICE_UUID)) != true) return
                    val advertised = advertisedKey(scanResult)
                    val key = advertised.ifBlank { address }
                    synchronized(this@AndroidMeshTransport) {
                        bleAddressByAdvertisedKey[key] = address
                        if (advertised.isNotBlank()) bleAddressByAdvertisedKey[advertised] = address
                    }
                    upsertDiscovered(
                        DiscoveredMeshPeer(
                            key = key,
                            bearer = MeshBearer.BLE,
                            label = scanResult.device?.name?.takeIf { it.isNotBlank() } ?: "Bluetooth partner",
                            detail = "BLE ${scanResult.rssi} dBm"
                        )
                    )
                }

                override fun onScanFailed(errorCode: Int) {
                    if (generation == currentGeneration) {
                        messageMutable.value = "BLE scan failed with code $errorCode. Check Bluetooth permission and power."
                    }
                }
            }
            this.scannerCallback = scannerCallback
            adapter.bluetoothLeScanner?.startScan(
                emptyList(),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                scannerCallback
            )
            started = true
        } catch (_: Exception) {
            messageMutable.value = "BLE scanning could not start. QR packs remain available."
        }
        try {
            val callback = object : AdvertiseCallback() {
                override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                    if (generation == currentGeneration) {
                        activeMutable.value = activeMutable.value + MeshBearer.BLE
                        messageMutable.value = "BLE discovery is active in the foreground. Stop it when pairing is complete."
                    }
                }

                override fun onStartFailure(errorCode: Int) {
                    if (generation == currentGeneration) {
                        messageMutable.value = "BLE advertising failed with code $errorCode. QR packs remain available."
                    }
                }
            }
            advertiserCallback = callback
            val localKey = advertisedKeyForPeer(localPeerIdProvider())
            val data = AdvertiseData.Builder()
                .addServiceUuid(ParcelUuid(SERVICE_UUID))
                .build()
            val scanResponse = AdvertiseData.Builder()
                .apply {
                    if (localKey.isNotEmpty()) {
                        addManufacturerData(COMPANY_ID, localKey)
                    }
                }
                .build()
            adapter.bluetoothLeAdvertiser?.startAdvertising(
                AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                    .setConnectable(true)
                    .build(),
                data,
                scanResponse,
                callback
            )
            started = true
        } catch (_: Exception) {
            messageMutable.value = "BLE advertising could not start. QR packs remain available."
        }
        if (started) ensureGattServer(adapter)
        if (!started) stopBle()
    }

    private suspend fun startWifiDirect() {
        val manager = wifiManager()
        if (manager == null) {
            messageMutable.value = "Wi-Fi Direct is unavailable on this device. QR packs remain available."
            return
        }
        val permissionState = wifiPermissionState()
        if (permissionState != MeshPermissionState.READY) {
            messageMutable.value = MeshPermissionPolicy.userMessage(
                permissionState, MeshRadioKind.WIFI_DIRECT
            )
            return
        }
        val channel = ensureWifiChannel(manager)
        if (channel == null) {
            messageMutable.value = "Wi-Fi Direct channel could not be created. QR packs remain available."
            return
        }
        val currentGeneration = generation
        wifiReceiver?.let { runCatching { application.unregisterReceiver(it) } }
        wifiReceiver = null
        run {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (generation != currentGeneration) return
                    if (intent?.action == WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION) {
                        runCatching {
                            manager.requestPeers(channel) { peers ->
                                peers.deviceList.forEach { device ->
                                    upsertDiscovered(
                                        DiscoveredMeshPeer(
                                            key = device.deviceAddress.orEmpty(),
                                            bearer = MeshBearer.WIFI_DIRECT,
                                            label = device.deviceName?.takeIf { it.isNotBlank() } ?: "Wi-Fi Direct partner",
                                            detail = if (device.status == WifiP2pDevice.CONNECTED) "Connected" else "Discovered"
                                        )
                                    )
                                    val previousStatus = synchronized(this@AndroidMeshTransport) {
                                        wifiPeerStatuses.put(device.deviceAddress.orEmpty(), device.status)
                                    }
                                    if (previousStatus != null &&
                                        previousStatus != WifiP2pDevice.CONNECTED &&
                                        device.status == WifiP2pDevice.CONNECTED &&
                                        device.isGroupOwner
                                    ) {
                                        maybeAutoJoinWifiGroup(manager, channel, device)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            wifiReceiver = receiver
            try {
                val filter = IntentFilter(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                if (Build.VERSION.SDK_INT >= 33) {
                    application.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    application.registerReceiver(receiver, filter)
                }
            } catch (_: Exception) {
                wifiReceiver = null
            }
        }
        startWifiServer()
        try {
            manager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    if (generation == currentGeneration) {
                        activeMutable.value = activeMutable.value + MeshBearer.WIFI_DIRECT
                        messageMutable.value = "Wi-Fi Direct discovery is active in the foreground. Stop it when pairing is complete."
                    }
                }

                override fun onFailure(reason: Int) {
                    if (generation == currentGeneration) {
                        messageMutable.value = "Wi-Fi Direct discovery failed with code $reason. QR packs remain available."
                    }
                }
            })
        } catch (_: SecurityException) {
            messageMutable.value =
                "Wi-Fi Direct permission denied. Grant Nearby Wi-Fi devices permission or use QR packs."
        } catch (_: Exception) {
            messageMutable.value = "Wi-Fi Direct discovery could not start. QR packs remain available."
        }
    }

    private fun ensureGattServer(adapter: BluetoothAdapter): Boolean {
        if (gattServer != null) return true
        val manager = application.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return false
        val callback = object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(device: BluetoothDevice?, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    bleReassemblyBuffer.remove(device?.address)
                }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice?,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic?,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?
            ) {
                handleBleWrite(device?.address.orEmpty(), value ?: ByteArray(0))
                if (responseNeeded && device != null) {
                    runCatching {
                        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                    }
                }
            }

            override fun onCharacteristicReadRequest(
                device: BluetoothDevice?,
                requestId: Int,
                offset: Int,
                characteristic: BluetoothGattCharacteristic?
            ) {
                val data = if (characteristic?.uuid == PACKET_CHARACTERISTIC_UUID) {
                    advertisedKeyForPeer(localPeerIdProvider())
                } else {
                    ByteArray(0)
                }
                if (device != null) {
                    runCatching {
                        gattServer?.sendResponse(
                            device, requestId, BluetoothGatt.GATT_SUCCESS,
                            offset.coerceAtLeast(0), data.copyOfRange(offset.coerceIn(0, data.size), data.size)
                        )
                    }
                }
            }
        }
        gattServerCallback = callback
        val server = try {
            manager.openGattServer(application, callback)
        } catch (_: Exception) {
            null
        }
        if (server == null) {
            messageMutable.value = "BLE GATT server could not start. QR packs remain available."
            return false
        }
        val characteristic = BluetoothGattCharacteristic(
            PACKET_CHARACTERISTIC_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(characteristic)
        val added = runCatching { server.addService(service) }.getOrDefault(false)
        if (!added) {
            runCatching { server.close() }
            messageMutable.value = "BLE GATT service could not be registered. QR packs remain available."
            return false
        }
        gattServer = server
        return true
    }

    private fun handleBleWrite(address: String, value: ByteArray) {
        if (value.size < 4) return
        val sequence = ((value[0].toInt() and 0xFF) shl 8) or (value[1].toInt() and 0xFF)
        val total = ((value[2].toInt() and 0xFF) shl 8) or (value[3].toInt() and 0xFF)
        val complete = bleReassemblyBuffer.offer(
            address, sequence, total, value.copyOfRange(4, value.size), SystemClock.elapsedRealtimeNanos()
        ) ?: return
        runCatching { QrPinPackCodec.encode(complete, MeshBearer.BLE) }
            .onSuccess { packet ->
                if (!incomingMutable.tryEmit(packet)) {
                    messageMutable.value = "Incoming mesh packet dropped: receive queue is full."
                }
            }
    }

    private suspend fun sendBle(peerId: String, bytes: ByteArray): Result<Unit> =
        bleConnectMutex.withLock { sendBleSerialized(peerId, bytes) }

    private suspend fun sendBleSerialized(peerId: String, bytes: ByteArray): Result<Unit> {
        if (!hasBlePermissions()) {
            return Result.failure(
                IllegalStateException(
                    MeshPermissionPolicy.userMessage(
                        blePermissionState(bluetoothAdapter()), MeshRadioKind.BLE
                    ).ifBlank { "Bluetooth permission is required" }
                )
            )
        }
        val adapter = bluetoothAdapter() ?: return Result.failure(IllegalStateException("Bluetooth adapter unavailable"))
        val advertisedKey = BleAdvertisedKey.hexForPeer(peerId)
        val address = synchronized(this) {
            bleAddressByAdvertisedKey[advertisedKey.ifBlank { peerId }]
                ?: bleAddressByAdvertisedKey[peerId]
        } ?: return Result.failure(IllegalStateException("BLE partner has not been discovered in this foreground session"))
        val device = adapter.getRemoteDevice(address)
        var lastFailure: Result<Unit>? = null
        repeat(2) { attempt ->
            val result = sendBleAttempt(device, bytes)
            if (result.isSuccess) return result
            lastFailure = result
            if (attempt == 0) delay(1_000)
        }
        return lastFailure ?: Result.failure(IllegalStateException("BLE send failed"))
    }

    private suspend fun sendBleAttempt(
        device: android.bluetooth.BluetoothDevice,
        bytes: ByteArray
    ): Result<Unit> {
        var cleanupJob: Job? = null
        val result = withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine<Result<Unit>> { continuation ->
                var gatt: BluetoothGatt? = null
                var characteristic: BluetoothGattCharacteristic? = null
                var chunks: List<ByteArray> = emptyList()
                var index = 0
                var mtu = 23
                val disconnected = CompletableDeferred<Unit>()
                val finished = AtomicBoolean(false)
                fun finish(result: Result<Unit>) {
                    if (!finished.compareAndSet(false, true)) return
                    val current = gatt
                    cleanupJob = scope.launch {
                        if (current != null) {
                            runCatching { current.disconnect() }
                            withTimeoutOrNull(2_000) { disconnected.await() }
                            runCatching { current.close() }
                            synchronized(this@AndroidMeshTransport) {
                                if (gattClient === current) {
                                    gattClient = null
                                    gattClientDisconnected = null
                                }
                            }
                        }
                        if (continuation.isActive) continuation.resume(result)
                    }
                }
                fun writeNext() {
                    val currentGatt = gatt ?: return finish(Result.failure(IllegalStateException("BLE connection closed")))
                    val currentCharacteristic = characteristic
                        ?: return finish(Result.failure(IllegalStateException("BLE mesh characteristic unavailable")))
                    if (index >= chunks.size) {
                        finish(Result.success(Unit))
                        return
                    }
                    currentCharacteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    val chunk = chunks[index]
                    val status = if (Build.VERSION.SDK_INT >= 33) {
                        currentGatt.writeCharacteristic(
                            currentCharacteristic, chunk,
                            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        currentCharacteristic.value = chunk
                        if (currentGatt.writeCharacteristic(currentCharacteristic)) {
                            BluetoothGatt.GATT_SUCCESS
                        } else {
                            BluetoothGatt.GATT_FAILURE
                        }
                    }
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        finish(Result.failure(IllegalStateException("BLE write could not start")))
                    }
                }
                val callback = object : BluetoothGattCallback() {
                    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                        if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            disconnected.complete(Unit)
                        }
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            finish(Result.failure(IllegalStateException("BLE connection failed")))
                        } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                            runCatching { gatt.discoverServices() }
                                .onFailure { finish(Result.failure(IllegalStateException("BLE service discovery failed"))) }
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED && index < chunks.size) {
                            finish(Result.failure(IllegalStateException("BLE partner disconnected")))
                        }
                    }

                    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            finish(Result.failure(IllegalStateException("BLE service discovery failed")))
                            return
                        }
                        characteristic = gatt.getService(SERVICE_UUID)?.getCharacteristic(PACKET_CHARACTERISTIC_UUID)
                        if (characteristic == null) {
                            finish(Result.failure(IllegalStateException("BLE mesh characteristic unavailable")))
                            return
                        }
                        if (!gatt.requestMtu(247)) {
                            mtu = 23
                            chunks = chunkPacket(bytes, mtu)
                            writeNext()
                        }
                    }

                    override fun onMtuChanged(gatt: BluetoothGatt, mtuValue: Int, status: Int) {
                        mtu = if (status == BluetoothGatt.GATT_SUCCESS) mtuValue else 23
                        chunks = chunkPacket(bytes, mtu)
                        writeNext()
                    }

                    override fun onCharacteristicWrite(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        status: Int
                    ) {
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            finish(Result.failure(IllegalStateException("BLE write failed")))
                        } else {
                            index++
                            writeNext()
                        }
                    }
                }
                val created = runCatching { device.connectGatt(application, false, callback) }.getOrNull()
                if (created == null) {
                    if (continuation.isActive) {
                        continuation.resume(Result.failure(IllegalStateException("BLE connection could not start")))
                    }
                    return@suspendCancellableCoroutine
                }
                gatt = created
                gattClient = created
                gattClientDisconnected = disconnected
                continuation.invokeOnCancellation {
                    finish(Result.failure(IllegalStateException("BLE send cancelled")))
                }
            }
        } ?: Result.failure(IllegalStateException("BLE send timed out"))
        cleanupJob?.join()
        return result
    }

    private fun closeGattAfterDisconnect(gatt: BluetoothGatt, disconnected: CompletableDeferred<Unit>) {
        runCatching { gatt.disconnect() }
        scope.launch {
            withTimeoutOrNull(2_000) { disconnected.await() }
            runCatching { gatt.close() }
            synchronized(this@AndroidMeshTransport) {
                if (gattClient === gatt) {
                    gattClient = null
                    gattClientDisconnected = null
                }
            }
        }
    }

    private fun chunkPacket(bytes: ByteArray, mtu: Int): List<ByteArray> = chunkBlePacket(bytes, mtu)

    private fun startWifiServer() {
        wifiServerJob?.cancel()
        runCatching { wifiServerSocket?.close() }
        wifiServerSocket = null
        wifiServerJob = scope.launch {
            // The Wi-Fi Direct group address is assigned dynamically by the platform, so the
            // listener binds all local interfaces for the foreground discovery window only and
            // is closed by stopDiscovery(). Every connection is length-capped, handler-capped,
            // and signature-checked downstream before anything is recorded.
            val server = runCatching { ServerSocket(WIFI_PORT) }.getOrNull() ?: return@launch
            wifiServerSocket = server
            val permits = Semaphore(WIFI_MAX_HANDLERS)
            try {
                while (currentCoroutineContext().isActive) {
                    permits.acquire()
                    val socket = try {
                        server.accept()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        break
                    }
                    launch {
                        try {
                            handleWifiSocket(socket)
                        } finally {
                            permits.release()
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                runCatching { server.close() }
                if (wifiServerSocket === server) wifiServerSocket = null
            }
        }
    }

    private suspend fun handleWifiSocket(socket: Socket) {
        try {
            withContext(Dispatchers.IO) {
                socket.use {
                    it.soTimeout = 10_000
                    val input = DataInputStream(it.getInputStream().buffered())
                    val length = input.readInt()
                    if (length !in 1..MantlePacketCodec.MAX_PACKET_BYTES) return@withContext
                    val bytes = ByteArray(length)
                    input.readFully(bytes)
                    runCatching { QrPinPackCodec.encode(bytes, MeshBearer.WIFI_DIRECT) }
                        .onSuccess { packet ->
                            if (!incomingMutable.tryEmit(packet)) {
                                messageMutable.value = "Incoming mesh packet dropped: receive queue is full."
                            }
                        }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Unit
        }
    }

    private suspend fun sendWifiDirect(address: String, bytes: ByteArray): Result<Unit> {
        val permissionState = wifiPermissionState()
        if (permissionState != MeshPermissionState.READY) {
            return Result.failure(
                IllegalStateException(
                    MeshPermissionPolicy.userMessage(permissionState, MeshRadioKind.WIFI_DIRECT)
                )
            )
        }
        val manager = wifiManager() ?: return Result.failure(IllegalStateException("Wi-Fi Direct unavailable"))
        val channel = ensureWifiChannel(manager)
            ?: return Result.failure(IllegalStateException("Wi-Fi Direct channel unavailable"))
        var info: WifiP2pInfo? = null
        val existingGroup = boundedMeshRetry {
            requestGroupInfoOnce(manager, channel)
        }
        if (existingGroup != null) {
            val connectionInfo = boundedMeshRetry {
                requestConnectionInfoOnce(manager, channel)?.takeIf { it.groupFormed }
            }
            if (connectionInfo != null) {
                if (!connectionInfo.isGroupOwner || peerInWifiGroup(existingGroup, address)) {
                    info = connectionInfo
                } else {
                    removeWifiGroup(manager, channel)
                }
            }
        }
        if (info == null) {
            info = withTimeoutOrNull(20_000) {
                suspendCancellableCoroutine<WifiP2pInfo?> { continuation ->
                    val config = WifiP2pConfig().apply {
                        deviceAddress = address
                        wps.setup = android.net.wifi.WpsInfo.PBC
                        groupOwnerIntent = 0
                    }
                    val connected = runCatching {
                        manager.connect(channel, config, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                runCatching {
                                    manager.requestConnectionInfo(channel) { connectionInfo ->
                                        if (continuation.isActive) continuation.resume(connectionInfo)
                                    }
                                }.onFailure {
                                    if (continuation.isActive) continuation.resume(null)
                                }
                            }

                            override fun onFailure(reason: Int) {
                                if (continuation.isActive) continuation.resume(null)
                            }
                        })
                    }
                    if (connected.exceptionOrNull() is SecurityException) {
                        messageMutable.value =
                            "Wi-Fi Direct permission denied. Grant Nearby Wi-Fi devices permission or use QR packs."
                        if (continuation.isActive) continuation.resume(null)
                    } else if (connected.isFailure && continuation.isActive) {
                        continuation.resume(null)
                    }
                }
            }
        }
        if (info == null) {
            info = createExplicitWifiGroup(manager, channel, address)
        }
        if (info == null || !info.groupFormed) {
            return Result.failure(IllegalStateException("Wi-Fi Direct group was not formed"))
        }
        val targetAddresses = mutableListOf<String>()
        if (info.isGroupOwner) {
            var attempts = 0
            while (attempts < 10 && targetAddresses.isEmpty()) {
                arpIpForMac(address)?.let { targetAddresses += it }
                if (targetAddresses.isEmpty()) {
                    val goIp = info.groupOwnerAddress?.hostAddress ?: p2p0Ipv4()
                    p2pCandidateIps(goIp).forEach { candidate ->
                        if (candidate !in targetAddresses) targetAddresses += candidate
                    }
                }
                if (targetAddresses.isEmpty()) delay(500)
                attempts++
            }
            if (targetAddresses.isEmpty()) {
                return Result.failure(
                    IllegalStateException(
                        "Wi-Fi Direct group owner cannot resolve the peer address " +
                            "(goIp=${info.groupOwnerAddress?.hostAddress}, p2p0=${p2p0Ipv4()})"
                    )
                )
            }
        } else {
            val groupOwnerIp = info.groupOwnerAddress?.hostAddress ?: return Result.failure(
                IllegalStateException("Wi-Fi Direct group owner address unavailable")
            )
            targetAddresses += groupOwnerIp
        }
        var lastFailure: Throwable? = null
        for (target in targetAddresses) {
            val attempt = try {
                withContext(Dispatchers.IO) {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(target, WIFI_PORT), 10_000)
                        socket.soTimeout = 10_000
                        val output = DataOutputStream(socket.getOutputStream().buffered())
                        output.writeInt(bytes.size)
                        output.write(bytes)
                        output.flush()
                    }
                }
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure<Unit>(failure)
            }
            if (attempt.isSuccess) return attempt
            lastFailure = attempt.exceptionOrNull()
        }
        return Result.failure(lastFailure ?: IllegalStateException("Wi-Fi Direct send failed"))
    }

    private suspend fun ensureWifiChannel(manager: WifiP2pManager): WifiP2pManager.Channel? {
        wifiChannel?.let { return it }
        return boundedMeshRetry {
            val channel = try {
                manager.initialize(application, Looper.getMainLooper(), null)
            } catch (_: SecurityException) {
                messageMutable.value =
                    "Wi-Fi Direct permission denied. Grant Nearby Wi-Fi devices permission or use QR packs."
                null
            } catch (_: Exception) {
                null
            }
            if (channel != null) {
                wifiChannel = channel
                channel
            } else {
                wifiChannel?.let { stale ->
                    if (Build.VERSION.SDK_INT >= 27) runCatching { stale.close() }
                }
                wifiChannel = null
                null
            }
        }
    }

    private suspend fun requestConnectionInfoOnce(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel
    ): WifiP2pInfo? = withTimeoutOrNull(5_000) {
        suspendCancellableCoroutine<WifiP2pInfo?> { continuation ->
            val requested = runCatching {
                manager.requestConnectionInfo(channel) { connectionInfo ->
                    if (continuation.isActive) continuation.resume(connectionInfo)
                }
            }
            if (requested.exceptionOrNull() is SecurityException) {
                messageMutable.value =
                    "Wi-Fi Direct permission denied. Grant Nearby Wi-Fi devices permission or use QR packs."
            }
            if (requested.isFailure && continuation.isActive) continuation.resume(null)
        }
    }

    private suspend fun requestGroupInfoOnce(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel
    ): WifiP2pGroup? = withTimeoutOrNull(5_000) {
        suspendCancellableCoroutine<WifiP2pGroup?> { continuation ->
            val requested = runCatching {
                manager.requestGroupInfo(channel) { group ->
                    if (continuation.isActive) continuation.resume(group)
                }
            }
            if (requested.exceptionOrNull() is SecurityException) {
                messageMutable.value =
                    "Wi-Fi Direct permission denied. Grant Nearby Wi-Fi devices permission or use QR packs."
            }
            if (requested.isFailure && continuation.isActive) continuation.resume(null)
        }
    }

    private fun peerInWifiGroup(group: WifiP2pGroup, address: String): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val clients = runCatching { group.clientList }.getOrNull() ?: return false
        return clients.any { it.deviceAddress.equals(address, ignoreCase = true) }
    }

    private suspend fun createWifiGroupOnce(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel
    ): Boolean = withTimeoutOrNull(5_000) {
        suspendCancellableCoroutine<Boolean> { continuation ->
            val created = runCatching {
                manager.createGroup(channel, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onFailure(reason: Int) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                })
            }
            if (created.exceptionOrNull() is SecurityException) {
                messageMutable.value =
                    "Wi-Fi Direct permission denied. Grant Nearby Wi-Fi devices permission or use QR packs."
            }
            if (created.isFailure && continuation.isActive) continuation.resume(false)
        }
    } ?: false

    private suspend fun removeWifiGroup(manager: WifiP2pManager, channel: WifiP2pManager.Channel): Boolean =
        withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine<Boolean> { continuation ->
                val removed = runCatching {
                    manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            if (continuation.isActive) continuation.resume(true)
                        }

                        override fun onFailure(reason: Int) {
                            if (continuation.isActive) continuation.resume(false)
                        }
                    })
                }
                if (removed.exceptionOrNull() is SecurityException) {
                    messageMutable.value =
                        "Wi-Fi Direct permission denied. Grant Nearby Wi-Fi devices permission or use QR packs."
                }
                if (removed.isFailure && continuation.isActive) continuation.resume(false)
            }
        } ?: false

    private fun closeWifiChannel(channel: WifiP2pManager.Channel) {
        if (Build.VERSION.SDK_INT >= 27) runCatching { channel.close() }
        synchronized(this) {
            if (wifiChannel === channel) wifiChannel = null
        }
    }

    private suspend fun createExplicitWifiGroup(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        peerAddress: String
    ): WifiP2pInfo? {
        val formed = boundedMeshRetry {
            if (!createWifiGroupOnce(manager, channel)) {
                null
            } else {
                requestConnectionInfoOnce(manager, channel)?.takeIf { it.groupFormed }
            }
        }
        if (formed == null) {
            messageMutable.value =
                "Wi-Fi Direct explicit group could not be formed. Falling back to peer negotiation."
            return null
        }
        if (!formed.isGroupOwner) return formed
        wifiOwnGroupCreated = true
        val goIp = p2p0Ipv4() ?: formed.groupOwnerAddress?.hostAddress ?: "unknown"
        messageMutable.value =
            "Wi-Fi Direct group owner active at $goIp. Waiting for the partner to join the group."
        val joined = boundedMeshRetry {
            val group = requestGroupInfoOnce(manager, channel) ?: return@boundedMeshRetry null
            if (peerInWifiGroup(group, peerAddress)) formed else null
        }
        if (joined != null) return formed
        messageMutable.value =
            "Wi-Fi Direct group owner at $goIp; partner did not join. Falling back to peer negotiation."
        removeWifiGroup(manager, channel)
        wifiOwnGroupCreated = false
        return null
    }

    private fun maybeAutoJoinWifiGroup(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        device: WifiP2pDevice
    ) {
        val address = device.deviceAddress ?: return
        synchronized(this) {
            if (wifiAutoJoinAddress == address || wifiOwnGroupCreated) return
            wifiAutoJoinAddress = address
        }
        scope.launch {
            val connectionInfo = requestConnectionInfoOnce(manager, channel)
            if (connectionInfo?.groupFormed == true) {
                synchronized(this@AndroidMeshTransport) {
                    if (wifiAutoJoinAddress == address) wifiAutoJoinAddress = null
                }
                return@launch
            }
            val config = WifiP2pConfig().apply {
                deviceAddress = address
                wps.setup = android.net.wifi.WpsInfo.PBC
                groupOwnerIntent = 0
            }
            val joined = runCatching {
                manager.connect(channel, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = Unit

                    override fun onFailure(reason: Int) {
                        synchronized(this@AndroidMeshTransport) {
                            if (wifiAutoJoinAddress == address) wifiAutoJoinAddress = null
                        }
                    }
                })
            }
            if (joined.isFailure) {
                synchronized(this@AndroidMeshTransport) {
                    if (wifiAutoJoinAddress == address) wifiAutoJoinAddress = null
                }
                if (joined.exceptionOrNull() is SecurityException) {
                    messageMutable.value =
                        "Wi-Fi Direct permission denied. Grant Nearby Wi-Fi devices permission or use QR packs."
                }
            }
        }
    }

    private fun stopBle() {
        val adapter = bluetoothAdapter()
        scannerCallback?.let { runCatching { adapter?.bluetoothLeScanner?.stopScan(it) } }
        advertiserCallback?.let { runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(it) } }
        runCatching { gattServer?.close() }
        synchronized(this) {
            scannerCallback = null
            advertiserCallback = null
            gattServerCallback = null
            gattServer = null
        }
    }

    private fun upsertDiscovered(peer: DiscoveredMeshPeer) {
        if (peer.key.isBlank()) return
        synchronized(this) {
            val current = discoveredMutable.value
            val updated = current.filterNot {
                it.bearer == peer.bearer && it.key == peer.key
            } + peer
            discoveredMutable.value = updated.sortedBy { it.label.lowercase() }
        }
    }

    private fun advertisedKey(result: ScanResult): String {
        val record = result.scanRecord ?: return ""
        val data = record.getManufacturerSpecificData(COMPANY_ID) ?: return ""
        return MeshKeyMaterial.hex(data.copyOf(minOf(data.size, 6)))
    }

    private fun advertisedKeyForPeer(peerId: String): ByteArray = BleAdvertisedKey.bytesForPeer(peerId)

    private fun grantedRadioPermissions(): Set<String> =
        MeshPermissionPolicy.allRuntimePermissions.filter { permission ->
            ContextCompat.checkSelfPermission(application, permission) == PackageManager.PERMISSION_GRANTED
        }.toSet()

    private fun locationToggleEnabled(): Boolean {
        val manager = application.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                manager.isLocationEnabled
            } else {
                @Suppress("DEPRECATION")
                manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }
        }.getOrDefault(false)
    }

    private fun blePermissionState(adapter: BluetoothAdapter?): MeshPermissionState =
        MeshPermissionPolicy.evaluate(
            Build.VERSION.SDK_INT,
            MeshRadioKind.BLE,
            grantedRadioPermissions(),
            locationToggleEnabled(),
            adapter?.isEnabled == true
        )

    private fun wifiPermissionState(): MeshPermissionState {
        val wifi = application.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        return MeshPermissionPolicy.evaluate(
            Build.VERSION.SDK_INT,
            MeshRadioKind.WIFI_DIRECT,
            grantedRadioPermissions(),
            locationToggleEnabled(),
            wifi?.isWifiEnabled == true
        )
    }

    private fun hasBlePermissions(): Boolean =
        blePermissionState(bluetoothAdapter()) == MeshPermissionState.READY

    private fun p2p0Ipv4(): String? = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces()?.toList()
            ?.firstOrNull { it.name == "p2p0" }
            ?.inetAddresses?.toList()
            ?.firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()

    private fun arpIpForMac(macAddress: String): String? {
        val lines = runCatching { java.io.File("/proc/net/arp").readLines() }.getOrNull() ?: return null
        return parseArpIpv4(lines, macAddress) ?: parseArpP2pIpv4(lines)
    }

    private fun bluetoothAdapter(): BluetoothAdapter? =
        (application.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private fun wifiManager(): WifiP2pManager? =
        application.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager

    private companion object {
        const val COMPANY_ID = 0x4844
        const val WIFI_PORT = 19006
        const val WIFI_MAX_HANDLERS = 4
        val SERVICE_UUID: UUID = UUID.fromString("b7e2d4a0-4d6f-47a5-9c2b-3f7a1c9e5b10")
        val PACKET_CHARACTERISTIC_UUID: UUID = UUID.fromString("b7e2d4a0-4d6f-47a5-9c2b-3f7a1c9e5b11")
    }
}
