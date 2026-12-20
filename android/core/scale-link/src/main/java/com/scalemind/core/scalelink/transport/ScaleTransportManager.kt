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
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import com.scalemind.core.scalelink.permissions.BluetoothPermissionHelper
import com.scalemind.core.scalelink.protocol.AckFrame
import com.scalemind.core.scalelink.protocol.FilterPreset
import com.scalemind.core.scalelink.protocol.LineStreamReassembler
import com.scalemind.core.scalelink.protocol.LoadCellType
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.scalelink.protocol.ScalePacket
import com.scalemind.core.scalelink.protocol.ScaleProtocolCodec
import com.scalemind.core.scalelink.protocol.TelemetryFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.sin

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

    fun isBluetoothAvailable(): Boolean
    fun isBluetoothEnabled(): Boolean
    fun hasBluetoothPermissions(): Boolean
    fun refreshBondedDevices()
    fun startDiscovery(timeoutMs: Long = 12_000L)
    fun stopDiscovery()
    fun connectSpp(macAddress: String)
    fun connectBle(macAddress: String)
    fun startSimulatedStream(probeConnected: Boolean = true)
    fun startSimulatedScenario(scenario: SimulationScenario, probeConnected: Boolean = true) {}
    fun disconnect()
    suspend fun sendCommand(command: ScaleCommand): Boolean
}

