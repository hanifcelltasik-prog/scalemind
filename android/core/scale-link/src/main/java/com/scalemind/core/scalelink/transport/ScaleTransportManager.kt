package com.scalemind.core.scalelink.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import com.scalemind.core.scalelink.permissions.BluetoothPermissionHelper
import com.scalemind.core.scalelink.protocol.AckFrame
import com.scalemind.core.scalelink.protocol.LineStreamReassembler
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.scalelink.protocol.ScalePacket
import com.scalemind.core.scalelink.protocol.ScaleProtocolCodec
import com.scalemind.core.scalelink.protocol.TelemetryFrame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

object ScaleUuids {
    val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    val BLE_SERVICE_UUID: UUID = UUID.fromString("4FAFC201-1FB5-459E-8FCC-C5C9C331914B")
    val BLE_TX_NOTIFY_UUID: UUID = UUID.fromString("BEB5483E-36E1-4688-B7F5-EA07361B26A8")
    val BLE_RX_WRITE_UUID: UUID = UUID.fromString("BEB5483E-36E1-4688-B7F5-EA07361B26A9")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

interface ScaleRepository {
    val connectionState: StateFlow<ScaleConnectionState>
    val telemetry: SharedFlow<TelemetryFrame>
    val acks: SharedFlow<AckFrame>
    val lastAck: StateFlow<AckFrame?>
    val droppedFrames: StateFlow<Long>
    val discoveredDevices: StateFlow<List<DiscoveredScaleDevice>>
    val isScanning: StateFlow<Boolean>
    val isBluetoothEnabledFlow: StateFlow<Boolean>
    val lastConnectedDevice: StateFlow<LastConnectedScale?>
    val diagnostics: StateFlow<LinkDiagnostics>
    val scanError: StateFlow<ScaleErrorReason?>

