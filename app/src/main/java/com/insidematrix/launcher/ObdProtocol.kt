package com.insidematrix.launcher

/** Turning adapter text into bytes and bytes into meaning. No Android here, so all of it is tested on its own. */
object ObdProtocol {
    val ERRORS = listOf("UNABLE TO CONNECT", "NO DATA", "BUS INIT", "CAN ERROR", "BUS ERROR", "BUS BUSY", "FB ERROR", "DATA ERROR", "BUFFER FULL", "STOPPED", "ACT ALERT", "LV RESET", "?")

    private fun hex(s: String): IntArray? =
        if (s.length % 2 != 0 || s.any { Character.digit(it, 16) < 0 }) null else IntArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16) }

    /**
     * Lines as sent with headers on, to one payload per control unit. [protocol] is the ELM number:
     * 6 and 8 are CAN with 11 bit addresses, 7 and 9 with 29 bit, 1 to 5 the older buses.
     */
    fun payloads(lines: List<String>, protocol: Int): Map<String, List<IntArray>> {
        val out = LinkedHashMap<String, MutableList<IntArray>>()
        class Long(val size: Int, val data: ArrayList<Int>, var next: Int)
        val open = HashMap<String, Long>()
        for (raw in lines) {
            val l = raw.filter { !it.isWhitespace() }.uppercase()
            if (protocol >= 6) {
                val head = if (protocol == 7 || protocol == 9) 8 else 3
                if (l.length < head + 4) continue
                val ecu = l.substring(0, head)
                if (ecu.any { Character.digit(it, 16) < 0 }) continue
                val b = hex(l.substring(head)) ?: continue
                when (b[0] shr 4) {
                    0 -> { val n = b[0] and 15; if (n in 1 until b.size) out.getOrPut(ecu) { ArrayList() } += b.copyOfRange(1, 1 + n) }
                    1 -> if (b.size >= 3) open[ecu] = Long((b[0] and 15 shl 8) or b[1], ArrayList(b.drop(2)), 1)
                    2 -> open[ecu]?.let { m -> if (b[0] and 15 == m.next) { m.data += b.drop(1); m.next = m.next + 1 and 15 } else open.remove(ecu) }
                }
                open[ecu]?.let { m -> if (m.data.size >= m.size) { out.getOrPut(ecu) { ArrayList() } += m.data.take(m.size).toIntArray(); open.remove(ecu) } }
            } else {
                val b = hex(l) ?: continue
                if (b.size < 5) continue // three header bytes, data, checksum
                out.getOrPut(l.substring(4, 6)) { ArrayList() } += b.copyOfRange(3, b.size - 1)
            }
        }
        return out.toSortedMap() // the engine answers from the lowest address
    }

    fun code(a: Int, b: Int) = "PCBU"[a shr 6].toString() + (a shr 4 and 3) + "%X%02X".format(a and 15, b)

    /** Trouble codes in answers to 03, 07 and 0A. CAN puts a count first, the older buses do not. */
    fun codes(answers: Map<String, List<IntArray>>, mode: Int, can: Boolean): List<String> =
        answers.values.flatten().filter { it.isNotEmpty() && it[0] == mode + 0x40 }.flatMap { p ->
            val d = p.drop(if (can) 2 else 1)
            (0 until d.size / 2).map { d[it * 2] to d[it * 2 + 1] }.filter { it.first != 0 || it.second != 0 }.map { code(it.first, it.second) }
        }.distinct()

    fun vin(answers: Map<String, List<IntArray>>, can: Boolean): String? = answers.values.map { list ->
        list.filter { it.size > 3 && it[0] == 0x49 && it[1] == 2 }.let { l -> if (can) l.take(1) else l.sortedBy { it[2] } }.flatMap { it.drop(3) }
            .filter { it in 0x30..0x5A }.map { it.toChar() }.joinToString("")
    }.firstOrNull { it.length == 17 }

    fun supported(base: Int, d: IntArray): Set<Int> = (0 until minOf(32, d.size * 8)).filter { d[it / 8] shr (7 - it % 8) and 1 == 1 }.map { base + it + 1 }.toSet()

    data class Monitor(val name: String, val ready: Boolean)
    data class Status(val lamp: Boolean, val count: Int, val diesel: Boolean, val monitors: List<Monitor>)

    /** Answer to 01 01, without the first two bytes. */
    fun status(d: IntArray): Status? {
        if (d.size < 4) return null
        val diesel = d[1] and 8 != 0
        val m = ArrayList<Monitor>()
        listOf("Mancate accensioni", "Sistema carburante", "Componenti").forEachIndexed { i, n -> if (d[1] shr i and 1 == 1) m += Monitor(n, d[1] shr (4 + i) and 1 == 0) }
        val names = if (diesel) listOf("Catalizzatore NMHC", "Filtro NOx", null, "Pressione turbo", null, "Sensore gas di scarico", "Filtro antiparticolato", "EGR e fasatura")
        else listOf("Catalizzatore", "Catalizzatore riscaldato", "Vapori carburante", "Aria secondaria", null, "Sonda lambda", "Riscaldatore sonda", "EGR e fasatura")
        names.forEachIndexed { i, n -> if (n != null && d[2] shr i and 1 == 1) m += Monitor(n, d[3] shr i and 1 == 0) }
        return Status(d[0] and 0x80 != 0, d[0] and 0x7F, diesel, m)
    }
}

