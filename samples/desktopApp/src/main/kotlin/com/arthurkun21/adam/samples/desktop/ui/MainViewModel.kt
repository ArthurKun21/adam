package com.arthurkun21.adam.samples.desktop.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.malinskiy.adam.AndroidDebugBridgeClientFactory
import com.malinskiy.adam.Const
import com.malinskiy.adam.interactor.StartAdbInteractor
import com.malinskiy.adam.log.AdamLogging
import com.malinskiy.adam.request.SerialTarget
import com.malinskiy.adam.request.device.DeviceState
import com.malinskiy.adam.request.device.ListDevicesRequest
import com.malinskiy.adam.request.framebuffer.BufferedImageScreenCaptureAdapter
import com.malinskiy.adam.request.framebuffer.ScreenCaptureRequest
import com.malinskiy.adam.request.logcat.LogcatBuffer
import com.malinskiy.adam.request.logcat.LogcatReadMode
import com.malinskiy.adam.request.logcat.LogcatSinceFormat
import com.malinskiy.adam.request.logcat.SyncLogcatRequest
import com.malinskiy.adam.request.misc.ConnectDeviceRequest
import com.malinskiy.adam.request.misc.Device
import com.malinskiy.adam.request.misc.DisconnectDeviceRequest
import com.malinskiy.adam.request.misc.PairDeviceRequest
import com.malinskiy.adam.request.misc.ReconnectRequest
import com.malinskiy.adam.request.shell.v1.ShellCommandRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal class MainViewModel : ViewModel() {
    private val adbClient = AndroidDebugBridgeClientFactory().apply {
        connectTimeout = 5.seconds
        idleTimeout = 15.seconds
    }.build()

    private var devicePollingJob: Job? = null
    private val log = AdamLogging.logger {}
    private val state = MutableStateFlow(MainScreenState())
    val uiState: StateFlow<MainScreenState> = state.asStateFlow()

    fun onAdbHostChanged(value: String) = state.update { it.copy(host = value) }
    fun onPairingHostChanged(value: String) = state.update { it.copy(pairingHost = value) }
    fun onPairingCodeChanged(value: String) = state.update { it.copy(pairingCode = value) }
    fun onCommandChanged(command: String) = state.update { it.copy(command = command) }
    fun onSnackbarShown() = state.update { it.copy(snackbarMessage = null) }
    fun updateSerial(serial: String) = state.update { it.copy(deviceSerial = serial) }

    fun onAdbPortChanged(value: String) {
        if (value.all(Char::isDigit)) state.update { it.copy(port = value) }
    }

    fun onPairingPortChanged(value: String) {
        if (value.all(Char::isDigit)) state.update { it.copy(pairingPort = value) }
    }

    fun connect() {
        val (host, port) = deviceEndpoint() ?: return
        runAction(
            "Connection",
            "Connecting to ADB device at $host:$port",
            onFailure = {
                devicePollingJob?.cancel()
                state.update { it.copy(connectionStatus = "Not connected", isConnected = false, deviceSerial = null) }
            },
        ) {
            ensureAdbServerStarted()
            val output = withAdbTimeout("connecting ADB device at $host:$port") {
                adbClient.execute(ConnectDeviceRequest(host, port))
            }
            log.info { "ADB connect output: $output" }
            check(!output.startsWith("failed", ignoreCase = true)) { output }
            val serial = refreshDevices()
            startDevicePolling()
            "Connected to $host:$port; device ${serial ?: "not found"}"
        }
    }

    fun reconnect() {
        val serial = state.value.deviceSerial
        runAction("Reconnect", "Reconnecting ${serial ?: "first available ADB device"}") {
            ensureAdbServerStarted()
            val output = withAdbTimeout("reconnecting ADB device") {
                val request = if (serial == null) {
                    ReconnectRequest()
                } else {
                    ReconnectRequest(reconnectTarget = Device, target = SerialTarget(serial))
                }
                adbClient.execute(request)
            }
            refreshDevices()
            startDevicePolling()
            "Reconnect requested: $output"
        }
    }

    fun disconnect() {
        val (host, port) = deviceEndpoint() ?: return
        runAction("Disconnect", "Disconnecting ADB device at $host:$port") {
            ensureAdbServerStarted()
            val output = withAdbTimeout("disconnecting ADB device") {
                adbClient.execute(DisconnectDeviceRequest(host, port))
            }
            if (refreshDevices() == null) state.update { it.copy(isConnected = false) }
            "Disconnected $host:$port: $output"
        }
    }

    fun pair() {
        val current = state.value
        val host = current.pairingHost.trim()
        val port = current.pairingPortNumber
        val code = current.pairingCode.trim()
        if (host.isEmpty()) return invalid("Pairing host is required", "Enter a pairing host")
        if (port == null) return invalid("Pairing port is required", "Enter the pairing port shown on the device")
        if (code.isEmpty()) return invalid("Pairing code is required", "Enter the pairing code shown on the device")
        val address = "$host:$port"
        runAction("Pairing", "Pairing ADB device at $address") {
            ensureAdbServerStarted()
            val output = withAdbTimeout("pairing ADB device") {
                adbClient.execute(PairDeviceRequest(address, code))
            }
            "Pairing result: $output"
        }
    }

    fun takeScreenshot() = runAction("Screenshot") {
        val serial = selectedSerial()
        val screenshot = withAdbTimeout("capturing screenshot", 30.seconds) {
            val image = adbClient.execute(ScreenCaptureRequest(BufferedImageScreenCaptureAdapter()), serial)
            val output = ByteArrayOutputStream()
            check(ImageIO.write(image, "png", output)) { "No PNG image writer is available" }
            output.toByteArray()
        }
        state.update { it.copy(screenshot = screenshot) }
        "Screenshot captured"
    }

    fun executeCommand() = runAction("Command", onFailure = { state.update { it.copy(commandOutput = "") } }) {
        val command = state.value.command
        val serial = selectedSerial()
        val result = withAdbTimeout("executing shell command") {
            adbClient.execute(ShellCommandRequest(command), serial)
        }
        if (result.exitCode != 0) log.warn { "Shell command exited with code ${result.exitCode}: $command" }
        state.update { it.copy(commandOutput = "${result.output}\nExit code: ${result.exitCode}") }
        "Command executed"
    }

    fun fetchLogcat() = runAction("Logcat", onFailure = { state.update { it.copy(logcatOutput = "") } }) {
        val serial = selectedSerial()
        val since = LogcatSinceFormat.DateStringYear(
            Clock.System.now() - LOGCAT_LOOKBACK_SECONDS.seconds,
            TimeZone.currentSystemDefault().id,
        )
        val output = withAdbTimeout("fetching recent logcat") {
            adbClient.execute(
                SyncLogcatRequest(
                    since = since,
                    modes = listOf(LogcatReadMode.time),
                    buffers = listOf(LogcatBuffer.default),
                ),
                serial,
            )
        }.trimForLogcat()
        state.update { it.copy(logcatOutput = output) }
        "Logcat fetched"
    }

    fun close() {
        viewModelScope.cancel()
        adbClient.close()
    }

    private fun selectedSerial(): String = checkNotNull(state.value.deviceSerial) { "No connected device" }

    private fun deviceEndpoint(): Pair<String, Int>? {
        val host = state.value.host.trim()
        val port = state.value.portNumber
        when {
            host.isEmpty() -> invalid("Device host is required", "Enter a device host")
            port == null -> invalid("Device port is required", "Enter a valid device port")
            else -> return host to port
        }
        return null
    }

    private fun invalid(status: String, message: String) {
        state.update { it.copy(connectionStatus = status, snackbarMessage = message) }
    }

    private fun runAction(
        name: String,
        status: String? = null,
        onFailure: () -> Unit = {},
        action: suspend () -> String,
    ) {
        if (state.value.inProgress) return
        val previousStatus = state.value.connectionStatus
        state.update { it.copy(inProgress = true, connectionStatus = status ?: previousStatus) }
        viewModelScope.launch {
            log.info { status ?: "$name: ${state.value.deviceLabel}" }
            val message = try {
                action()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                onFailure()
                log.error(failure) { "$name failed" }
                "$name failed: ${failure.message}"
            } finally {
                state.update {
                    val current = if (it.connectionStatus == status) previousStatus else it.connectionStatus
                    it.copy(inProgress = false, connectionStatus = current)
                }
            }
            state.update { it.copy(snackbarMessage = message) }
        }
    }

    private suspend fun ensureAdbServerStarted() {
        val started = withAdbTimeout("starting local ADB server on port ${Const.DEFAULT_ADB_PORT}") {
            StartAdbInteractor().execute()
        }
        check(started) {
            "ADB server is not running and adb could not be started. Check that adb is on PATH or ANDROID_HOME is set."
        }
    }

    private fun startDevicePolling() {
        devicePollingJob?.cancel()
        devicePollingJob = viewModelScope.launch {
            while (isActive) {
                delay(5.seconds)
                if (state.value.inProgress) continue
                try {
                    refreshDevices()
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    log.error(failure) { "ADB device polling failed" }
                    state.update {
                        it.copy(
                            connectionStatus = "ADB server disconnected: ${failure.message}",
                            isConnected = false,
                            deviceSerial = null,
                            deviceSerialList = emptyList(),
                            snackbarMessage = "ADB connection lost: ${failure.message}",
                        )
                    }
                    return@launch
                }
            }
        }
    }

    private suspend fun refreshDevices(): String? {
        val devices = withAdbTimeout("listing connected ADB devices") { adbClient.execute(ListDevicesRequest()) }
        val online = devices.filter { it.state == DeviceState.DEVICE }.map { it.serial }
        val serials = devices.map { it.serial }
        state.update { current ->
            val selected = selectDevice(current.deviceSerial, online)
            current.copy(
                deviceSerialList = serials,
                deviceSerial = selected,
                isConnected = true,
                connectionStatus = if (selected == null) {
                    "Connected to ADB server; waiting for a device"
                } else {
                    "Connected to ADB server"
                },
            )
        }
        return state.value.deviceSerial
    }

    private suspend fun <T : Any> withAdbTimeout(
        operation: String,
        timeout: Duration = 15.seconds,
        block: suspend () -> T,
    ): T = withTimeoutOrNull(timeout) {
        withContext(Dispatchers.IO) { block() }
    } ?: error("Timed out while $operation after ${timeout.inWholeSeconds}s")

    private fun String.trimForLogcat(): String {
        val trimmed = trim()
        if (trimmed.isEmpty()) return "No logcat entries found in the last ${LOGCAT_LOOKBACK_SECONDS}s."
        if (trimmed.length <= MAX_LOGCAT_OUTPUT_LENGTH) return trimmed
        return "Showing the last $MAX_LOGCAT_OUTPUT_LENGTH characters of recent logcat output:\n" +
            trimmed.takeLast(MAX_LOGCAT_OUTPUT_LENGTH)
    }
}

internal fun selectDevice(selected: String?, online: List<String>): String? =
    selected?.takeIf { it in online }
        ?: online.firstOrNull { !it.contains("emulator", ignoreCase = true) }
        ?: online.firstOrNull()

private const val LOGCAT_LOOKBACK_SECONDS = 120L
private const val MAX_LOGCAT_OUTPUT_LENGTH = 20_000
