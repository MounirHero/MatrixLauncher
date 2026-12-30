package com.insidematrix.launcher

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.CommManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

enum class ObdLink(val title: String) { SPENTO("Spento"), BLUETOOTH("Bluetooth"), BLE("Bluetooth LE"), WIFI("Wi-Fi") }

/** A byte pipe to the adapter, whatever radio it uses. */
private interface Pipe { fun send(s: String); fun read(wait: Long): Int; fun close() }

@SuppressLint("MissingPermission")
private class Spp(d: BluetoothDevice) : Pipe {
    private val uuid = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val s: BluetoothSocket = run {
        // Cheap adapters differ in which of these they accept.
        val ways = listOf<() -> BluetoothSocket>(
            { d.createInsecureRfcommSocketToServiceRecord(uuid) }, { d.createRfcommSocketToServiceRecord(uuid) },
            { d.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(d, 1) as BluetoothSocket })
        var last: Exception? = null
        for (w in ways) { var k: BluetoothSocket? = null; try { k = w(); k.connect(); return@run k } catch (e: Exception) { last = e; try { k?.close() } catch (x: Exception) { } } }
        throw IOException("l’adattatore non risponde", last)
    }
    override fun send(s: String) { this.s.outputStream.run { write(s.toByteArray()); flush() } }
    override fun read(wait: Long): Int {
        val end = System.currentTimeMillis() + wait
        while (System.currentTimeMillis() < end) { if (s.inputStream.available() > 0) return s.inputStream.read(); Thread.sleep(4) }
        return -1
    }
    override fun close() { try { s.close() } catch (e: Exception) { } }
}

private class Tcp(c: Context, host: String, port: Int) : Pipe {
    // The adapter's network has no internet, so Android would send this over mobile data if not told otherwise.
    private val wifi = (c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).let { m -> @Suppress("DEPRECATION") m.allNetworks.firstOrNull { m.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true } }
    private val s = (wifi?.socketFactory?.createSocket() ?: Socket()).apply { connect(InetSocketAddress(host, port), 4000); tcpNoDelay = true }
    override fun send(s: String) { this.s.getOutputStream().run { write(s.toByteArray()); flush() } }
    override fun read(wait: Long): Int = try { s.soTimeout = wait.toInt().coerceAtLeast(1); s.getInputStream().read().also { if (it < 0) throw IOException("chiuso") } } catch (e: java.net.SocketTimeoutException) { -1 }
    override fun close() { try { s.close() } catch (e: Exception) { } }
}