/** What the car can tell, in the units a driver reads. */
enum class Pid(val id: Int, val bytes: Int, val title: String, val unit: String, val fast: Boolean, val read: (IntArray) -> Float) {
    GIRI(0x0C, 2, "Giri motore", "giri", true, { (it[0] * 256 + it[1]) / 4f }),
    VELOCITA(0x0D, 1, "Velocità", "km/h", true, { it[0].toFloat() }),
    ACQUA(0x05, 1, "Temperatura motore", "°C", false, { it[0] - 40f }),
    OLIO(0x5C, 1, "Temperatura olio", "°C", false, { it[0] - 40f }),
    CARICO(0x04, 1, "Carico motore", "%", true, { it[0] / 2.55f }),
    ACCELERATORE(0x11, 1, "Farfalla", "%", true, { it[0] / 2.55f }),
    SERBATOIO(0x2F, 1, "Carburante", "%", false, { it[0] / 2.55f }),
    CONSUMO(0x5E, 2, "Consumo istantaneo", "L/h", false, { (it[0] * 256 + it[1]) / 20f }),
    ARIA(0x10, 2, "Portata aria", "g/s", false, { (it[0] * 256 + it[1]) / 100f }),
    ASPIRAZIONE(0x0F, 1, "Aria aspirata", "°C", false, { it[0] - 40f }),
    COLLETTORE(0x0B, 1, "Pressione collettore", "kPa", false, { it[0].toFloat() }),
    ESTERNA(0x46, 1, "Temperatura esterna", "°C", false, { it[0] - 40f }),
    TENSIONE(0x42, 2, "Tensione centralina", "V", false, { (it[0] * 256 + it[1]) / 1000f }),
    CORREZIONE_BREVE(0x06, 1, "Correzione miscela breve", "%", false, { it[0] / 1.28f - 100 }),
    CORREZIONE_LUNGA(0x07, 1, "Correzione miscela lunga", "%", false, { it[0] / 1.28f - 100 }),
    BATTERIA_IBRIDA(0x5B, 1, "Batteria ibrida", "%", false, { it[0] / 2.55f }),
    ACCESO_DA(0x1F, 2, "Motore acceso da", "min", false, { (it[0] * 256 + it[1]) / 60f }),
    KM_CON_SPIA(0x21, 2, "Km con spia accesa", "km", false, { (it[0] * 256 + it[1]).toFloat() }),
    KM_DA_AZZERAMENTO(0x31, 2, "Km dall’ultima cancellazione", "km", false, { (it[0] * 256 + it[1]).toFloat() });

