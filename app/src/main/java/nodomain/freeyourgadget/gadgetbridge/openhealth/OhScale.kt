/*  Copyright (C) 2026 OpenHealth contributors

    This file is part of Void OpenHealth, based on Gadgetbridge and Pulse.
    Licensed under the GNU Affero General Public License v3 or later.

    Connects to body-composition scales with the drivers ported from openScale
    (GPLv3, https://github.com/oliexdev/openScale). */
package nodomain.freeyourgadget.gadgetbridge.openhealth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.SparseArray
import com.health.openscale.core.bluetooth.OhScaleHandlers
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.scales.BroadcastAction
import com.health.openscale.core.bluetooth.scales.DeviceSupport
import com.health.openscale.core.bluetooth.scales.LinkMode
import com.health.openscale.core.bluetooth.scales.ScaleDeviceHandler
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitValue
import com.health.openscale.core.service.ScannedDeviceInfo
import com.welie.blessed.BluetoothCentralManager
import com.welie.blessed.BluetoothCentralManagerCallback
import com.welie.blessed.BluetoothPeripheral
import com.welie.blessed.BluetoothPeripheralCallback
import com.welie.blessed.GattStatus
import com.welie.blessed.HciStatus
import com.welie.blessed.WriteType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import org.json.JSONArray
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** One weigh-in from the scale. Composition values are null when the scale didn't send them. */
data class ScaleReading(
    val ts: Long, val weightKg: Float, val fatPct: Float?, val waterPct: Float?, val musclePct: Float?,
    val boneKg: Float?, val visceral: Float?, val bmr: Float?, val lbmKg: Float?,
)

data class SavedScale(val address: String, val name: String, val model: String)

/** Paired scale and its readings, stored locally. */
object OhScaleStore {
    private fun p(ctx: Context) = ctx.getSharedPreferences("openhealth_scale", Context.MODE_PRIVATE)

    fun saved(ctx: Context): SavedScale? {
        val a = p(ctx).getString("address", null) ?: return null
        return SavedScale(a, p(ctx).getString("name", "") ?: "", p(ctx).getString("model", "") ?: "")
    }

    fun save(ctx: Context, s: SavedScale) =
        p(ctx).edit().putString("address", s.address).putString("name", s.name).putString("model", s.model).apply()

    fun forget(ctx: Context) = p(ctx).edit().remove("address").remove("name").remove("model").apply()

    fun readings(ctx: Context): List<ScaleReading> {
        val a = try { JSONArray(p(ctx).getString("readings", "[]")) } catch (_: Exception) { JSONArray() }
        fun f(o: JSONObject, k: String) = if (o.has(k)) o.optDouble(k).toFloat() else null
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            ScaleReading(o.getLong("ts"), o.getDouble("w").toFloat(), f(o, "fat"), f(o, "water"), f(o, "muscle"),
                f(o, "bone"), f(o, "visc"), f(o, "bmr"), f(o, "lbm"))
        }.sortedBy { it.ts }
    }

    /** Adds a reading unless the same one (within 2 minutes, same weight) is already stored. */
    fun add(ctx: Context, r: ScaleReading): Boolean {
        val list = readings(ctx)
        if (list.any { kotlin.math.abs(it.ts - r.ts) < 120_000L && kotlin.math.abs(it.weightKg - r.weightKg) < 0.05f }) return false
        val a = JSONArray()
        (list + r).sortedBy { it.ts }.takeLast(3000).forEach { x ->
            a.put(JSONObject().put("ts", x.ts).put("w", x.weightKg.toDouble()).apply {
                x.fatPct?.let { put("fat", it.toDouble()) }; x.waterPct?.let { put("water", it.toDouble()) }
                x.musclePct?.let { put("muscle", it.toDouble()) }; x.boneKg?.let { put("bone", it.toDouble()) }
                x.visceral?.let { put("visc", it.toDouble()) }; x.bmr?.let { put("bmr", it.toDouble()) }
                x.lbmKg?.let { put("lbm", it.toDouble()) }
            })
        }
        p(ctx).edit().putString("readings", a.toString()).apply()
        return true
    }

    fun latest(ctx: Context): ScaleReading? = readings(ctx).lastOrNull()
}

/** Finds a driver for a scanned device, like openScale does. */
object OhScaleMatcher {
    fun match(info: ScannedDeviceInfo): Pair<ScaleDeviceHandler, DeviceSupport>? {
        for (h in OhScaleHandlers.create()) {
            val s = try { h.supportFor(info) } catch (_: Throwable) { null }
            if (s != null) return h to s
        }
        return null
    }