    fun isBluetoothAvailable(): Boolean
    fun isBluetoothEnabled(): Boolean
    fun hasBluetoothPermissions(): Boolean
    fun isLocationReady(): Boolean
    fun setPreferredDevice(address: String?, name: String? = null, mode: TransportMode? = null)
    fun refreshSystemState()
    fun refreshBondedDevices()
    fun startDiscovery(timeoutMs: Long = 12_000L, includeClassicImmediately: Boolean = false)
    fun stopDiscovery()
    fun connectSmart(device: DiscoveredScaleDevice)
    fun connectSpp(macAddress: String, deviceName: String? = null)
    fun connectBle(macAddress: String, deviceName: String? = null)
    fun retryLastConnection(): Boolean
    fun disconnect()
    suspend fun sendCommand(command: ScaleCommand): Boolean
    fun release() {}
}

class ScaleTransportManager(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ScaleRepository {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        val mgr = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        mgr?.adapter
    }

    private val _connectionState = MutableStateFlow<ScaleConnectionState>(ScaleConnectionState.Disconnected)
    override val connectionState: StateFlow<ScaleConnectionState> = _connectionState.asStateFlow()

    private val _telemetry = MutableSharedFlow<TelemetryFrame>(
        replay = 1,
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val telemetry: SharedFlow<TelemetryFrame> = _telemetry.asSharedFlow()

    private val _acks = MutableSharedFlow<AckFrame>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val acks: SharedFlow<AckFrame> = _acks.asSharedFlow()

    private val _lastAck = MutableStateFlow<AckFrame?>(null)
    override val lastAck: StateFlow<AckFrame?> = _lastAck.asStateFlow()

    private val _droppedFrames = MutableStateFlow(0L)
    override val droppedFrames: StateFlow<Long> = _droppedFrames.asStateFlow()

    private val registry = DeviceDiscoveryRegistry()
    private val _discoveredDevices = MutableStateFlow<List<DiscoveredScaleDevice>>(emptyList())
    override val discoveredDevices: StateFlow<List<DiscoveredScaleDevice>> = _discoveredDevices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    override val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _isBluetoothEnabledFlow = MutableStateFlow(readAdapterEnabled())
    override val isBluetoothEnabledFlow: StateFlow<Boolean> = _isBluetoothEnabledFlow.asStateFlow()

    private val _lastConnectedDevice = MutableStateFlow<LastConnectedScale?>(null)
    override val lastConnectedDevice: StateFlow<LastConnectedScale?> = _lastConnectedDevice.asStateFlow()

    private val _diagnostics = MutableStateFlow(LinkDiagnostics())
    override val diagnostics: StateFlow<LinkDiagnostics> = _diagnostics.asStateFlow()

    private val _scanError = MutableStateFlow<ScaleErrorReason?>(null)
    override val scanError: StateFlow<ScaleErrorReason?> = _scanError.asStateFlow()

    private val reassembler = LineStreamReassembler()
    private val txMutex = Mutex()
    private val commandCoalescer = CommandCoalescer()
    private val socketLock = Any()
    private val gattLock = Any()

    private var activeJob: Job? = null
    private var scanJob: Job? = null
    private var scanFallbackJob: Job? = null
    private var mtuFallbackJob: Job? = null
    private var serviceDiscoverJob: Job? = null
    private var watchdogJob: Job? = null

    @Volatile
    private var pendingSppSocket: BluetoothSocket? = null

    @Volatile
    private var sppSocket: BluetoothSocket? = null

    @Volatile
    private var sppOutput: OutputStream? = null

    @Volatile
    private var bleGatt: BluetoothGatt? = null

    @Volatile
    private var bleRxChar: BluetoothGattCharacteristic? = null

    @Volatile
    private var bleReady: Boolean = false

    @Volatile
    private var bleMtu: Int = BlePacketChunker.DEFAULT_ATT_MTU

    @Volatile
    private var bleCacheRefreshed: Boolean = false

    @Volatile
    private var bleUserDisconnect: Boolean = false

    @Volatile
    private var bleReconnectAttempt: Int = 0

    @Volatile
    private var bleTargetAddress: String? = null

    @Volatile
    private var bleTargetName: String? = null

    @Volatile
    private var bleWriteDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var bleActiveScanCallback: ScanCallback? = null

    @Volatile
    private var bleScanStartedAtMs: Long = 0L

    @Volatile
    private var classicReceiverRegistered = false

    @Volatile
    private var systemReceiverRegistered = false

    private val frameWindowCount = AtomicLong(0L)
    private val lastFrameAtMs = AtomicLong(0L)

    @Volatile
    private var lastTelemetryLogMs = 0L

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    val enabled = state == BluetoothAdapter.STATE_ON
                    _isBluetoothEnabledFlow.value = enabled
                    if (state == BluetoothAdapter.STATE_TURNING_OFF || state == BluetoothAdapter.STATE_OFF) {
                        stopDiscovery()
                        if (_connectionState.value !is ScaleConnectionState.Disconnected) {
                            disconnectInternal(ScaleConnectionState.Error(ScaleErrorReason.BT_DISABLED))
                        }
                    } else if (enabled) {
                        if (_scanError.value == ScaleErrorReason.BT_DISABLED) {
                            _scanError.value = null
                        }
                        refreshBondedDevices()
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = extractBluetoothDevice(intent) ?: return
                    val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                    val isPaired = bondState == BluetoothDevice.BOND_BONDED
                    val addr = runCatching { device.address }.getOrNull() ?: return
                    _discoveredDevices.value = registry.updateBondState(addr, isPaired)
                    if (isPaired) refreshBondedDevices()
                }
            }
        }
    }

    init {
        registerSystemStateReceiver()
        refreshBondedDevices()
    }

    private fun readAdapterEnabled(): Boolean =
        runCatching { bluetoothAdapter?.isEnabled == true }.getOrDefault(false)

    override fun isBluetoothAvailable(): Boolean =
        BluetoothPermissionHelper.isBluetoothHardwarePresent(appContext) && bluetoothAdapter != null

    override fun isBluetoothEnabled(): Boolean {
        val enabled = readAdapterEnabled()
        _isBluetoothEnabledFlow.value = enabled
        return enabled
    }

    override fun hasBluetoothPermissions(): Boolean =
        BluetoothPermissionHelper.hasAllPermissions(appContext)

    override fun isLocationReady(): Boolean =
        BluetoothPermissionHelper.isLocationEnabled(appContext)

    override fun setPreferredDevice(address: String?, name: String?, mode: TransportMode?) {
        val norm = DeviceDiscoveryRegistry.normalizeMac(address)
        registry.setPreferredAddress(norm)
        _discoveredDevices.value = registry.snapshot()
        if (norm != null && BluetoothAdapter.checkBluetoothAddress(norm) && mode != null) {
            _lastConnectedDevice.value = LastConnectedScale(
                address = norm,
                name = name?.takeIf { it.isNotBlank() } ?: DiscoveredScaleDevice.TARGET_HARDWARE_NAME,
                mode = mode,
            )
        } else if (norm == null) {
            _lastConnectedDevice.value = null
        }
    }

    override fun refreshSystemState() {
        val enabled = readAdapterEnabled()
        _isBluetoothEnabledFlow.value = enabled
        if (enabled && _scanError.value == ScaleErrorReason.BT_DISABLED) {
            _scanError.value = null
        }
        if (isLocationReady() && _scanError.value == ScaleErrorReason.LOCATION_DISABLED) {
            _scanError.value = null
        }
        if (hasBluetoothPermissions() && _scanError.value == ScaleErrorReason.PERMISSION_DENIED) {
            _scanError.value = null
        }
        refreshBondedDevices()
    }

    @SuppressLint("MissingPermission")
    override fun refreshBondedDevices() {
        val adapter = bluetoothAdapter ?: return
        if (!BluetoothPermissionHelper.hasConnectPermission(appContext)) return
        runCatching {
            adapter.bondedDevices?.forEach { dev ->
                val addr = dev.address ?: return@forEach
                val devName = runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Paired Device"
                val type = runCatching { dev.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_UNKNOWN)
                registry.upsert(
                    DiscoveredScaleDevice(
                        name = devName,
                        address = addr,
                        isPaired = true,
                        supportsBle = type == BluetoothDevice.DEVICE_TYPE_LE || type == BluetoothDevice.DEVICE_TYPE_DUAL,
                        supportsClassic = type == BluetoothDevice.DEVICE_TYPE_CLASSIC ||
                            type == BluetoothDevice.DEVICE_TYPE_DUAL ||
                            type == BluetoothDevice.DEVICE_TYPE_UNKNOWN,
                    ),
                )
            }
            _discoveredDevices.value = registry.snapshot()
        }.onFailure { err ->
            Log.w(TAG, "refreshBondedDevices failed: ${err.message}")
        }
    }

    private val classicDiscoveryReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device = extractBluetoothDevice(intent) ?: return
                    val address = runCatching { device.address }.getOrNull() ?: return
                    if (address.isBlank()) return
                    val rssiRaw = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
                    val name = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Unknown Device"
                    val isPaired = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
                    val devType = runCatching { device.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_CLASSIC)
                    _discoveredDevices.value = registry.upsert(
                        DiscoveredScaleDevice(
                            name = name,
                            address = address,
                            isPaired = isPaired,
                            rssi = if (rssiRaw == Short.MIN_VALUE.toInt()) null else rssiRaw,
                            supportsClassic = true,
                            supportsBle = devType == BluetoothDevice.DEVICE_TYPE_DUAL || devType == BluetoothDevice.DEVICE_TYPE_LE,
                            lastSeenMs = System.currentTimeMillis(),
                        ),
                    )
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    // BLE scan may still be running until scanJob timeout
                }
            }
        }
    }

    private fun newBleScanCallback(): ScanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleBleScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            for (result in results) {
                handleBleScanResult(result)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "BLE scan failed with errorCode=$errorCode")
            val reason = when (errorCode) {
                SCAN_FAILED_ALREADY_STARTED -> null // Already running is benign
                5 -> ScaleErrorReason.SCAN_THROTTLED // SCAN_FAILED_SCANNING_TOO_FREQUENTLY (hidden API constant = 5)
                else -> ScaleErrorReason.SCAN_FAILED
            }
            if (reason != null) {
                _scanError.value = reason
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleBleScanResult(result: ScanResult) {
        val dev = result.device ?: return
        val address = runCatching { dev.address }.getOrNull() ?: return
        if (address.isBlank()) return

        val record = result.scanRecord
        val advertisedServiceUuids = record?.serviceUuids.orEmpty()
        val hasScaleUuid = advertisedServiceUuids.any { it.uuid == ScaleUuids.BLE_SERVICE_UUID }
        val devName = record?.deviceName?.takeIf { it.isNotBlank() }
            ?: runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: if (hasScaleUuid) DiscoveredScaleDevice.TARGET_HARDWARE_NAME else "Unknown Device"
        val isPaired = runCatching { dev.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
        val devType = runCatching { dev.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_LE)

        _discoveredDevices.value = registry.upsert(
            DiscoveredScaleDevice(
                name = devName,
                address = address,
                isPaired = isPaired,
                rssi = result.rssi,
                supportsBle = true,
                supportsClassic = devType == BluetoothDevice.DEVICE_TYPE_DUAL,
                hasScaleServiceUuid = hasScaleUuid,
                lastSeenMs = System.currentTimeMillis(),
            ),
        )
    }

    @SuppressLint("MissingPermission")
    override fun startDiscovery(timeoutMs: Long, includeClassicImmediately: Boolean) {
        if (!isBluetoothAvailable()) {
            _scanError.value = ScaleErrorReason.BT_UNAVAILABLE
            return
        }
        if (!hasBluetoothPermissions()) {
            _scanError.value = ScaleErrorReason.PERMISSION_DENIED
            return
        }
        if (!isBluetoothEnabled()) {
            _scanError.value = ScaleErrorReason.BT_DISABLED
            return
        }
        if (!isLocationReady()) {
            _scanError.value = ScaleErrorReason.LOCATION_DISABLED
            return
        }

        val now = System.currentTimeMillis()
        if (_isScanning.value && now - bleScanStartedAtMs < 1_000L) {
            return // Guard against rapid double-taps
        }

        val adapter = bluetoothAdapter ?: return
        stopDiscovery()
        _scanError.value = null
        _discoveredDevices.value = registry.clearUnpaired()
        refreshBondedDevices()

        _isScanning.value = true
        bleScanStartedAtMs = now

        // Phase 1: Start low-latency BLE scan filtered directly by SmartScale-Pro Service UUID
        val filteredCallback = newBleScanCallback()
        bleActiveScanCallback = filteredCallback
        val bleStarted = runCatching {
            val scanner = adapter.bluetoothLeScanner ?: return@runCatching false
            val filters = listOf(
                ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(ScaleUuids.BLE_SERVICE_UUID))
                    .build(),
            )
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(filters, settings, filteredCallback)
            true
        }.getOrDefault(false)

        if (includeClassicImmediately) {
            startClassicInquiry(adapter)
        }

        // Phase 2: After 2.5s, broaden BLE scan (if no SmartScale candidate found yet) and stagger Classic inquiry
        // so 2.4 GHz radio contention never starves initial SmartScale-Pro detection.
        scanFallbackJob = scope.launch {
            if (!includeClassicImmediately) {
                delay(2_500L)
                if (!isActive || !_isScanning.value) return@launch
                val foundTarget = _discoveredDevices.value.any { it.isSmartScaleCandidate && it.rssi != null }
                if (!foundTarget) {
                    if (bleStarted) {
                        stopBleScanQuietly(adapter)
                    }
                    val broadCallback = newBleScanCallback()
                    bleActiveScanCallback = broadCallback
                    runCatching {
                        val settings = ScanSettings.Builder()
                            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                            .build()
                        adapter.bluetoothLeScanner?.startScan(null, settings, broadCallback)
                    }.onFailure { err ->
                        Log.w(TAG, "Broad BLE scan failed: ${err.message}")
                    }
                    startClassicInquiry(adapter)
                }
            }
        }

        scanJob = scope.launch {
            delay(timeoutMs.coerceIn(4_000L, 25_000L))
            stopDiscovery()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startClassicInquiry(adapter: BluetoothAdapter) {
        if (!BluetoothPermissionHelper.hasScanPermission(appContext)) return
        runCatching {
            if (!classicReceiverRegistered) {
                val filter = IntentFilter().apply {
                    addAction(BluetoothDevice.ACTION_FOUND)
                    addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                }
                registerExportedReceiver(classicDiscoveryReceiver, filter)
                classicReceiverRegistered = true
            }
            if (adapter.isDiscovering) adapter.cancelDiscovery()
            adapter.startDiscovery()
        }.onFailure { err ->
            Log.w(TAG, "Classic discovery start failed: ${err.message}")
        }
    }

    @SuppressLint("MissingPermission")
    override fun stopDiscovery() {
        scanJob?.cancel()
        scanJob = null
        scanFallbackJob?.cancel()
        scanFallbackJob = null

        val adapter = bluetoothAdapter
        if (adapter != null) {
            if (BluetoothPermissionHelper.hasScanPermission(appContext)) {
                runCatching {
                    if (adapter.isDiscovering) adapter.cancelDiscovery()
                }
            }
            stopBleScanQuietly(adapter)
        }
        if (classicReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(classicDiscoveryReceiver) }
            classicReceiverRegistered = false
        }
        _isScanning.value = false
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScanQuietly(adapter: BluetoothAdapter) {
        val cb = bleActiveScanCallback ?: return
        bleActiveScanCallback = null
        if (!BluetoothPermissionHelper.hasScanPermission(appContext)) return
        runCatching {
            adapter.bluetoothLeScanner?.stopScan(cb)
        }
    }

    override fun connectSmart(device: DiscoveredScaleDevice) {
        when (device.recommendedMode) {
            TransportMode.SPP_CLASSIC -> connectSpp(device.address, device.name)
            TransportMode.BLE_GATT -> connectBle(device.address, device.name)
        }
    }

    override fun retryLastConnection(): Boolean {
        val last = _lastConnectedDevice.value ?: return false
        return when (last.mode) {
            TransportMode.SPP_CLASSIC -> {
                connectSpp(last.address, last.name)
                true
            }
            TransportMode.BLE_GATT -> {
                connectBle(last.address, last.name)
                true
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun connectSpp(macAddress: String, deviceName: String?) {
        val normMac = DeviceDiscoveryRegistry.normalizeMac(macAddress)
        if (normMac == null || !BluetoothAdapter.checkBluetoothAddress(normMac)) {
            _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.INVALID_ADDRESS, macAddress)
            return
        }
        val adapter = bluetoothAdapter ?: run {
            _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.BT_UNAVAILABLE)
            return
        }
        if (!BluetoothPermissionHelper.hasConnectPermission(appContext)) {
            _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.PERMISSION_DENIED)
            return
        }
        if (!isBluetoothEnabled()) {
            _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.BT_DISABLED)
            return
        }

        stopDiscovery()
        val hadBleActive = bleGatt != null
        val displayName = deviceName?.takeIf { it.isNotBlank() }
            ?: _discoveredDevices.value.firstOrNull { it.address == normMac }?.name
            ?: DiscoveredScaleDevice.TARGET_HARDWARE_NAME
        registry.setActiveAddress(normMac)
        _discoveredDevices.value = registry.snapshot()
        disconnectInternal(
            targetState = ScaleConnectionState.Connecting(
                address = normMac,
                mode = TransportMode.SPP_CLASSIC,
                stage = ConnectionStage.OPENING_SOCKET,
                deviceName = displayName,
            ),
        )

        activeJob = scope.launch {
            if (hadBleActive) {
                delay(250L) // Give BTDM controller a brief settle window after tearing down BLE
            }
            var attempt = 0
            while (isActive) {
                if (!isBluetoothEnabled()) {
                    _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.BT_DISABLED)
                    break
                }
                attempt++
                _connectionState.value = ScaleConnectionState.Connecting(
                    address = normMac,
                    mode = TransportMode.SPP_CLASSIC,
                    stage = ConnectionStage.OPENING_SOCKET,
                    deviceName = displayName,
                )
                val result = runCatching {
                    if (BluetoothPermissionHelper.hasScanPermission(appContext) && adapter.isDiscovering) {
                        adapter.cancelDiscovery()
                    }
                    val device = adapter.getRemoteDevice(normMac)
                    runSppSession(device, displayName)
                }
                if (!isActive) break
                if (!isBluetoothEnabled()) {
                    _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.BT_DISABLED)
                    break
                }
                stopWatchdog()
                val errMsg = result.exceptionOrNull()?.message
                val delayMs = ReconnectBackoffPolicy.delayForAttemptMs(attempt)
                Log.w(TAG, "SPP attempt #$attempt ended (err=$errMsg), retrying in ${delayMs}ms")
                _connectionState.value = ScaleConnectionState.Reconnecting(
                    attempt = attempt,
                    nextDelayMs = delayMs,
                    address = normMac,
                    mode = TransportMode.SPP_CLASSIC,
                    deviceName = displayName,
                )
                if (result.isSuccess) attempt = 0
                delay(delayMs)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun runSppSession(device: BluetoothDevice, fallbackName: String) {
        val resolvedName = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallbackName
        Log.i(TAG, "Opening SPP session to ${device.address} ($resolvedName)")
        val socket = openSppSocketWithFallback(device)
        if (!currentCoroutineContext().isActive) {
            runCatching { socket.close() }
            return
        }
        synchronized(socketLock) {
            pendingSppSocket = null
            sppSocket = socket
            sppOutput = socket.outputStream
        }
        reassembler.reset()
        markConnected(resolvedName, device.address, TransportMode.SPP_CLASSIC, mtu = null)
        Log.i(TAG, "SPP connected to ${device.address}")

        val buf = ByteArray(512) // Matches firmware TX_FRAME_BUF_SIZE
        val input = socket.inputStream
        try {
            while (currentCoroutineContext().isActive) {
                val read = input.read(buf)
                if (read < 0) break
                processChunk(buf, read)
            }
        } finally {
            stopWatchdog()
            closeSppQuietly()
        }
    }

    @SuppressLint("MissingPermission")
    private fun openSppSocketWithFallback(device: BluetoothDevice): BluetoothSocket {
        // Tier 1: Secure RFCOMM via SDP UUID
        val secure = device.createRfcommSocketToServiceRecord(ScaleUuids.SPP_UUID)
        synchronized(socketLock) { pendingSppSocket = secure }
        try {
            secure.connect()
            return secure
        } catch (primaryErr: IOException) {
            runCatching { secure.close() }
            synchronized(socketLock) { pendingSppSocket = null }
            Log.w(TAG, "Secure SPP failed (${primaryErr.message}), trying insecure RFCOMM")
        }

        // Tier 2: Insecure RFCOMM via SDP UUID (Android 6-8 compatibility)
        val insecure = device.createInsecureRfcommSocketToServiceRecord(ScaleUuids.SPP_UUID)
        synchronized(socketLock) { pendingSppSocket = insecure }
        try {
            insecure.connect()
            return insecure
        } catch (secErr: IOException) {
            runCatching { insecure.close() }
            synchronized(socketLock) { pendingSppSocket = null }
            Log.w(TAG, "Insecure SPP failed (${secErr.message}), trying direct RFCOMM channel 1 fallback")
        }

        // Tier 3: Direct RFCOMM channel 1 reflection fallback for stubborn OEM SDP stacks
        val channelSocket = runCatching {
            val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
            method.invoke(device, 1) as BluetoothSocket
        }.getOrElse { throw IOException("RFCOMM fallback unavailable: ${it.message}", it) }

        synchronized(socketLock) { pendingSppSocket = channelSocket }
        return try {
            channelSocket.connect()
            channelSocket
        } catch (finalErr: IOException) {
            runCatching { channelSocket.close() }
            synchronized(socketLock) { pendingSppSocket = null }
            throw finalErr
        }
    }

    @SuppressLint("MissingPermission")
    override fun connectBle(macAddress: String, deviceName: String?) {
        val normMac = DeviceDiscoveryRegistry.normalizeMac(macAddress)
        if (normMac == null || !BluetoothAdapter.checkBluetoothAddress(normMac)) {
            _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.INVALID_ADDRESS, macAddress)
            return
        }
        val adapter = bluetoothAdapter ?: run {
            _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.BT_UNAVAILABLE)
            return
        }
        if (!BluetoothPermissionHelper.hasConnectPermission(appContext)) {
            _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.PERMISSION_DENIED)
            return
        }
        if (!isBluetoothEnabled()) {
            _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.BT_DISABLED)
            return
        }

        stopDiscovery()
        val hadSppActive = synchronized(socketLock) { sppSocket != null || pendingSppSocket != null }
        val displayName = deviceName?.takeIf { it.isNotBlank() }
            ?: _discoveredDevices.value.firstOrNull { it.address == normMac }?.name
            ?: DiscoveredScaleDevice.TARGET_HARDWARE_NAME

        registry.setActiveAddress(normMac)
        _discoveredDevices.value = registry.snapshot()
        disconnectInternal(
            targetState = ScaleConnectionState.Connecting(
                address = normMac,
                mode = TransportMode.BLE_GATT,
                stage = ConnectionStage.CONNECTING_GATT,
                deviceName = displayName,
            ),
        )

        bleUserDisconnect = false
        bleReconnectAttempt = 0
        bleTargetAddress = normMac
        bleTargetName = displayName
        bleCacheRefreshed = false

        if (hadSppActive) {
            activeJob = scope.launch {
                delay(250L) // Allow BTDM radio to settle after closing RFCOMM
                if (isActive && !bleUserDisconnect && isBluetoothEnabled()) {
                    openBleGatt(adapter, normMac, displayName)
                }
            }
        } else {
            openBleGatt(adapter, normMac, displayName)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openBleGatt(adapter: BluetoothAdapter, macAddress: String, displayName: String?) {
        if (bleUserDisconnect || !isBluetoothEnabled()) return
        _connectionState.value = ScaleConnectionState.Connecting(
            address = macAddress,
            mode = TransportMode.BLE_GATT,
            stage = ConnectionStage.CONNECTING_GATT,
            deviceName = displayName,
        )
        val device = runCatching { adapter.getRemoteDevice(macAddress) }.getOrElse {
            _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.INVALID_ADDRESS, macAddress)
            return
        }
        reassembler.reset()

        val connectRunnable = Runnable {
            synchronized(gattLock) {
                if (bleUserDisconnect) return@Runnable
                bleReady = false
                bleRxChar = null
                bleMtu = BlePacketChunker.DEFAULT_ATT_MTU
                bleGatt?.let { prev ->
                    runCatching { prev.disconnect() }
                    runCatching { prev.close() }
                }
                bleGatt = runCatching {
                    device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
                }.onFailure { err ->
                    Log.e(TAG, "connectGatt failed: ${err.message}")
                    _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.CONNECT_FAILED, err.message)
                }.getOrNull()
            }
        }

        // Android 7-8 (API 24-27) benefits from connectGatt on the main looper to avoid status 133 races.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            connectRunnable.run()
        } else {
            mainHandler.post(connectRunnable)
        }
    }

    private fun refreshGattCache(gatt: BluetoothGatt): Boolean =
        runCatching {
            val refreshMethod = gatt.javaClass.getMethod("refresh")
            (refreshMethod.invoke(gatt) as? Boolean) == true
        }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun triggerDiscoverServices(gatt: BluetoothGatt, delayMs: Long = 0L) {
        serviceDiscoverJob?.cancel()
        serviceDiscoverJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            if (!isActive) return@launch
            val current = synchronized(gattLock) { bleGatt === gatt }
            if (!current || bleUserDisconnect) return@launch
            _connectionState.value = ScaleConnectionState.Connecting(
                address = gatt.device.address,
                mode = TransportMode.BLE_GATT,
                stage = ConnectionStage.DISCOVERING_SERVICES,
                deviceName = bleTargetName,
            )
            mainHandler.post {
                synchronized(gattLock) {
                    if (bleGatt === gatt && !bleUserDisconnect) {
                        val started = runCatching { gatt.discoverServices() }.getOrDefault(false)
                        if (!started) {
                            Log.w(TAG, "discoverServices() returned false")
                        }
                    }
                }
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                synchronized(gattLock) {
                    if (bleUserDisconnect || bleGatt !== gatt) {
                        runCatching { gatt.disconnect() }
                        runCatching { gatt.close() }
                        return
                    }
                    bleReconnectAttempt = 0
                    bleReady = false
                    bleMtu = BlePacketChunker.DEFAULT_ATT_MTU
                }
                val address = gatt.device.address
                val resolvedName = runCatching { gatt.device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: bleTargetName
                    ?: DiscoveredScaleDevice.TARGET_HARDWARE_NAME
                bleTargetName = resolvedName
                _connectionState.value = ScaleConnectionState.Connecting(
                    address = address,
                    mode = TransportMode.BLE_GATT,
                    stage = ConnectionStage.NEGOTIATING_MTU,
                    deviceName = resolvedName,
                )

                // Negotiate MTU 128 bytes with a brief settle delay on Android 6-8 to avoid status 133.
                mtuFallbackJob?.cancel()
                val settleMs = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) 300L else 80L
                mtuFallbackJob = scope.launch {
                    delay(settleMs)
                    if (!isActive || bleUserDisconnect) return@launch
                    val requested = synchronized(gattLock) {
                        if (bleGatt !== gatt) return@synchronized false
                        runCatching { gatt.requestMtu(128) }.getOrDefault(false)
                    }
                    if (!requested) {
                        triggerDiscoverServices(gatt, delayMs = 100L)
                        return@launch
                    }
                    delay(1_500L)
                    val shouldFallback = synchronized(gattLock) {
                        bleGatt === gatt && !bleReady && bleRxChar == null
                    }
                    if (isActive && shouldFallback) {
                        Log.w(TAG, "MTU callback timeout; falling back to discoverServices()")
                        triggerDiscoverServices(gatt, delayMs = 0L)
                    }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "BLE disconnect/error status=$status newState=$newState")
                cancelBleSubJobs()
                completePendingBleWrite(false)
                stopWatchdog()

                val isCurrentGatt = synchronized(gattLock) {
                    val same = bleGatt === gatt
                    bleReady = false
                    bleRxChar = null
                    runCatching {
                        if (newState == BluetoothProfile.STATE_CONNECTED) gatt.disconnect()
                    }
                    runCatching { gatt.close() }
                    if (same) bleGatt = null
                    same
                }
                if (!isCurrentGatt) return

                val target = bleTargetAddress
                val targetName = bleTargetName
                val adapter = bluetoothAdapter
                if (!bleUserDisconnect && target != null && adapter != null && isBluetoothEnabled()) {
                    bleReconnectAttempt++
                    val delayMs = ReconnectBackoffPolicy.delayForAttemptMs(bleReconnectAttempt)
                    _connectionState.value = ScaleConnectionState.Reconnecting(
                        attempt = bleReconnectAttempt,
                        nextDelayMs = delayMs,
                        address = target,
                        mode = TransportMode.BLE_GATT,
                        deviceName = targetName,
                    )
                    activeJob?.cancel()
                    activeJob = scope.launch {
                        delay(delayMs)
                        if (isActive && !bleUserDisconnect && isBluetoothEnabled()) {
                            openBleGatt(adapter, target, targetName)
                        }
                    }
                } else if (!isBluetoothEnabled() && !bleUserDisconnect) {
                    _connectionState.value = ScaleConnectionState.Error(ScaleErrorReason.BT_DISABLED)
                } else {
                    _connectionState.value = ScaleConnectionState.Disconnected
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            mtuFallbackJob?.cancel()
            mtuFallbackJob = null
            if (status == BluetoothGatt.GATT_SUCCESS && mtu >= BlePacketChunker.DEFAULT_ATT_MTU) {
                bleMtu = mtu
                _diagnostics.update { it.copy(negotiatedMtu = mtu) }
                Log.i(TAG, "BLE MTU negotiated: $mtu")
            } else {
                bleMtu = BlePacketChunker.DEFAULT_ATT_MTU
                Log.w(TAG, "BLE MTU negotiation status=$status mtu=$mtu; using default 23")
            }
            val delayMs = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) 150L else 0L
            triggerDiscoverServices(gatt, delayMs = delayMs)
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "onServicesDiscovered failed status=$status")
                handleFatalBleServiceFailure(gatt, ScaleErrorReason.CONNECT_FAILED)
                return
            }
            val service = gatt.getService(ScaleUuids.BLE_SERVICE_UUID)
            if (service == null) {
                if (!bleCacheRefreshed) {
                    bleCacheRefreshed = true
                    Log.w(TAG, "Scale BLE service missing; attempting one-time GATT cache refresh")
                    refreshGattCache(gatt)
                    triggerDiscoverServices(gatt, delayMs = 450L)
                    return
                }
                Log.w(TAG, "Scale BLE service not found even after GATT refresh")
                handleFatalBleServiceFailure(gatt, ScaleErrorReason.SERVICE_NOT_FOUND)
                return
            }
            val rxChar = service.getCharacteristic(ScaleUuids.BLE_RX_WRITE_UUID)
            val txChar = service.getCharacteristic(ScaleUuids.BLE_TX_NOTIFY_UUID)
            if (rxChar == null || txChar == null) {
                Log.w(TAG, "Required BLE characteristics missing (rx=${rxChar != null}, tx=${txChar != null})")
                handleFatalBleServiceFailure(gatt, ScaleErrorReason.SERVICE_NOT_FOUND)
                return
            }
            synchronized(gattLock) {
                if (bleGatt !== gatt || bleUserDisconnect) return
                bleRxChar = rxChar
            }

            _connectionState.value = ScaleConnectionState.Connecting(
                address = gatt.device.address,
                mode = TransportMode.BLE_GATT,
                stage = ConnectionStage.ENABLING_NOTIFICATIONS,
                deviceName = bleTargetName,
            )

            gatt.setCharacteristicNotification(txChar, true)
            val cccd = txChar.getDescriptor(ScaleUuids.CCCD_UUID)
            if (cccd == null) {
                finalizeBleConnected(gatt)
                return
            }
            val enableValue = if ((txChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            }
            val started = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(cccd, enableValue) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = enableValue
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
            }.getOrDefault(false)
            if (!started) {
                Log.w(TAG, "CCCD writeDescriptor() failed to start")
                handleFatalBleServiceFailure(gatt, ScaleErrorReason.CONNECT_FAILED)
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            if (descriptor.uuid != ScaleUuids.CCCD_UUID) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                finalizeBleConnected(gatt)
            } else {
                Log.w(TAG, "CCCD onDescriptorWrite failed status=$status")
                handleFatalBleServiceFailure(gatt, ScaleErrorReason.CONNECT_FAILED)
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (characteristic.uuid == ScaleUuids.BLE_RX_WRITE_UUID) {
                completePendingBleWrite(status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                characteristic.uuid == ScaleUuids.BLE_TX_NOTIFY_UUID
            ) {
                characteristic.value?.let { processChunk(it, it.size) }
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (characteristic.uuid == ScaleUuids.BLE_TX_NOTIFY_UUID) {
                processChunk(value, value.size)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun finalizeBleConnected(gatt: BluetoothGatt) {
        val ok = synchronized(gattLock) {
            if (bleGatt !== gatt || bleUserDisconnect) return@synchronized false
            bleReady = true
            true
        }
        if (!ok) return
        // Request high connection priority (11.25-15ms interval) for jitter-free 20 Hz telemetry.
        runCatching { gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
        val resolvedName = runCatching { gatt.device.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: bleTargetName
            ?: DiscoveredScaleDevice.TARGET_HARDWARE_NAME
        Log.i(TAG, "BLE ready & notifications enabled for ${gatt.device.address} (mtu=$bleMtu)")
        markConnected(resolvedName, gatt.device.address, TransportMode.BLE_GATT, mtu = bleMtu)
    }

    @SuppressLint("MissingPermission")
    private fun handleFatalBleServiceFailure(gatt: BluetoothGatt, reason: ScaleErrorReason) {
        bleUserDisconnect = true
        cancelBleSubJobs()
        stopWatchdog()
        synchronized(gattLock) {
            bleReady = false
            bleRxChar = null
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
            if (bleGatt === gatt) bleGatt = null
        }
        _connectionState.value = ScaleConnectionState.Error(reason)
    }

    private fun markConnected(name: String, address: String, mode: TransportMode, mtu: Int?) {
        val norm = DeviceDiscoveryRegistry.normalizeMac(address) ?: address
        registry.setActiveAddress(norm)
        registry.setPreferredAddress(norm)
        _discoveredDevices.value = registry.snapshot()
        _lastConnectedDevice.value = LastConnectedScale(norm, name, mode)
        lastFrameAtMs.set(System.currentTimeMillis())
        frameWindowCount.set(0L)
        _diagnostics.value = LinkDiagnostics(
            negotiatedMtu = mtu,
            packetsPerSecond = 0,
            lastFrameAtMs = 0L,
            isStreamStale = false,
            droppedFrames = _droppedFrames.value,
        )
        _connectionState.value = ScaleConnectionState.Connected(
            deviceName = name,
            address = norm,
            mode = mode,
            mtu = mtu,
        )
        startWatchdog()
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(1_000L)
                val pps = frameWindowCount.getAndSet(0L).toInt()
                val lastAt = lastFrameAtMs.get()
                val stale = lastAt > 0L && (System.currentTimeMillis() - lastAt) >= STREAM_STALE_MS
                _diagnostics.value = LinkDiagnostics(
                    negotiatedMtu = if (_connectionState.value is ScaleConnectionState.Connected &&
                        (_connectionState.value as ScaleConnectionState.Connected).mode == TransportMode.BLE_GATT
                    ) {
                        bleMtu
                    } else {
                        null
                    },
                    packetsPerSecond = pps,
                    lastFrameAtMs = lastAt,
                    isStreamStale = stale,
                    droppedFrames = _droppedFrames.value,
                )
            }
        }
    }

    private fun stopWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = null
    }

    @SuppressLint("MissingPermission")
    override suspend fun sendCommand(command: ScaleCommand): Boolean {
        val nowMs = System.currentTimeMillis()
        if (commandCoalescer.evaluate(command, nowMs) == CommandDispatchDecision.COALESCED_DUPLICATE) {
            Log.d(TAG, "Coalesced duplicate TX CMD: ${command::class.java.simpleName}")
            return true
        }
        val payloadStr = ScaleProtocolCodec.encodeCommand(command)
        Log.i(TAG, "TX CMD: ${payloadStr.trim()}")
        val payload = payloadStr.toByteArray(Charsets.UTF_8)

        return withContext(Dispatchers.IO) {
            txMutex.withLock {
                val out = synchronized(socketLock) { sppOutput }
                if (out != null) {
                    return@withLock runCatching {
                        out.write(payload)
                        out.flush()
                        true
                    }.onFailure { err ->
                        Log.w(TAG, "SPP write failed: ${err.message}")
                    }.getOrDefault(false)
                }

                val pair = synchronized(gattLock) {
                    if (!bleReady) null else {
                        val g = bleGatt
                        val r = bleRxChar
                        if (g != null && r != null) Triple(g, r, bleMtu) else null
                    }
                } ?: return@withLock false

                val (gatt, rx, mtu) = pair
                val chunks = BlePacketChunker.chunk(payload, mtu)
                val canNoResp = (rx.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                val writeType = if (canNoResp) {
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                } else {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                }
                val perChunkTimeoutMs = if (canNoResp) 450L else 1_500L

                for (chunk in chunks) {
                    val deferred = CompletableDeferred<Boolean>()
                    bleWriteDeferred = deferred
                    val started = runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeCharacteristic(rx, chunk, writeType) == BluetoothStatusCodes.SUCCESS
                        } else {
                            @Suppress("DEPRECATION")
                            rx.writeType = writeType
                            @Suppress("DEPRECATION")
                            rx.value = chunk
                            @Suppress("DEPRECATION")
                            gatt.writeCharacteristic(rx)
                        }
                    }.onFailure { err ->
                        Log.w(TAG, "BLE writeCharacteristic threw: ${err.message}")
                    }.getOrDefault(false)

                    if (!started) {
                        bleWriteDeferred = null
                        return@withLock false
                    }

                    val ackOk = withTimeoutOrNull(perChunkTimeoutMs) { deferred.await() }
                    bleWriteDeferred = null
                    // If NO_RESPONSE callback did not arrive in time on a quirk ROM, avoid failing the whole command.
                    if (ackOk == false) {
                        return@withLock false
                    }
                }
                true
            }
        }
    }

    private fun completePendingBleWrite(success: Boolean) {
        bleWriteDeferred?.complete(success)
    }

    override fun disconnect() {
        registry.setActiveAddress(null)
        disconnectInternal(ScaleConnectionState.Disconnected)
        _discoveredDevices.value = registry.snapshot()
    }

    @SuppressLint("MissingPermission")
    private fun disconnectInternal(targetState: ScaleConnectionState) {
        bleUserDisconnect = true
        bleTargetAddress = null
        bleTargetName = null
        bleReconnectAttempt = 0
        cancelBleSubJobs()
        stopWatchdog()
        completePendingBleWrite(false)
        activeJob?.cancel()
        activeJob = null
        closeSppQuietly()
        synchronized(gattLock) {
            bleReady = false
            bleRxChar = null
            bleGatt?.let { gatt ->
                runCatching { gatt.disconnect() }
                runCatching { gatt.close() }
            }
            bleGatt = null
        }
        reassembler.reset()
        _diagnostics.value = LinkDiagnostics(droppedFrames = _droppedFrames.value)
        _connectionState.value = targetState
    }

    private fun cancelBleSubJobs() {
        mtuFallbackJob?.cancel()
        mtuFallbackJob = null
        serviceDiscoverJob?.cancel()
        serviceDiscoverJob = null
    }

    override fun release() {
        stopDiscovery()
        disconnect()
        unregisterSystemStateReceiver()
    }

    private fun closeSppQuietly() {
        synchronized(socketLock) {
            runCatching { pendingSppSocket?.close() }
            pendingSppSocket = null
            runCatching { sppOutput?.close() }
            runCatching { sppSocket?.close() }
            sppOutput = null
            sppSocket = null
        }
    }

    private fun registerSystemStateReceiver() {
        if (systemReceiverRegistered) return
        runCatching {
            val filter = IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            }
            registerExportedReceiver(systemStateReceiver, filter)
            systemReceiverRegistered = true
        }.onFailure { err ->
            Log.w(TAG, "Failed to register BT system receiver: ${err.message}")
        }
    }

    private fun unregisterSystemStateReceiver() {
        if (!systemReceiverRegistered) return
        runCatching { appContext.unregisterReceiver(systemStateReceiver) }
        systemReceiverRegistered = false
    }

    // Used exclusively for Android protected Bluetooth system broadcasts (ACTION_STATE_CHANGED, ACTION_BOND_STATE_CHANGED, ACTION_FOUND, ACTION_DISCOVERY_FINISHED).
    private fun registerExportedReceiver(receiver: BroadcastReceiver, filter: IntentFilter) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            appContext.registerReceiver(receiver, filter)
        }
    }

    private fun extractBluetoothDevice(intent: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    private fun processChunk(bytes: ByteArray, length: Int) {
        for (line in reassembler.feed(bytes, length)) {
            ScaleProtocolCodec.parsePacket(line).fold(
                onSuccess = { packet ->
                    lastFrameAtMs.set(System.currentTimeMillis())
                    when (packet) {
                        is ScalePacket.Telemetry -> {
                            frameWindowCount.incrementAndGet()
                            _telemetry.tryEmit(packet.frame)
                            val now = System.currentTimeMillis()
                            if (now - lastTelemetryLogMs >= 2_000L) {
                                lastTelemetryLogMs = now
                                Log.i(
                                    TAG,
                                    "RX TELEMETRY w=${packet.frame.weightGrams}g t=${packet.frame.temperatureCelsius} st=${packet.frame.isStable}",
                                )
                            }
                        }
                        is ScalePacket.Ack -> {
                            Log.i(TAG, "RX ACK: ${packet.ack}")
                            _lastAck.value = packet.ack
                            _acks.tryEmit(packet.ack)
                        }
                    }
                },
                onFailure = { err ->
                    _droppedFrames.update { it + 1L }
                    Log.w(TAG, "Dropped frame (${err.message}): $line")
                },
            )
        }
    }

    private companion object {
        const val TAG = "ScaleTransport"
        const val STREAM_STALE_MS = 3_500L
    }
}