class ScaleTransportManager(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ScaleRepository {

    private val appContext = context.applicationContext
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

    private val reassembler = LineStreamReassembler()
    private val txMutex = Mutex()
    private val socketLock = Any()
    private var activeJob: Job? = null
    private var scanJob: Job? = null
    private var mtuFallbackJob: Job? = null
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
    private var classicReceiverRegistered = false

    @Volatile
    private var bleUserDisconnect = false

    @Volatile
    private var bleReconnectAttempt = 0

    @Volatile
    private var bleTargetAddress: String? = null

    @Volatile
    private var simTareOffset = 0f

    @Volatile
    private var currentSimRawMass = 125.40f

    @Volatile
    private var activeSimScenario = SimulationScenario.STATIC_WEIGHT

    private val _simulationScenario = MutableStateFlow(SimulationScenario.STATIC_WEIGHT)
    val simulationScenario: StateFlow<SimulationScenario> = _simulationScenario.asStateFlow()

    @Volatile
    private var simTempOffset = 0f

    @Volatile
    private var simCalibrated = true

    @Volatile
    private var simScaleFactor = 421.3520f

    @Volatile
    private var simZeroOffset = 10240L

    @Volatile
    private var simCalFlags = 3

    @Volatile
    private var simCalCount = 2

    @Volatile
    private var simNvsStatus = "OK"

    @Volatile
    private var simLoadCellType = LoadCellType.BAR_STANDARD

    @Volatile
    private var simFilterPreset = FilterPreset.BALANCED

    @Volatile
    private var simCapacityG = 5000f

    @Volatile
    private var simReadabilityG = 0.02f

    @Volatile
    private var simAztG = 0.08f

    @Volatile
    private var simDeadbandG = 0.05f

    @Volatile
    private var simKTemp = 0.0f

    @Volatile
    private var simOverloadPct = 105f

    @Volatile
    private var simMvPerV = 1.0f

    @Volatile
    private var simRefMassG = 500f

    @Volatile
    private var simProbeEnabled = true

    @Volatile
    private var simStreamRateHz = 20

    @Volatile
    private var simStartedAtMs = System.currentTimeMillis()

    @Volatile
    private var lastTelemetryLogMs = 0L

    override fun isBluetoothAvailable(): Boolean = bluetoothAdapter != null

    override fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    override fun hasBluetoothPermissions(): Boolean = BluetoothPermissionHelper.hasAllPermissions(appContext)

    @SuppressLint("MissingPermission")
    override fun refreshBondedDevices() {
        val adapter = bluetoothAdapter ?: return
        if (!hasBluetoothPermissions()) return
        runCatching {
            adapter.bondedDevices?.forEach { dev ->
                registry.upsert(
                    DiscoveredScaleDevice(
                        name = dev.name ?: "Paired Device",
                        address = dev.address,
                        isPaired = true,
                        supportsBle = dev.type == BluetoothDevice.DEVICE_TYPE_LE || dev.type == BluetoothDevice.DEVICE_TYPE_DUAL,
                        supportsClassic = dev.type == BluetoothDevice.DEVICE_TYPE_CLASSIC || dev.type == BluetoothDevice.DEVICE_TYPE_DUAL || dev.type == BluetoothDevice.DEVICE_TYPE_UNKNOWN,
                    )
                )
            }
            _discoveredDevices.value = registry.snapshot()
        }
    }

    private val classicDiscoveryReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
                    if (device != null && !device.address.isNullOrBlank()) {
                        val name = runCatching { device.name }.getOrNull() ?: "Unknown Device"
                        _discoveredDevices.value = registry.upsert(
                            DiscoveredScaleDevice(
                                name = name,
                                address = device.address,
                                isPaired = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false),
                                rssi = if (rssi == Short.MIN_VALUE.toInt()) null else rssi,
                                supportsClassic = true,
                            )
                        )
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    // BLE scan may still be running until scanJob timeout
                }
            }
        }
    }

    private val bleScanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val dev = result.device ?: return
            val name = result.scanRecord?.deviceName ?: runCatching { dev.name }.getOrNull() ?: "Unknown Device"
            _discoveredDevices.value = registry.upsert(
                DiscoveredScaleDevice(
                    name = name,
                    address = dev.address,
                    isPaired = runCatching { dev.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false),
                    rssi = result.rssi,
                    supportsBle = true,
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    override fun startDiscovery(timeoutMs: Long) {
        val adapter = bluetoothAdapter ?: run {
            _connectionState.value = ScaleConnectionState.Error("Bluetooth adapter unavailable")
            return
        }
        if (!hasBluetoothPermissions()) {
            _connectionState.value = ScaleConnectionState.Error("Bluetooth permission required")
            return
        }
        if (!adapter.isEnabled) {
            _connectionState.value = ScaleConnectionState.Error("Bluetooth is turned off")
            return
        }

        stopDiscovery()
        registry.clearUnpaired()
        refreshBondedDevices()

        _isScanning.value = true
        runCatching {
            if (!classicReceiverRegistered) {
                val filter = IntentFilter().apply {
                    addAction(BluetoothDevice.ACTION_FOUND)
                    addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appContext.registerReceiver(classicDiscoveryReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    appContext.registerReceiver(classicDiscoveryReceiver, filter)
                }
                classicReceiverRegistered = true
            }
            if (adapter.isDiscovering) adapter.cancelDiscovery()
            adapter.startDiscovery()
        }

        runCatching {
            val scanner = adapter.bluetoothLeScanner
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner?.startScan(null, settings, bleScanCallback)
        }

        scanJob = scope.launch {
            delay(timeoutMs)
            stopDiscovery()
        }
    }

    @SuppressLint("MissingPermission")
    override fun stopDiscovery() {
        scanJob?.cancel()
        scanJob = null
        val adapter = bluetoothAdapter
        if (adapter != null && hasBluetoothPermissions()) {
            runCatching {
                if (adapter.isDiscovering) adapter.cancelDiscovery()
            }
            runCatching {
                adapter.bluetoothLeScanner?.stopScan(bleScanCallback)
            }
        }
        if (classicReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(classicDiscoveryReceiver) }
            classicReceiverRegistered = false
        }
        _isScanning.value = false
    }

    @SuppressLint("MissingPermission")
    override fun connectSpp(macAddress: String) {
        stopDiscovery()
        disconnect()
        val adapter = bluetoothAdapter ?: run {
            _connectionState.value = ScaleConnectionState.Error("Bluetooth adapter unavailable")
            return
        }
        if (!hasBluetoothPermissions()) {
            _connectionState.value = ScaleConnectionState.Error("Bluetooth permission required")
            return
        }
        activeJob = scope.launch {
            var attempt = 0
            while (isActive) {
                attempt++
                _connectionState.value = ScaleConnectionState.Connecting(macAddress, TransportMode.SPP_CLASSIC)
                val result = runCatching {
                    if (adapter.isDiscovering) adapter.cancelDiscovery()
                    val device = adapter.getRemoteDevice(macAddress)
                    runSppSession(device)
                }
                if (!isActive) break
                val delayMs = ReconnectBackoffPolicy.delayForAttemptMs(attempt)
                val errMsg = result.exceptionOrNull()?.message
                Log.w(TAG, "SPP attempt #$attempt ended (err=$errMsg), retrying in ${delayMs}ms")
                _connectionState.value = ScaleConnectionState.Reconnecting(attempt, delayMs)
                if (result.isSuccess) attempt = 0
                delay(delayMs)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun runSppSession(device: BluetoothDevice) {
        Log.i(TAG, "Opening SPP session to ${device.address} (${device.name})")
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
        Log.i(TAG, "SPP connected to ${device.address}")
        _connectionState.value = ScaleConnectionState.Connected(
            deviceName = device.name ?: "SmartScale-SPP",
            address = device.address,
            mode = TransportMode.SPP_CLASSIC,
        )

        val buf = ByteArray(256)
        val input = socket.inputStream
        try {
            while (currentCoroutineContext().isActive) {
                val read = input.read(buf)
                if (read < 0) break
                processChunk(buf, read)
            }
        } finally {
            closeSppQuietly()
        }
    }

    @SuppressLint("MissingPermission")
    private fun openSppSocketWithFallback(device: BluetoothDevice): BluetoothSocket {
        val secure = device.createRfcommSocketToServiceRecord(ScaleUuids.SPP_UUID)
        synchronized(socketLock) { pendingSppSocket = secure }
        return try {
            secure.connect()
            secure
        } catch (primaryErr: IOException) {
            runCatching { secure.close() }
            synchronized(socketLock) { pendingSppSocket = null }
            Log.w(TAG, "Secure SPP failed (${primaryErr.message}), trying insecure RFCOMM")
            val insecure = device.createInsecureRfcommSocketToServiceRecord(ScaleUuids.SPP_UUID)
            synchronized(socketLock) { pendingSppSocket = insecure }
            try {
                insecure.connect()
                insecure
            } catch (secErr: IOException) {
                runCatching { insecure.close() }
                synchronized(socketLock) { pendingSppSocket = null }
                throw secErr
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun connectBle(macAddress: String) {
        stopDiscovery()
        disconnect()
        val adapter = bluetoothAdapter ?: run {
            _connectionState.value = ScaleConnectionState.Error("Bluetooth adapter unavailable")
            return
        }
        if (!hasBluetoothPermissions()) {
            _connectionState.value = ScaleConnectionState.Error("Bluetooth permission required")
            return
        }
        bleUserDisconnect = false
        bleReconnectAttempt = 0
        bleTargetAddress = macAddress
        openBleGatt(adapter, macAddress)
    }

    @SuppressLint("MissingPermission")
    private fun openBleGatt(adapter: BluetoothAdapter, macAddress: String) {
        _connectionState.value = ScaleConnectionState.Connecting(macAddress, TransportMode.BLE_GATT)
        val device = adapter.getRemoteDevice(macAddress)
        reassembler.reset()
        bleGatt?.let { runCatching { it.close() } }
        bleGatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(appContext, false, gattCallback)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                bleReconnectAttempt = 0
                _connectionState.value = ScaleConnectionState.Connected(
                    deviceName = runCatching { gatt.device.name }.getOrNull() ?: "SmartScale-BLE",
                    address = gatt.device.address,
                    mode = TransportMode.BLE_GATT,
                )
                mtuFallbackJob?.cancel()
                val mtuRequested = runCatching { gatt.requestMtu(128) }.getOrDefault(false)
                if (!mtuRequested) {
                    gatt.discoverServices()
                } else {
                    mtuFallbackJob = scope.launch {
                        delay(1_500L)
                        if (isActive && bleGatt === gatt && bleRxChar == null) {
                            Log.w(TAG, "MTU callback timeout; falling back to discoverServices()")
                            runCatching { gatt.discoverServices() }
                        }
                    }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                mtuFallbackJob?.cancel()
                mtuFallbackJob = null
                bleRxChar = null
                runCatching {
                    if (newState == BluetoothProfile.STATE_CONNECTED) gatt.disconnect()
                    gatt.close()
                }
                if (bleGatt === gatt) bleGatt = null

                val target = bleTargetAddress
                val adapter = bluetoothAdapter
                if (!bleUserDisconnect && target != null && adapter != null) {
                    bleReconnectAttempt++
                    val delayMs = ReconnectBackoffPolicy.delayForAttemptMs(bleReconnectAttempt)
                    _connectionState.value = ScaleConnectionState.Reconnecting(bleReconnectAttempt, delayMs)
                    activeJob?.cancel()
                    activeJob = scope.launch {
                        delay(delayMs)
                        if (isActive && !bleUserDisconnect) {
                            openBleGatt(adapter, target)
                        }
                    }
                } else {
                    _connectionState.value = ScaleConnectionState.Disconnected
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            mtuFallbackJob?.cancel()
            mtuFallbackJob = null
            gatt.discoverServices()
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            val service = gatt.getService(ScaleUuids.BLE_SERVICE_UUID) ?: return
            bleRxChar = service.getCharacteristic(ScaleUuids.BLE_RX_WRITE_UUID)
            val txChar = service.getCharacteristic(ScaleUuids.BLE_TX_NOTIFY_UUID) ?: return
            gatt.setCharacteristicNotification(txChar, true)
            val cccd = txChar.getDescriptor(ScaleUuids.CCCD_UUID) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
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

    override fun startSimulatedStream(probeConnected: Boolean) {
        startSimulatedScenario(SimulationScenario.STATIC_WEIGHT, probeConnected)
    }

    override fun startSimulatedScenario(scenario: SimulationScenario, probeConnected: Boolean) {
        disconnect()
        simProbeEnabled = probeConnected
        simStreamRateHz = 20
        simStartedAtMs = System.currentTimeMillis()
        activeSimScenario = scenario
        _simulationScenario.value = scenario
        simTareOffset = 0f
        currentSimRawMass = if (scenario == SimulationScenario.STATIC_WEIGHT) 125.40f else 0f
        val suffix = when (scenario) {
            SimulationScenario.STATIC_WEIGHT -> "20Hz"
            SimulationScenario.POUR_OVER_V60 -> "V60 Sim"
            SimulationScenario.ESPRESSO_SHOT -> "ESP Sim"
            SimulationScenario.THERMAL_RUNAWAY -> "Thermal Sim"
        }
        _connectionState.value = ScaleConnectionState.Connected(
            deviceName = "SmartScale-Sim ($suffix)",
            address = "00:11:22:33:44:55",
            mode = TransportMode.SIMULATED,
        )
        activeJob = scope.launch {
            var tick = 0L
            while (isActive) {
                val periodMs = when (simStreamRateHz) {
                    5 -> 200L
                    10 -> 100L
                    else -> 50L
                }
                val ts = tick * periodMs
                val sample = BaristaSimulationGenerator.sample(activeSimScenario, tick)
                currentSimRawMass = sample.rawMassGrams
                val netMass = sample.rawMassGrams - simTareOffset
                val stable = if (sample.isStable) 1 else 0
                val tempPart = if (simProbeEnabled) {
                    String.format(Locale.US, "%.1f", sample.temperatureCelsius + simTempOffset)
                } else {
                    "null"
                }
                val prefix = String.format(
                    Locale.US,
                    "{\"w\":%.2f,\"t\":%s,\"st\":%d,\"ts\":%d",
                    netMass,
                    tempPart,
                    stable,
                    ts,
                )
                val cs = ScaleProtocolCodec.computeXorChecksum(prefix)
                val frameBytes = "$prefix,\"cs\":\"$cs\"}\r\n".toByteArray(Charsets.UTF_8)
                processChunk(frameBytes, frameBytes.size)
                tick++
                delay(periodMs)
            }
        }
    }

    fun setSimulatedProbeConnected(connected: Boolean) {
        simProbeEnabled = connected
    }

    @SuppressLint("MissingPermission")
    override suspend fun sendCommand(command: ScaleCommand): Boolean {
        val state = _connectionState.value
        if (state is ScaleConnectionState.Connected && state.mode == TransportMode.SIMULATED) {
            when (command) {
                ScaleCommand.Tare -> simTareOffset = currentSimRawMass
                ScaleCommand.CalibrateZero -> {
                    simTareOffset = currentSimRawMass
                    simZeroOffset = (currentSimRawMass * simScaleFactor).toLong() + 10240L
                    simCalFlags = simCalFlags or 1
                    simCalCount++
                    simNvsStatus = "OK"
                }
                is ScaleCommand.Calibrate -> {
                    simScaleFactor = 421.3520f
                    simRefMassG = command.referenceGrams
                    simCalibrated = true
                    simCalFlags = simCalFlags or 2
                    simCalCount++
                    simNvsStatus = "OK"
                }
                is ScaleCommand.CalibrateTemperature -> {
                    simTempOffset = command.referenceCelsius - 92.5f
                    simCalFlags = simCalFlags or 4
                    simCalCount++
                    simNvsStatus = "OK"
                }
                is ScaleCommand.SetLoadCellConfig -> {
                    simLoadCellType = command.type
                    simCapacityG = command.capacityGrams.coerceIn(50f, 500_000f)
                    if (command.usePresetDefaults) {
                        simReadabilityG = command.type.defaultReadabilityG
                        simAztG = command.type.defaultAztG
                        simDeadbandG = command.type.defaultDeadbandG
                        simMvPerV = command.type.defaultMvPerV
                    }
                    command.filterPreset?.let { simFilterPreset = it }
                    command.readabilityGrams?.let { simReadabilityG = it }
                    command.aztBandGrams?.let { simAztG = it }
                    command.zeroDeadbandGrams?.let { simDeadbandG = it }
                    command.thermalDriftCoeff?.let { simKTemp = it }
                    command.overloadPct?.let { simOverloadPct = it }
                    command.ratedMvPerV?.let { simMvPerV = it }
                    simNvsStatus = "OK"
                }
                ScaleCommand.FactoryReset -> {
                    simTareOffset = 0f
                    simTempOffset = 0f
                    simCalibrated = false
                    simScaleFactor = 420.0f
                    simZeroOffset = 0L
                    simCalFlags = 0
                    simCalCount = 0
                    simNvsStatus = "DEFAULTS"
                    simLoadCellType = LoadCellType.BAR_STANDARD
                    simFilterPreset = FilterPreset.BALANCED
                    simCapacityG = 5000f
                    simReadabilityG = 0.02f
                    simAztG = 0.08f
                    simDeadbandG = 0.05f
                    simKTemp = 0.0f
                }
                is ScaleCommand.StreamRate -> {
                    simStreamRateHz = ScaleProtocolCodec.normalizeStreamRateHz(command.hz)
                }
                ScaleCommand.CalStatus, ScaleCommand.SysInfo, ScaleCommand.Ping, is ScaleCommand.LedPulse, is ScaleCommand.OtaBegin, ScaleCommand.OtaConfirm -> Unit
            }
            val cmdName = when (command) {
                ScaleCommand.Tare -> "TARE"
                ScaleCommand.CalibrateZero -> "CAL_ZERO"
                is ScaleCommand.Calibrate -> "CAL"
                is ScaleCommand.CalibrateTemperature -> "CAL_TEMP"
                ScaleCommand.CalStatus -> "CAL_STATUS"
                is ScaleCommand.SetLoadCellConfig -> "SET_LOADCELL"
                ScaleCommand.FactoryReset -> "FACTORY_RESET"
                ScaleCommand.SysInfo -> "SYS_INFO"
                ScaleCommand.Ping -> "PING"
                is ScaleCommand.StreamRate -> "STREAM_RATE"
                is ScaleCommand.LedPulse -> "LED_PULSE"
                is ScaleCommand.OtaBegin -> "OTA_BEGIN"
                ScaleCommand.OtaConfirm -> "OTA_CONFIRM"
            }
            val nowMs = System.currentTimeMillis()
            val ack = AckFrame(
                command = cmdName,
                ok = true,
                firmwareVersion = "1.2.0-sim",
                calibrated = simCalibrated,
                partition = "ota_0",
                scaleFactor = simScaleFactor,
                zeroOffset = simZeroOffset,
                tempOffsetCelsius = simTempOffset,
                hx711Ready = true,
                rawAdc = simZeroOffset + ((currentSimRawMass - simTareOffset) * simScaleFactor).toLong(),
                tempOk = simProbeEnabled,
                rateHz = simStreamRateHz,
                heapFreeBytes = 196_608L,
                uptimeSeconds = ((nowMs - simStartedAtMs) / 1000L).coerceAtLeast(0L),
                nvsStatus = simNvsStatus,
                calFlags = simCalFlags,
                calCount = simCalCount,
                loadCellType = simLoadCellType.wireId,
                filterPreset = simFilterPreset.wireId,
                capacityGrams = simCapacityG,
                readabilityGrams = simReadabilityG,
                aztBandGrams = simAztG,
                zeroDeadbandGrams = simDeadbandG,
                thermalDriftCoeff = simKTemp,
                tempCalRef = 25.0f,
                overloadPct = simOverloadPct,
                ratedMvPerV = simMvPerV,
                refMassGrams = simRefMassG,
                spsHz = 80.0f,
                noiseRmsGrams = 0.004f,
                p2pAdc = 18L,
                overload = kotlin.math.abs(currentSimRawMass - simTareOffset) >= simCapacityG * (simOverloadPct / 100f),
                saturated = false,
                timestampMs = nowMs,
            )
            _lastAck.value = ack
            _acks.tryEmit(ack)
            return true
        }

        val payloadStr = ScaleProtocolCodec.encodeCommand(command)
        Log.i(TAG, "TX CMD: ${payloadStr.trim()}")
        val payload = payloadStr.toByteArray(Charsets.UTF_8)

        return withContext(Dispatchers.IO) {
            txMutex.withLock {
                sppOutput?.let { out ->
                    return@withLock runCatching {
                        out.write(payload)
                        out.flush()
                        true
                    }.getOrDefault(false)
                }

                val gatt = bleGatt
                val rx = bleRxChar
                if (gatt != null && rx != null) {
                    return@withLock runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeCharacteristic(rx, payload, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS
                        } else {
                            @Suppress("DEPRECATION")
                            rx.value = payload
                            @Suppress("DEPRECATION")
                            gatt.writeCharacteristic(rx)
                        }
                    }.getOrDefault(false)
                }
                false
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun disconnect() {
        bleUserDisconnect = true
        bleTargetAddress = null
        mtuFallbackJob?.cancel()
        mtuFallbackJob = null
        activeJob?.cancel()
        activeJob = null
        closeSppQuietly()
        bleGatt?.let { gatt ->
            runCatching {
                gatt.disconnect()
                gatt.close()
            }
        }
        bleGatt = null
        bleRxChar = null
        simStreamRateHz = 20
        reassembler.reset()
        _connectionState.value = ScaleConnectionState.Disconnected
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

    private fun processChunk(bytes: ByteArray, length: Int) {
        for (line in reassembler.feed(bytes, length)) {
            ScaleProtocolCodec.parsePacket(line).fold(
                onSuccess = { packet ->
                    when (packet) {
                        is ScalePacket.Telemetry -> {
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
    }
}