/** Finds the serial pair by what it can do, since every clone picks its own identifiers. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
private class Ble(c: Context, d: BluetoothDevice) : Pipe {
    private val input = LinkedBlockingQueue<Int>()
    private val steps = LinkedBlockingQueue<Boolean>()
    private var tx: BluetoothGattCharacteristic? = null
    private val gatt: BluetoothGatt

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, st: Int, now: Int) { if (now == BluetoothProfile.STATE_CONNECTED) g.discoverServices() else { steps.offer(false); input.offer(-2) } }
        override fun onServicesDiscovered(g: BluetoothGatt, st: Int) { steps.offer(st == BluetoothGatt.GATT_SUCCESS) }
        override fun onDescriptorWrite(g: BluetoothGatt, x: BluetoothGattDescriptor, st: Int) { steps.offer(true) }
        override fun onCharacteristicWrite(g: BluetoothGatt, x: BluetoothGattCharacteristic, st: Int) { steps.offer(st == BluetoothGatt.GATT_SUCCESS) }
        @Deprecated("Still what older radios call") override fun onCharacteristicChanged(g: BluetoothGatt, x: BluetoothGattCharacteristic) { x.value?.forEach { input.offer(it.toInt() and 255) } }
    }

    init {
        gatt = if (Build.VERSION.SDK_INT >= 23) d.connectGatt(c, false, cb, BluetoothDevice.TRANSPORT_LE) else d.connectGatt(c, false, cb)
        try {
            if (steps.poll(12, TimeUnit.SECONDS) != true) throw IOException("l’adattatore non risponde")
            fun BluetoothGattCharacteristic.can(p: Int) = properties and p != 0
            val notify = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
            val write = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
            val known = listOf("fff0", "ffe0", "18f0", "e7810a71", "49535343")
            val service = gatt.services.filter { s -> s.characteristics.any { it.can(notify) } && s.characteristics.any { it.can(write) } }
                .minByOrNull { s -> known.indexOfFirst { it in s.uuid.toString() }.let { if (it < 0) 99 else it } } ?: throw IOException("adattatore non riconosciuto")
            val rx = service.characteristics.first { it.can(notify) }
            tx = service.characteristics.firstOrNull { it.can(write) && it !== rx } ?: rx
            gatt.setCharacteristicNotification(rx, true)
            rx.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))?.let {
                it.value = if (rx.can(BluetoothGattCharacteristic.PROPERTY_NOTIFY)) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                gatt.writeDescriptor(it); steps.poll(3, TimeUnit.SECONDS)
            }
        } catch (e: Exception) { close(); throw e }
    }

    override fun send(s: String) = s.toByteArray().toList().chunked(20).forEach { part ->
        val t = tx ?: throw IOException("chiuso")
        t.value = part.toByteArray(); steps.clear()
        if (!gatt.writeCharacteristic(t)) throw IOException("scrittura rifiutata")
        steps.poll(2, TimeUnit.SECONDS); Unit
    }
    override fun read(wait: Long): Int = (input.poll(wait, TimeUnit.MILLISECONDS) ?: -1).also { if (it == -2) throw IOException("chiuso") }
    override fun close() { try { gatt.disconnect(); gatt.close() } catch (e: Exception) { } }
}

/** One conversation at a time with an ELM327 or a clone of it. */
private class Elm(private val pipe: Pipe) {
    var protocol = 0; private set
    val can get() = protocol >= 6

    fun ask(cmd: String, wait: Long = 2500): List<String> {
        while (pipe.read(1) >= 0) Unit // late leftovers of the previous answer
        pipe.send(cmd + "\r")
        val b = StringBuilder(); val end = System.currentTimeMillis() + wait
        while (true) {
            val left = end - System.currentTimeMillis()
            if (left <= 0) throw IOException("nessuna risposta a $cmd")
            val c = pipe.read(left); if (c < 0) continue
            if (c == '>'.code) break
            if (c != 0) b.append(c.toChar())
        }
        return b.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() && it != cmd && !it.startsWith("SEARCHING") }
    }

    /** Old and cloned chips miss some commands; only the car answering matters. */
    fun start(saved: Int): Boolean {
        try { ask("ATZ", 5000) } catch (e: IOException) { ask("ATZ", 5000) }
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATAT1", "ATCAF1")) try { ask(c) } catch (e: IOException) { }
        val tries = (listOf(saved, 0, 6, 8, 7, 9, 5, 4, 3, 2, 1)).distinct()
        for (p in tries) {
            if (p < 0) continue
            ask("ATSP$p")
            val a = try { ask("0100", if (p == 0) 15_000 else 7_000) } catch (e: IOException) { emptyList() }
            if (a.none { l -> ObdProtocol.ERRORS.any { it in l } } && a.any { it.length >= 8 }) {
                protocol = ask("ATDPN").lastOrNull()?.lastOrNull()?.digitToIntOrNull(16)?.takeIf { it in 1..9 } ?: p.takeIf { it > 0 } ?: 6
                if (ObdProtocol.payloads(a, protocol).isNotEmpty()) return true
            }
        }
        return false
    }

    fun query(cmd: String, wait: Long = 3000) = ObdProtocol.payloads(ask(cmd, wait).filter { l -> ObdProtocol.ERRORS.none { it in l } }, protocol)

    fun pid(id: Int): List<IntArray> = query("01%02X".format(id)).values.flatten().filter { it.size > 2 && it[0] == 0x41 && it[1] == id }.map { it.copyOfRange(2, it.size) }
}