    /** For the home screen, where four have to fit side by side. */
    val short get() = when (this) {
        GIRI -> "Motore"; ACQUA -> "Acqua"; OLIO -> "Olio"; CARICO -> "Carico"; CONSUMO -> "Consumo"; ARIA -> "Aria"; ASPIRAZIONE -> "Aspirata"; COLLETTORE -> "Collettore"
        ESTERNA -> "Esterno"; TENSIONE -> "Tensione"; CORREZIONE_BREVE -> "Mix breve"; CORREZIONE_LUNGA -> "Mix lunga"; BATTERIA_IBRIDA -> "Batteria"; ACCESO_DA -> "Acceso da"
        KM_CON_SPIA -> "Con spia"; KM_DA_AZZERAMENTO -> "Da reset"; else -> title
    }

    fun show(v: Float) = if (unit == "V" || unit == "L/h") "%.1f %s".format(v, unit) else "${Math.round(v)} $unit"
}

/** Generic codes only: what comes after P1, P3 or U1 is decided by each maker. */
object Dtc {
    fun explain(code: String): String {
        KNOWN[code]?.let { return it }
        if (code.startsWith("P030") && code[4] in '1'..'9') return "Mancata accensione nel cilindro ${code[4]}"
        if (code.startsWith("P020") && code[4] in '1'..'8') return "Circuito dell’iniettore del cilindro ${code[4]}"
        if (code.startsWith("P035") && code[4] in '1'..'8') return "Bobina di accensione ${code[4]}, circuito"
        val maker = code[1] == '1' || code[0] == 'P' && code[1] == '3' && code[2] < '4'
        val area = when (code[0]) {
            'B' -> "Carrozzeria e abitacolo"
            'C' -> "Telaio: freni, sterzo o sospensioni"
            'U' -> "Comunicazione tra centraline"
            else -> when (code[2]) {
                '0', '1', '2' -> "Alimentazione aria e carburante"; '3' -> "Accensione"; '4' -> "Controllo emissioni"
                '5' -> "Velocità, minimo e ingressi ausiliari"; '6' -> "Centralina e uscite"; '7', '8', '9' -> "Cambio"; else -> "Propulsione ibrida o elettrica"
            }
        }
        return area + if (maker) ". Codice del costruttore: cercalo con marca e modello" else ""
    }