    fun info(result: ScanResult): ScannedDeviceInfo {
        val rec = result.scanRecord
        val sd = HashMap<UUID, ByteArray>()
        rec?.serviceData?.forEach { (k, v) -> sd[k.uuid] = v }
        @SuppressLint("MissingPermission")
        val name = rec?.deviceName ?: try { result.device.name } catch (_: SecurityException) { null } ?: ""
        return ScannedDeviceInfo(name, result.device.address, result.rssi,
            rec?.serviceUuids?.map { it.uuid } ?: emptyList(), rec?.manufacturerSpecificData ?: SparseArray(), sd)
    }
}

/**
 * One scanning or weighing session. Scans for scales ([scan]) or connects to the saved scale and
 * waits for a measurement ([weigh]); all callbacks arrive on the main thread.
 */
class OhScaleSession(private val ctx: Context, private val listener: Listener) {
    interface Listener {
        fun onStatus(text: String) {}
        fun onFound(info: ScannedDeviceInfo, support: DeviceSupport) {}
        fun onReading(r: ScaleReading) {}
        fun onError(text: String) {}
        fun onFinished() {}
    }

    private val LOG = LoggerFactory.getLogger(OhScaleSession::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var central: BluetoothCentralManager? = null
    private var peripheral: BluetoothPeripheral? = null
    private var handler: ScaleDeviceHandler? = null
    private var support: DeviceSupport? = null
    private var target: String? = null
    private var scanningAll = false
    private var connected = false
    private var connecting = false
    private var closed = false
    private val seen = HashSet<String>()
    private val opQueue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val pending = ConcurrentHashMap<UUID, CompletableDeferred<Unit>>()

    init {
        scope.launch {
            for (op in opQueue) {
                while (!connected && !closed) delay(10)
                if (closed) break
                try { op() } catch (t: Throwable) { LOG.warn("scale op failed", t) }
            }
        }
    }

    private fun post(block: () -> Unit) = main.post { if (!closed) block() }

    private val centralCb = object : BluetoothCentralManagerCallback() {
        override fun onDiscovered(peripheral: BluetoothPeripheral, scanResult: ScanResult) {
            val info = OhScaleMatcher.info(scanResult)
            if (scanningAll) {
                if (!seen.add(info.address)) return
                OhScaleMatcher.match(info)?.let { (_, s) -> post { listener.onFound(info, s) } }
                return
            }
            if (!peripheral.address.equals(target, true)) return
            if (!onTargetSeen(scanResult)) return
            val h = handler ?: return
            if (connected || connecting) return
            if (support?.linkMode == LinkMode.BROADCAST_ONLY) {
                val action = try { h.onAdvertisement(scanResult, user()) } catch (t: Throwable) { BroadcastAction.IGNORED }
                if (action == BroadcastAction.CONSUMED_STOP) finish()
                return
            }
            connecting = true
            central?.stopScan()
            post { listener.onStatus("Vågen hittad, ansluter…") }
            scope.launch { delay(650); central?.connect(peripheral, periphCb) }
        }

        override fun onConnected(peripheral: BluetoothPeripheral) {
            this@OhScaleSession.peripheral = peripheral
            connected = true
            post { listener.onStatus("Ansluten. Ställ dig på vågen barfota…") }
        }

        override fun onConnectionFailed(peripheral: BluetoothPeripheral, status: HciStatus) {
            post { listener.onError("Kunde inte ansluta till vågen ($status). Väck vågen genom att ställa dig på den och försök igen.") }
            finish()
        }

        override fun onDisconnected(peripheral: BluetoothPeripheral, status: HciStatus) {
            runCatching { handler?.handleDisconnected() }
            connected = false
            finish()
        }
    }

    private val periphCb = object : BluetoothPeripheralCallback() {
        override fun onServicesDiscovered(peripheral: BluetoothPeripheral) {
            this@OhScaleSession.peripheral = peripheral
            runCatching { peripheral.requestMtu(185) }
            val h = handler ?: return
            h.attach(transport, callbacks, settings(h), dataProvider, scope)
            h.handleConnected(user())
        }

        override fun onCharacteristicWrite(peripheral: BluetoothPeripheral, value: ByteArray,
                                           characteristic: BluetoothGattCharacteristic, status: GattStatus) {
            pending.remove(characteristic.uuid)?.complete(Unit)
        }

        override fun onNotificationStateUpdate(peripheral: BluetoothPeripheral, characteristic: BluetoothGattCharacteristic, status: GattStatus) {
            pending.remove(characteristic.uuid)?.complete(Unit)
        }

        override fun onCharacteristicUpdate(peripheral: BluetoothPeripheral, value: ByteArray,
                                            characteristic: BluetoothGattCharacteristic, status: GattStatus) {
            handler?.handleNotification(characteristic.uuid, value)
            pending.remove(characteristic.uuid)?.complete(Unit)
        }
    }

    private suspend fun await(ch: UUID, d: CompletableDeferred<Unit>) {
        try { withTimeout(1500) { d.await() } } catch (_: Throwable) { } finally { pending.remove(ch) }
    }

    private val transport = object : ScaleDeviceHandler.Transport {
        override fun setNotifyOn(service: UUID, characteristic: UUID) {
            opQueue.trySend {
                val p = peripheral ?: return@trySend
                val d = CompletableDeferred<Unit>(); pending[characteristic] = d
                if (!p.startNotify(service, characteristic)) pending.remove(characteristic)?.complete(Unit)
                await(characteristic, d); delay(120)
            }
        }

        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) {
            opQueue.trySend {
                val p = peripheral ?: return@trySend
                val ch = p.getCharacteristic(service, characteristic) ?: return@trySend
                val canResp = ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
                val canNoResp = ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
                val type = when {
                    withResponse && canResp -> WriteType.WITH_RESPONSE
                    !withResponse && canNoResp -> WriteType.WITHOUT_RESPONSE
                    canResp -> WriteType.WITH_RESPONSE
                    canNoResp -> WriteType.WITHOUT_RESPONSE
                    else -> return@trySend
                }
                val d = CompletableDeferred<Unit>(); pending[characteristic] = d
                delay(if (withResponse) 80 else 35)
                p.writeCharacteristic(service, characteristic, payload, type)
                await(characteristic, d); delay(20)
            }
        }

        override fun read(service: UUID, characteristic: UUID) {
            opQueue.trySend {
                val p = peripheral ?: return@trySend
                p.getCharacteristic(service, characteristic) ?: return@trySend
                val d = CompletableDeferred<Unit>(); pending[characteristic] = d
                p.readCharacteristic(service, characteristic)
                await(characteristic, d); delay(20)
            }
        }

        override fun disconnect() { peripheral?.let { central?.cancelConnection(it) } }
        override fun getPeripheral(): BluetoothPeripheral? = peripheral
        override fun hasCharacteristic(service: UUID, characteristic: UUID): Boolean =
            peripheral?.getCharacteristic(service, characteristic) != null
    }

