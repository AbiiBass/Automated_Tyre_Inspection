package com.smrt.technician.esp

import android.os.Handler
import android.os.HandlerThread
import com.smrt.technician.BuildConfig
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/** A reading delivered to the tyre box that is currently listening. */
data class EspEvent(val tyre: String, val values: List<Double>)

enum class LinkState { CONNECTING, CONNECTED, OFFLINE }

/**
 * Receives the ESP32 gauges' measurements from a Mosquitto broker.
 *
 *   ESP32  --publish-->  <prefix>/<DEVICE_ID>/measurement   payload "r1;r2;r3;r4;r5;avg"
 *   app    --publish-->  <prefix>/<DEVICE_ID>/ack           small JSON reply (optional feedback)
 *
 * The app stays subscribed to <prefix>/+/measurement while signed in and only
 * accepts a message when a tyre box is listening AND the message comes from the
 * device the technician selected on the home screen. Anything else is ignored.
 */
object EspReceiver {

    private const val MAX_TREAD_MM = 30.0
    private const val MAX_VALUES = 30

    private val _events = MutableSharedFlow<EspEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<EspEvent> = _events.asSharedFlow()

    private val _link = MutableStateFlow(LinkState.OFFLINE)
    val link: StateFlow<LinkState> = _link.asStateFlow()

    /** Short human-readable reason when offline (shown on the home screen). */
    private val _detail = MutableStateFlow("")
    val detail: StateFlow<String> = _detail.asStateFlow()

    /** What happened to the most recent gauge message (shown on the home screen for troubleshooting). */
    private val _lastMessage = MutableStateFlow("")
    val lastMessage: StateFlow<String> = _lastMessage.asStateFlow()

    @Volatile private var armedTyre: String? = null
    @Volatile private var armedDevice: String? = null

    private var client: MqttAsyncClient? = null
    @Volatile private var running = false
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    // Eclipse's free public broker is built in: used whenever smrt.properties has no real MQTT address.
    private const val PUBLIC_URI = "tcp://test.mosquitto.org:1883"
    private const val PUBLIC_PREFIX = "smrt-2d736b85"
    private val usePublic: Boolean
        get() = BuildConfig.MQTT_URI.isBlank() || BuildConfig.MQTT_URI.contains("your-broker")

    val brokerUri: String get() = if (usePublic) PUBLIC_URI else BuildConfig.MQTT_URI.trim()
    val topicPrefix: String
        get() = (if (usePublic) PUBLIC_PREFIX else BuildConfig.MQTT_TOPIC_PREFIX).trim('/').ifEmpty { PUBLIC_PREFIX }
    private val mqttUser: String get() = if (usePublic) "" else BuildConfig.MQTT_USER
    private val mqttPassword: String get() = if (usePublic) "" else BuildConfig.MQTT_PASSWORD

    val brokerHost: String
        get() = runCatching { java.net.URI(brokerUri).host }.getOrNull() ?: brokerUri

    private val prefix: String get() = topicPrefix

    private fun stamp(): String = java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(java.util.Date())

    // ------------------------------------------------------------ arm / disarm

    /** A tyre box was tapped: accept the next message from [device] for [tyre]. */
    fun arm(tyre: String, device: String) {
        armedTyre = tyre
        armedDevice = device
    }

    fun disarm() {
        armedTyre = null
        armedDevice = null
    }

    // -------------------------------------------------------------- connection

    @Synchronized
    fun start() {
        if (running) return
        running = true
        val t = HandlerThread("mqtt-link").also { it.start() }
        thread = t
        handler = Handler(t.looper)
        handler?.post { connect() }
    }

    @Synchronized
    fun stop() {
        running = false
        disarm()
        handler?.removeCallbacksAndMessages(null)
        val c = client
        client = null
        runCatching { c?.disconnectForcibly(0, 500) }
        runCatching { c?.close() }
        thread?.quitSafely()
        thread = null
        handler = null
        _link.value = LinkState.OFFLINE
    }

    /** Called when the app returns to the foreground: reconnect right away if needed. */
    fun ensureConnected() {
        if (!running) return
        if (_link.value != LinkState.CONNECTED) {
            handler?.removeCallbacksAndMessages(null)
            handler?.post { connect() }
        }
    }