    private val KNOWN = mapOf(
        "P0010" to "Fasatura albero a camme aspirazione, circuito attuatore", "P0011" to "Fasatura aspirazione troppo anticipata", "P0014" to "Fasatura scarico troppo anticipata",
        "P0016" to "Albero motore e albero a camme non in fase", "P0030" to "Riscaldatore sonda lambda a monte, circuito", "P0036" to "Riscaldatore sonda lambda a valle, circuito",
        "P0087" to "Pressione carburante troppo bassa", "P0088" to "Pressione carburante troppo alta", "P0100" to "Debimetro, circuito", "P0101" to "Debimetro fuori campo",
        "P0102" to "Debimetro, segnale basso", "P0103" to "Debimetro, segnale alto", "P0106" to "Sensore pressione collettore fuori campo", "P0107" to "Sensore pressione collettore, segnale basso",
        "P0108" to "Sensore pressione collettore, segnale alto", "P0110" to "Sensore temperatura aria, circuito", "P0112" to "Sensore temperatura aria, segnale basso", "P0113" to "Sensore temperatura aria, segnale alto",
        "P0115" to "Sensore temperatura motore, circuito", "P0116" to "Sensore temperatura motore fuori campo", "P0117" to "Sensore temperatura motore, segnale basso", "P0118" to "Sensore temperatura motore, segnale alto",
        "P0120" to "Sensore farfalla o pedale, circuito", "P0121" to "Sensore farfalla o pedale fuori campo", "P0122" to "Sensore farfalla, segnale basso", "P0123" to "Sensore farfalla, segnale alto",
        "P0125" to "Motore troppo freddo per la regolazione", "P0128" to "Il motore non raggiunge la temperatura: spesso è il termostato", "P0130" to "Sonda lambda a monte, circuito",
        "P0131" to "Sonda lambda a monte, segnale basso", "P0132" to "Sonda lambda a monte, segnale alto", "P0133" to "Sonda lambda a monte, risposta lenta", "P0134" to "Sonda lambda a monte non attiva",
        "P0135" to "Riscaldatore sonda lambda a monte", "P0136" to "Sonda lambda a valle, circuito", "P0137" to "Sonda lambda a valle, segnale basso", "P0138" to "Sonda lambda a valle, segnale alto",
        "P0140" to "Sonda lambda a valle non attiva", "P0141" to "Riscaldatore sonda lambda a valle", "P0170" to "Correzione miscela, banco 1", "P0171" to "Miscela troppo magra, banco 1", "P0172" to "Miscela troppo ricca, banco 1",
        "P0174" to "Miscela troppo magra, banco 2", "P0175" to "Miscela troppo ricca, banco 2", "P0190" to "Sensore pressione rail, circuito", "P0191" to "Sensore pressione rail fuori campo",
        "P0217" to "Motore surriscaldato: fermati e fallo raffreddare", "P0234" to "Turbo, pressione eccessiva", "P0299" to "Turbo, pressione insufficiente", "P0300" to "Mancate accensioni su più cilindri",
        "P0325" to "Sensore di battito, circuito", "P0335" to "Sensore giri motore, circuito", "P0336" to "Sensore giri motore, segnale irregolare", "P0340" to "Sensore albero a camme, circuito", "P0341" to "Sensore albero a camme, segnale irregolare",
        "P0380" to "Candelette, circuito", "P0400" to "Ricircolo gas di scarico (EGR), flusso", "P0401" to "EGR, flusso insufficiente", "P0402" to "EGR, flusso eccessivo", "P0403" to "EGR, circuito", "P0404" to "EGR fuori campo",
        "P0420" to "Catalizzatore poco efficiente, banco 1", "P0430" to "Catalizzatore poco efficiente, banco 2", "P0440" to "Impianto vapori carburante", "P0441" to "Vapori carburante, flusso errato", "P0442" to "Vapori carburante, piccola perdita",
        "P0443" to "Valvola vapori carburante, circuito", "P0455" to "Vapori carburante, grossa perdita: controlla il tappo del serbatoio", "P0456" to "Vapori carburante, perdita minima", "P0460" to "Sensore livello carburante, circuito",
        "P0470" to "Sensore pressione gas di scarico", "P0480" to "Ventola di raffreddamento, circuito", "P0500" to "Sensore velocità veicolo", "P0505" to "Regolazione del minimo", "P0506" to "Minimo troppo basso", "P0507" to "Minimo troppo alto",
        "P0520" to "Sensore pressione olio, circuito", "P0524" to "Pressione olio troppo bassa: spegni il motore", "P0560" to "Tensione impianto elettrico", "P0562" to "Tensione impianto troppo bassa", "P0563" to "Tensione impianto troppo alta",
        "P0571" to "Interruttore freno, circuito", "P0600" to "Comunicazione interna centralina", "P0601" to "Memoria centralina", "P0605" to "Errore interno centralina", "P0606" to "Processore centralina", "P0670" to "Modulo candelette, circuito",
        "P0700" to "Centralina cambio: ha codici suoi", "P0715" to "Sensore giri ingresso cambio", "P0720" to "Sensore giri uscita cambio", "P0730" to "Rapporto cambio errato", "P0740" to "Frizione del convertitore",
        "P2002" to "Filtro antiparticolato poco efficiente", "P2015" to "Posizione collettore di aspirazione", "P2096" to "Miscela dopo catalizzatore troppo magra", "P2097" to "Miscela dopo catalizzatore troppo ricca",
        "P20EE" to "Catalizzatore NOx (SCR) poco efficiente", "P2135" to "Sensori farfalla in disaccordo", "P2263" to "Turbo, prestazioni", "P2452" to "Sensore pressione filtro antiparticolato", "P2453" to "Pressione filtro antiparticolato fuori campo",
        "P2458" to "Rigenerazione filtro antiparticolato troppo lunga", "P2463" to "Filtro antiparticolato pieno di fuliggine", "U0001" to "Rete CAN ad alta velocità", "U0100" to "Nessuna comunicazione con la centralina motore",
        "U0101" to "Nessuna comunicazione con il cambio", "U0121" to "Nessuna comunicazione con l’ABS", "U0140" to "Nessuna comunicazione con la carrozzeria", "U0155" to "Nessuna comunicazione con il quadro strumenti")
}
