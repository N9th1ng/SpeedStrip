package app.speedstrip.helper

import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import app.speedstrip.car.BlindSpotSignals
import app.speedstrip.car.GearTracker
import app.speedstrip.car.SpeedDecode
import app.speedstrip.car.TyreHide
import java.lang.reflect.Modifier
import kotlin.system.exitProcess

/**
 * Runs on the head unit as the shell user. The app starts it over the car's own ADB:
 *   CLASSPATH=<base.apk> app_process /system/bin --nice-name=speedstrip_helper
 *       app.speedstrip.helper.SpeedHelper <periodMs> [fid] [--bsd|--signals] [--gear] [--navist]
 * and reads its stdout line by line:
 *   "FID <fid> <how>"     the speed feature id in use (how = forced | reflection | reflection-ambiguous | probe)
 *   "SPEED <km/h>"        one reading
 *   "NODATA <why>"        no value this time (raw hex word, status=N, short-reply, remote, nofid)
 *   "INFO <text>"         diagnostics
 *   "ERR <text>"          fatal problem, the helper exits
 * With --bsd or --signals it also reads the blind-spot signals, with --gear the gear selector and
 * with --navist the navigation-mode values, and prints SIGDEF / SIG / SIGINFO lines ([SignalPoller]);
 * a failure there switches only the signals off, never the speed.
 * It exits by itself as soon as the app closes the ADB stream (stdout write fails).
 */
object SpeedHelper {
    private const val SLOW_AFTER_NODATA = 25 // ~5 s without data at 200 ms
    private const val SLOW_PERIOD_MS = 1_000L

    private class Conn(val binder: IBinder, val descriptor: String)
    private class Reading(val value: Float?, val why: String, val dead: Boolean = false)

    @JvmStatic
    fun main(args: Array<String>) {
        val parsed = HelperArgs.parse(args)
        try {
            loop(parsed)
        } catch (t: Throwable) {
            emit("ERR ${t.javaClass.simpleName}: ${t.message}")
            exitProcess(1)
        }
    }

    private fun loop(args: HelperArgs) {
        var conn = connect()
        if (conn == null) {
            emit("ERR autoservice not found (not a BYD head unit?)")
            exitProcess(2)
        }
        val device = reflectedDeviceId() ?: SpeedDecode.DEVICE_SPEED
        if (device != SpeedDecode.DEVICE_SPEED) emit("INFO speed device id $device")
        var fid: Int? = args.forcedFid?.also { emit("FID $it forced") }
        val gearKey = if (args.gear) setOf(GearTracker.KEY) else emptySet()
        val more = if (args.naviStatus) TyreHide.DEFS else emptyList()
        var signals: SignalPoller? = when (args.signals) {
            HelperSignals.NONE -> if (args.gear || args.naviStatus) startSignals(gearKey, more) else null
            HelperSignals.BSD -> startSignals(SignalPoller.BSD_KEYS + gearKey, more)
            HelperSignals.ALL -> startSignals(null, more) // every core signal, the gear included
        }
        var nextProbeAt = 0L
        var noData = 0
        var tick = 0L
        while (true) {
            if (fid == null && System.currentTimeMillis() >= nextProbeAt) {
                fid = resolveFid(conn!!, device)
                if (fid == null) nextProbeAt = System.currentTimeMillis() + 3_000L
            }
            val reading = fid?.let { read(conn!!, device, it) }
            when {
                reading == null -> {
                    noData++
                    emit("NODATA nofid")
                }
                reading.value != null -> {
                    noData = 0
                    emit("SPEED ${reading.value}")
                }
                else -> {
                    noData++
                    emit("NODATA ${reading.why}")
                }
            }
            var dead = reading?.dead == true
            val poller = signals
            if (poller != null && !dead) {
                try {
                    val c = conn!!
                    if (poller.poll(tick) { tx, dev, id -> readRaw(c, tx, dev, id) }) dead = true
                } catch (t: Throwable) {
                    emit("SIGINFO чтение остановлено: ${t.javaClass.simpleName}: ${t.message}")
                    poller.stopLines().forEach(::emit) // the app must not keep showing the last levels
                    signals = null
                }
            }
            if (dead) {
                // autoservice restarted: fetch the binder again
                Thread.sleep(500)
                connect()?.let { conn = it }
            }
            tick++
            Thread.sleep(if (noData >= SLOW_AFTER_NODATA) maxOf(args.periodMs, SLOW_PERIOD_MS) else args.periodMs)
        }
    }