    private val callbacks = object : ScaleDeviceHandler.Callbacks {
        override fun onPublish(measurement: ScaleMeasurement) {
            val r = toReading(measurement) ?: return
            post { listener.onReading(r) }
        }

        override fun onInfo(resId: Int, vararg args: Any) { post { listener.onStatus(resolveString(resId, *args)) } }
        override fun onWarn(resId: Int, vararg args: Any) { post { listener.onStatus(resolveString(resId, *args)) } }
        override fun onError(resId: Int, t: Throwable?, vararg args: Any) { post { listener.onError(resolveString(resId, *args)) } }

        override fun resolveString(resId: Int, vararg args: Any): String =
            try { ctx.getString(resId, *args) } catch (_: Exception) { "" }
    }

    private val dataProvider = object : ScaleDeviceHandler.DataProvider {
        override fun currentUser(): ScaleUser = user()
        override fun usersForDevice(): List<ScaleUser> = listOf(user())
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }

    private fun settings(h: ScaleDeviceHandler) = object : ScaleDeviceHandler.DriverSettings {
        private val p = ctx.getSharedPreferences("openhealth_scale_driver", Context.MODE_PRIVATE)
        private val prefix = (h::class.simpleName ?: "h") + "/"
        override fun getInt(key: String, default: Int) = p.getInt(prefix + key, default)
        override fun putInt(key: String, value: Int) = p.edit().putInt(prefix + key, value).apply()
        override fun getString(key: String, default: String?) = p.getString(prefix + key, default)
        override fun putString(key: String, value: String) = p.edit().putString(prefix + key, value).apply()
        override fun remove(key: String) = p.edit().remove(prefix + key).apply()
    }

    /** The app user, from the profile under Inställningar → Om dig. */
    private fun user(): ScaleUser {
        val u = ActivityUser()
        val bday = try { u.userBirthday } catch (_: Exception) { null }
            ?: Calendar.getInstance().apply { add(Calendar.YEAR, -35) }.time
        val latest = OhScaleStore.latest(ctx)?.weightKg ?: u.weightKg.toFloat()
        return ScaleUser(id = 1, userName = u.name ?: "", birthday = bday, bodyHeight = u.heightCm.toFloat(),
            gender = if (u.gender == ActivityUser.GENDER_FEMALE) GenderType.FEMALE else GenderType.MALE,
            initialWeight = latest, goalWeight = latest)
    }

    private fun f(m: ScaleMeasurement, k: MeasurementType.Key<*>): Float? {
        val v = m.values[k] ?: return null
        return when (v) { is UnitValue -> v.value; is Float -> v; is Int -> v.toFloat(); else -> null }?.takeIf { it > 0f && it.isFinite() }
    }