object Obd {
    sealed class State(val text: String) {
        object Off : State("Spento")
        class Waiting(why: String) : State(why)
        object Connecting : State("Collegamento all’adattatore…")
        object Searching : State("Adattatore trovato, cerco la centralina…")
        object Live : State("Collegato all’auto")
    }

    class Report(val stored: List<String>, val pending: List<String>, val permanent: List<String>, val status: ObdProtocol.Status?, val vin: String?, val frozen: String?)

    val state = MutableStateFlow<State>(State.Off)
    val values = MutableStateFlow<Map<Pid, Float>>(emptyMap())
    /** Voltage at the plug, measured by the adapter itself. */
    val battery = MutableStateFlow<Float?>(null)
    val report = MutableStateFlow<Report?>(null)
    @Volatile var supported: Set<Int> = emptySet(); private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val turn = Mutex()
    @Volatile private var elm: Elm? = null

    fun start(context: Context) {
        val c = context.applicationContext; val p = Prefs(c)
        if (p.obd == ObdLink.SPENTO || p.role == Role.TELEFONO) { stop(); return }
        if (job?.isActive == true) return
        job = scope.launch {
            var pause = 10_000L
            while (isActive) {
                // Android Auto needs the Bluetooth radio to itself while it is being woken.
                while (busy(c)) { state.value = State.Waiting("Aspetto che Android Auto finisca di collegarsi"); delay(3000) }
                var pipe: Pipe? = null
                try {
                    state.value = State.Connecting
                    pipe = open(c, p)
                    val e = Elm(pipe)
                    state.value = State.Searching
                    if (!e.start(p.obdProtocol)) throw IOException("l’adattatore c’è ma l’auto non risponde. Accendi il quadro")
                    p.obdProtocol = e.protocol
                    val all = HashSet<Int>()
                    for (base in listOf(0x00, 0x20, 0x40)) { if (base != 0 && base !in all) break; e.pid(base).forEach { all += ObdProtocol.supported(base, it) } }
                    supported = all; elm = e; state.value = State.Live; pause = 10_000L
                    poll(e)
                } catch (e: CancellationException) { throw e }
                catch (e: SecurityException) { state.value = State.Waiting("Manca il permesso Bluetooth") }
                catch (e: Exception) { Log.i("Obd", "ended: ${e.message}"); state.value = State.Waiting(when {
                        e is java.net.SocketException || e is java.net.SocketTimeoutException -> "Adattatore non raggiungibile: controlla Wi-Fi e quadro"
                        e.message == "chiuso" -> "Collegamento perso, riprovo"
                        else -> (e.message ?: "collegamento perso").replaceFirstChar { it.uppercase() }
                    }) }
                finally { elm = null; pipe?.close(); values.value = emptyMap(); battery.value = null }
                delay(pause); pause = (pause * 2).coerceAtMost(60_000)
            }
        }
    }

    fun stop() { job?.cancel(); job = null; elm = null; state.value = State.Off; values.value = emptyMap(); battery.value = null; report.value = null }
    fun restart(c: Context) { stop(); start(c) }

    private fun busy(c: Context): Boolean {
        val s = App.provide(c).commManager.connectionState.value
        return s is CommManager.ConnectionState.Connecting
    }