    private fun startSignals(only: Set<String>?, more: List<BlindSpotSignals.Def>): SignalPoller? = try {
        SignalPoller(only, more, ::emit)
    } catch (t: Throwable) {
        emit("SIGINFO не запустилось: ${t.javaClass.simpleName}: ${t.message}")
        null
    }

    /**
     * SPEED_AUTO_SPEED from the firmware's own BYDAutoFeatureIds (trusted when unambiguous), else the
     * first candidate that answers: conflicting reflected values, then known ids from other BYD firmware
     * (filtered by the device's own feature map when it exists). A probed id is only a guess.
     */
    private fun resolveFid(conn: Conn, device: Int): Int? {
        val reflected = reflectedSpeedFids()
        if (reflected.size == 1) {
            emit("FID ${reflected[0]} reflection")
            return reflected[0]
        }
        val known = featureIdsOf(device)
        val candidates = (reflected + SpeedDecode.KNOWN_SPEED_FIDS.filter { known == null || it in known }).distinct()
        val how = if (reflected.size > 1) "reflection-ambiguous" else "probe"
        for (candidate in candidates) {
            if (read(conn, device, candidate).value != null) {
                emit("FID $candidate $how")
                return candidate
            }
        }
        return null
    }

    /** All distinct SPEED_AUTO_SPEED values on BYDAutoFeatureIds and its nested classes. */
    private fun reflectedSpeedFids(): List<Int> {
        val root = runCatching { Class.forName("android.hardware.bydauto.BYDAutoFeatureIds") }.getOrNull()
            ?: return emptyList()
        val classes = listOf(root) + runCatching { root.declaredClasses.toList() }.getOrDefault(emptyList())
        return classes.mapNotNull { cls -> staticInt(cls, "SPEED_AUTO_SPEED") }.distinct()
    }

    private fun reflectedDeviceId(): Int? = runCatching {
        staticInt(Class.forName("android.hardware.bydauto.BYDAutoConstants"), "BYDAUTO_DEVICE_SPEED")
    }.getOrNull()

    /** BYDAutoDeviceFeaturesMap.getFeatureIdsFromDevice(dev) when the firmware has it. */
    private fun featureIdsOf(device: Int): Set<Int>? = runCatching {
        val type = Class.forName("android.hardware.bydauto.BYDAutoDeviceFeaturesMap")
        when (val ids = type.getMethod("getFeatureIdsFromDevice", Int::class.javaPrimitiveType).invoke(null, device)) {
            is Collection<*> -> ids.filterIsInstance<Int>().toSet()
            is IntArray -> ids.toSet()
            else -> null
        }
    }.getOrNull()

    internal fun staticInt(cls: Class<*>, name: String): Int? = runCatching {
        val field = cls.getDeclaredField(name)
        if (!Modifier.isStatic(field.modifiers) || field.type != Int::class.javaPrimitiveType) return null
        field.isAccessible = true
        field.getInt(null)
    }.getOrNull()

    private fun read(conn: Conn, device: Int, fid: Int): Reading {
        val raw = readRaw(conn, SpeedDecode.TX_GET_FLOAT, device, fid)
        val bits = raw.bits ?: return Reading(null, raw.why, raw.dead)
        val value = SpeedDecode.decode(bits) ?: return Reading(null, String.format("0x%08X", bits))
        return Reading(value, "")
    }

    /** One `autoservice` read with transaction [tx]: the raw 32-bit reply word, or why there is none. */
    private fun readRaw(conn: Conn, tx: Int, device: Int, fid: Int): RawReply {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(conn.descriptor)
            data.writeInt(device)
            data.writeInt(fid)
            if (!conn.binder.transact(tx, data, reply, 0)) return RawReply(null, "transact-false")
            // readInt() past the end returns 0, which would look like a real 0: check the size first.
            if (reply.dataAvail() < 8) return RawReply(null, "short-reply")
            val status = reply.readInt() // AIDL exception header: 0 = no exception
            if (status != 0) return RawReply(null, "status=$status")
            RawReply(reply.readInt(), "")
        } catch (e: RemoteException) {
            RawReply(null, "remote", dead = true) // includes DeadObjectException
        } catch (e: Exception) {
            RawReply(null, e.javaClass.simpleName)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun connect(): Conn? {
        val binder = runCatching {
            Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, "autoservice") as IBinder?
        }.getOrNull() ?: return null
        return Conn(binder, runCatching { binder.interfaceDescriptor }.getOrNull() ?: "")
    }

    private fun emit(line: String) {
        println(line)
        System.out.flush()
        if (System.out.checkError()) exitProcess(0) // the app closed the stream
    }
}