    private fun toReading(m: ScaleMeasurement): ScaleReading? {
        val w = f(m, MeasurementType.WEIGHT) ?: return null
        var muscle = f(m, MeasurementType.MUSCLE)
        if (muscle != null && muscle > 100f) muscle = muscle / w * 100f
        var fat = f(m, MeasurementType.BODY_FAT)
        var water = f(m, MeasurementType.WATER)
        var bone = f(m, MeasurementType.BONE)
        var bmr = f(m, MeasurementType.BMR)
        var lbm = f(m, MeasurementType.LBM)
        // Scales like the Huawei CH100 only send weight, fat and impedance. Fill in the rest from
        // impedance + your profile with openScale's standard BIA formulas (estimates, like the scale's own app).
        val imp = f(m, MeasurementType.IMPEDANCE)
        val u = user()
        if (imp != null && imp in 100f..3999f && u.bodyHeight > 100f && (water == null || muscle == null || bone == null)) {
            try {
                val lib = com.health.openscale.core.bluetooth.libs.StandardImpedanceLib(
                    u.gender, u.age, w.toDouble(), u.bodyHeight / 100.0, imp.toDouble())
                fun ok(x: Double, lo: Double, hi: Double) = x.takeIf { it.isFinite() && it in lo..hi }?.toFloat()
                if (fat == null) fat = ok(lib.totalFatPercentage, 3.0, 70.0)
                if (water == null) water = ok(lib.totalBodyWaterPercentage, 30.0, 80.0)
                if (muscle == null) muscle = ok(lib.skeletalMusclePercentage, 15.0, 70.0)
                if (bone == null) bone = ok(lib.boneMassKg, 0.5, 8.0)
                if (bmr == null) bmr = ok(lib.basalMetabolicRate, 800.0, 4000.0)
                if (lbm == null) lbm = ok(lib.fatFreeMassKg, 20.0, 150.0)
            } catch (_: Exception) { }
        }
        return ScaleReading(m.dateTime?.time ?: System.currentTimeMillis(), w, fat, water, muscle, bone,
            f(m, MeasurementType.VISCERAL_FAT), bmr, lbm)
    }

    @SuppressLint("MissingPermission")
    fun scan() {
        scanningAll = true
        central = BluetoothCentralManager(ctx, centralCb, main)
        try {
            central?.scanForPeripherals()
            post { listener.onStatus("Letar efter vågar… Ställ dig på vågen så att den vaknar.") }
            main.postDelayed({ finish() }, 30_000L)
        } catch (e: Exception) {
            post { listener.onError("Kunde inte söka: ${e.message}") }; finish()
        }
    }

    /** Connect to the saved scale and wait for one measurement (or broadcast reading). */
    fun weigh(saved: SavedScale) {
        target = saved.address
        central = BluetoothCentralManager(ctx, centralCb, main)
        post { listener.onStatus("Ställ dig på vågen så att den vaknar…") }
        try {
            central?.scanForPeripherals()
        } catch (e: Exception) {
            post { listener.onError("Kunde inte starta Bluetooth: ${e.message}") }; finish(); return
        }
        main.postDelayed({
            if (!closed && handler == null) {
                post { listener.onError("Hittade inte vågen. Väck den genom att ställa dig på den och försök igen.") }
                finish()
            }
        }, 45_000L)
        main.postDelayed({ if (!closed) finish() }, 120_000L)
    }

    /** Called by the scan callback before matching the target, so the right driver is ready. */
    internal fun prepare(info: ScannedDeviceInfo): Boolean {
        if (handler != null) return true
        val m = OhScaleMatcher.match(info) ?: return false
        handler = m.first; support = m.second
        if (m.second.linkMode == LinkMode.CLASSIC_SPP) {
            post { listener.onError("Den här vågen använder klassisk Bluetooth, som Void OpenHealth inte stöder än.") }
            finish(); return false
        }
        val h = m.first
        if (m.second.linkMode == LinkMode.BROADCAST_ONLY) {
            h.attach(transport, callbacks, settings(h), dataProvider, scope)
            post { listener.onStatus("Ställ dig på vågen och stå still tills vikten är klar…") }
        }
        return true
    }

    fun finish() {
        if (closed) return
        main.post {
            if (closed) return@post
            runCatching { central?.stopScan() }
            peripheral?.let { runCatching { central?.cancelConnection(it) } }
            runCatching { handler?.detach() }
            closed = true
            runCatching { opQueue.close() }
            runCatching { central?.close() }
            scope.cancel()
            listener.onFinished()
        }
    }

    /** Entry used by the central callback in weigh mode. */
    internal fun onTargetSeen(scanResult: ScanResult): Boolean = prepare(OhScaleMatcher.info(scanResult))
}