    @SuppressLint("MissingPermission")
    private fun open(c: Context, p: Prefs): Pipe {
        if (p.obd == ObdLink.WIFI) return Tcp(c, p.obdHost.substringBefore(':'), p.obdHost.substringAfter(':', "35000").toIntOrNull() ?: 35000)
        val a = (c.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: throw IOException("Bluetooth assente")
        if (p.obdMac.isEmpty()) throw IOException("scegli l’adattatore")
        val d = a.getRemoteDevice(p.obdMac)
        return if (p.obd == ObdLink.BLE) Ble(c, d) else Spp(d)
    }

    private suspend fun poll(e: Elm) {
        val list = Pid.values().filter { it.id in supported }
        val fast = list.filter { it.fast }; val slow = list.filter { !it.fast }
        var i = 0; var dead = 0
        while (currentCoroutineContext().isActive) {
            val batch = fast + if (slow.isEmpty()) emptyList() else listOf(slow[i % slow.size])
            var any = false
            for (p in batch) turn.withLock {
                val d = e.pid(p.id).firstOrNull { it.size >= p.bytes }
                if (d != null) { any = true; values.value = values.value + (p to p.read(d)) }
            }
            if (i++ % 15 == 0) turn.withLock { e.ask("ATRV").firstOrNull()?.filter { it.isDigit() || it == '.' }?.toFloatOrNull()?.let { battery.value = it } }
            dead = if (any || batch.isEmpty()) 0 else dead + 1
            if (dead > 8) throw IOException("quadro spento")
            delay(if (batch.isEmpty()) 2000 else 120)
        }
    }

    /** Everything a workshop reader shows first. Throws while the car is not there. */
    suspend fun diagnose(): Report = withContext(Dispatchers.IO) {
        turn.withLock {
            val e = elm ?: throw IOException("l’auto non è collegata")
            fun codes(m: Int) = try { ObdProtocol.codes(e.query("%02X".format(m), 6000), m, e.can) } catch (x: IOException) { emptyList() }
            val st = e.pid(1).mapNotNull(ObdProtocol::status).let { l -> l.firstOrNull { it.lamp } ?: l.maxByOrNull { it.monitors.size } }
            val stored = codes(3)
            val frozen = if (stored.isEmpty()) null else try {
                fun ff(p: Pid) = e.query("02%02X00".format(p.id)).values.flatten().firstOrNull { it.size >= 3 + p.bytes && it[0] == 0x42 && it[1] == p.id }?.let { p.show(p.read(it.copyOfRange(3, it.size))) }
                listOfNotNull(ff(Pid.GIRI), ff(Pid.VELOCITA), ff(Pid.ACQUA)).joinToString(", ").ifEmpty { null }
            } catch (x: IOException) { null }
            val vin = try { ObdProtocol.vin(e.query("0902", 6000), e.can) } catch (x: IOException) { null }
            Report(stored, codes(7), codes(0x0A), st, vin, frozen).also { report.value = it }
        }
    }

    /** Asks the car to forget its codes. True when it agreed. */
    suspend fun clear(): Boolean = withContext(Dispatchers.IO) {
        turn.withLock {
            val e = elm ?: throw IOException("l’auto non è collegata")
            e.query("04", 8000).values.flatten().any { it.isNotEmpty() && it[0] == 0x44 }
        }
    }

    data class Advice(val text: String, val urgent: Boolean)

    /** Plain readings against ordinary limits. It points at things to check; it does not replace a mechanic. */
    fun advice(v: Map<Pid, Float>, volts: Float?, r: Report?): List<Advice> = buildList {
        val on = (v[Pid.GIRI] ?: 0f) > 400
        v[Pid.ACQUA]?.let { if (it >= 115) add(Advice("Motore a ${it.toInt()} °C: accosta appena puoi e lascialo raffreddare", true)) else if (it >= 107) add(Advice("Motore caldo, ${it.toInt()} °C: tienilo d’occhio", false)) }
        v[Pid.OLIO]?.let { if (it >= 135) add(Advice("Olio a ${it.toInt()} °C: riduci l’andatura", true)) }
        val u = volts ?: v[Pid.TENSIONE]
        if (u != null) {
            // Smart alternators drop below 13 V on purpose, so only clearly low values count while running.
            if (on && u < 12.2f) add(Advice("Con motore acceso ci sono solo %.1f V: alternatore o cinghia da controllare".format(u), true))
            else if (u > 15.2f) add(Advice("Tensione alta, %.1f V: regolatore dell’alternatore da controllare".format(u), true))
            else if (!on && v.containsKey(Pid.GIRI) && u < 11.9f) add(Advice("Batteria bassa, %.1f V a motore spento".format(u), false))
        }
        v[Pid.CORREZIONE_LUNGA]?.let { if (kotlin.math.abs(it) >= 20) add(Advice("La centralina corregge molto la miscela (${it.toInt()}%): possibile perdita d’aria o problema di alimentazione", false)) }
        if (r?.status?.lamp == true) add(Advice("La spia motore è accesa, ${r.status.count} codici registrati", false))
    }
}