    private fun connect() {
        if (!running) return
        _link.value = LinkState.CONNECTING
        try {
            runCatching { client?.disconnectForcibly(0, 200); client?.close() }
            val c = MqttAsyncClient(
                brokerUri,
                "smrt-tech-" + UUID.randomUUID().toString().take(8),
                MemoryPersistence(),
            )
            c.setCallback(object : MqttCallbackExtended {
                override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                    _link.value = LinkState.CONNECTED
                    _detail.value = ""
                    runCatching { c.subscribe("$prefix/+/measurement", 0) }
                }

                override fun connectionLost(cause: Throwable?) {
                    _link.value = LinkState.OFFLINE
                    _detail.value = cause?.message ?: "connection lost"
                    scheduleRetry()
                }

                override fun messageArrived(topic: String, message: MqttMessage) {
                    onMessage(topic, String(message.payload, Charsets.UTF_8))
                }

                override fun deliveryComplete(token: IMqttDeliveryToken?) {}
            })
            val opts = MqttConnectOptions().apply {
                if (mqttUser.isNotBlank()) {                   // public test servers need no login
                    userName = mqttUser
                    password = mqttPassword.toCharArray()
                }
                isCleanSession = true
                isAutomaticReconnect = false      // we run our own retry loop (also covers the first connect)
                connectionTimeout = 15
                keepAliveInterval = 30
                mqttVersion = MqttConnectOptions.MQTT_VERSION_3_1_1
            }
            client = c
            c.connect(opts).waitForCompletion(20_000)
        } catch (e: Exception) {
            _link.value = LinkState.OFFLINE
            _detail.value = (e.cause?.message ?: e.message ?: e.javaClass.simpleName).take(80)
            scheduleRetry()
        }
    }

    private fun scheduleRetry() {
        if (!running) return
        handler?.removeCallbacksAndMessages(null)
        handler?.postDelayed({ connect() }, 4_000)
    }

    // ---------------------------------------------------------------- messages

    private fun onMessage(topic: String, payload: String) {
        // topic = <prefix>/<DEVICE_ID>/measurement
        val parts = topic.split("/")
        if (parts.size < 3) return
        val device = parts[parts.size - 2].trim().uppercase()

        val tyre = armedTyre
        if (tyre == null) {
            _lastMessage.value = "$device at ${stamp()} - ignored: open Add Vehicle and tap a tyre box first"
            return
        }
        if (armedDevice != device) {
            _lastMessage.value = "$device at ${stamp()} - ignored: this app is set to $armedDevice"
            return
        }

        val values = try {
            parseMessage(extractMessage(payload))
        } catch (e: IllegalArgumentException) {
            _lastMessage.value = "$device at ${stamp()} - rejected: ${e.message}"
            ack(device, JSONObject().put("success", false).put("error", e.message ?: "Bad message"))
            return
        }
        _lastMessage.value = "$device at ${stamp()} - used for tyre $tyre"
        _events.tryEmit(EspEvent(tyre, values))
        ack(
            device,
            JSONObject().put("success", true).put("tyre", tyre)
                .put("average", String.format(Locale.US, "%.2f", values.last()).toDouble()),
        )
    }

    private fun ack(device: String, body: JSONObject) {
        runCatching {
            val c = client ?: return
            if (c.isConnected) c.publish("$prefix/$device/ack", body.toString().toByteArray(), 0, false)
        }
    }

    /** Accepts the raw "a;b;c;d;e;avg" text, a quoted string, or JSON like {"value": "..."}. */
    private fun extractMessage(payload: String): String {
        val text = payload.trim()
        if (text.startsWith("{")) {
            runCatching {
                val o = JSONObject(text)
                for (k in listOf("value", "data", "message", "values", "measurement", "payload", "readings")) {
                    val v = o.opt(k)
                    if (v is String) return v
                    if (v is org.json.JSONArray) return (0 until v.length()).joinToString(";") { v.get(it).toString() }
                }
                for (k in o.keys()) {
                    val v = o.opt(k)
                    if (v is String && v.contains(";")) return v
                }
            }
        }
        return text
    }

    /**
     * "1.1;1.2;1.3;1.2;1.18" -> [1.1, 1.2, 1.3, 1.2, 1.18]
     * Any number of values (at least 2, at most 30); the LAST value is always the average.
     */
    private fun parseMessage(text: String): List<Double> {
        val cleaned = text.trim().trim('"', '\'').trim().trimEnd(';').trim()
        val parts = cleaned.split(";").map { it.trim() }
        if (parts.size < 2 || parts.size > MAX_VALUES) {
            throw IllegalArgumentException("Expected 2 to $MAX_VALUES values separated by ';' but got ${parts.size}.")
        }
        return parts.map { p ->
            val v = p.toDoubleOrNull() ?: throw IllegalArgumentException("'$p' is not a number.")
            if (v.isNaN() || v.isInfinite() || v < 0 || v > MAX_TREAD_MM) {
                throw IllegalArgumentException("$p is outside the allowed 0-30 mm range.")
            }
            v
        }
    }
}
