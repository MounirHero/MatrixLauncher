package com.insidematrix.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.PathParser

/**
 * Everything that can stand for the car on the map, seen from above with its nose up, on a 100 by 100 sheet.
 * One shape per line: "m" repeats it mirrored, "~" makes it flicker, "@x,y" spins it around that point. Then the colour
 * (B body, D darker body, L lighter body, K black, G glass, W white, R red, Y yellow, O orange, S steel, N dark grey, V green, C cyan)
 * and the shape: r for a rounded rectangle, o for an ellipse, p for a path.
 */
enum class Ride(val title: String, val group: String, val art: String) {
    FRECCIA("Freccia", "Semplici", """
        W p M50 4 L88 92 L50 74 L12 92 Z
        B p M50 14 L79 83 L50 69 L21 83 Z"""),
    PUNTO("Punto", "Semplici", """
        W o 50 50 34 34
        B o 50 50 26 26
        W p M50 2 L62 18 L38 18 Z"""),
    AUTO("Auto", "Strada", """
        m K r 25 18 9 18 3
        m K r 25 64 9 18 3
        m D p M30 36 L20 34 L21 40 L30 42 Z
        B p M36 6 Q50 1 64 6 Q71 9 72 22 L73 80 Q72 92 64 95 L36 95 Q28 92 27 80 L28 22 Q29 9 36 6 Z
        G p M33 33 Q50 24 67 33 L63 45 Q50 41 37 45 Z
        L r 36 47 28 25 5
        G p M37 74 Q50 77 63 74 L66 83 Q50 88 34 83 Z
        m G p M31 38 L35 48 L35 70 L31 78 Z
        m Y p M31 11 L39 8 L38 13 L31 17 Z
        m R r 30 90 10 3 1"""),
    SPORTIVA("Sportiva", "Strada", """
        m K r 21 18 11 19 3
        m K r 20 65 12 21 3
        B p M38 3 Q50 0 62 3 Q74 9 74 24 Q71 38 75 56 L77 82 Q74 94 64 95 L36 95 Q26 94 23 82 L25 56 Q29 38 26 24 Q26 9 38 3 Z
        W r 43 4 4 88 0
        W r 53 4 4 88 0
        G p M34 40 Q50 27 66 40 L62 52 Q50 47 38 52 Z
        D r 37 53 26 17 5
        N p M36 74 L64 74 L67 84 L33 84 Z
        m Y p M29 14 L38 7 L38 11 L31 20 Z
        K r 22 88 56 5 2
        m R r 27 94 13 3 1"""),
    FUORISTRADA("Fuoristrada", "Strada", """
        m K r 18 14 13 21 4
        m K r 18 64 13 21 4
        K r 34 90 32 9 4
        B r 26 6 48 85 7
        D r 30 9 40 20 3
        G r 30 31 40 11 3
        L r 30 43 40 42 3
        S r 32 47 36 2 1
        S r 32 57 36 2 1
        S r 32 67 36 2 1
        S r 32 77 36 2 1
        m Y o 33 8 4 3"""),
    FURGONE("Furgone", "Strada", """
        m K r 24 17 8 17 3
        m K r 24 70 8 17 3
        m D r 17 25 9 5 2
        B p M34 5 Q50 1 66 5 Q73 8 73 18 L73 92 Q73 96 69 96 L31 96 Q27 96 27 92 L27 18 Q27 8 34 5 Z
        G p M31 20 Q50 12 69 20 L67 31 L33 31 Z
        L r 32 35 36 57 3
        D r 49 35 2 57 0
        m Y r 30 7 8 4 2
        m R r 28 93 6 3 1"""),
    CAMION("Camion", "Strada", """
        m K r 24 14 7 13 2
        m K r 24 38 7 11 2
        m K r 24 72 7 11 2
        m K r 24 84 7 11 2
        N r 40 28 20 12 1
        B r 28 4 44 26 6
        G r 32 9 36 8 2
        m D r 20 11 8 4 1
        W r 27 34 46 63 3
        S r 27 34 46 4 1
        B r 33 46 34 38 2
        L r 38 51 24 28 1
        m Y r 30 3 8 3 1
        m R r 29 95 8 3 1"""),
    BUS("Autobus", "Strada", """
        m K r 24 18 7 13 2
        m K r 24 74 7 13 2
        m D r 17 6 9 5 2
        B r 27 3 46 94 7
        G r 31 5 38 9 3
        L r 32 18 36 74 3
        S r 38 26 24 14 3
        S r 38 62 24 14 3
        W r 44 46 12 9 2
        m R r 30 94 8 3 1"""),
    TAXI("Taxi", "Strada", """
        m K r 25 18 9 18 3
        m K r 25 64 9 18 3
        Y p M36 6 Q50 1 64 6 Q71 9 72 22 L73 80 Q72 92 64 95 L36 95 Q28 92 27 80 L28 22 Q29 9 36 6 Z
        G p M33 33 Q50 24 67 33 L63 45 Q50 41 37 45 Z
        G p M37 74 Q50 77 63 74 L66 83 Q50 88 34 83 Z
        m G p M31 38 L35 48 L35 70 L31 78 Z
        W r 37 54 26 10 2
        K r 39 56 5 3 0
        K r 49 56 5 3 0
        K r 44 59 5 3 0
        K r 54 59 5 3 0
        m R r 30 90 10 3 1"""),
    AMBULANZA("Ambulanza", "Strada", """
        m K r 24 17 8 17 3
        m K r 24 70 8 17 3
        W p M34 5 Q50 1 66 5 Q73 8 73 18 L73 92 Q73 96 69 96 L31 96 Q27 96 27 92 L27 18 Q27 8 34 5 Z
        G p M31 18 Q50 10 69 18 L67 28 L33 28 Z
        ~ C r 32 32 16 6 2
        ~ R r 52 32 16 6 2
        O r 27 42 46 4 0
        O r 27 86 46 4 0
        R r 45 50 10 32 1
        R r 34 61 32 10 1"""),
    MONOPOSTO("Monoposto", "Strada", """
        m K r 14 17 16 19 4
        m K r 12 67 18 21 4
        m S p M30 25 L44 30 L44 33 L30 28 Z
        m S p M30 76 L42 70 L42 74 L30 80 Z
        B p M46 3 L54 3 L58 30 Q70 42 69 58 L62 86 L38 86 L31 58 Q30 42 42 30 Z
        B r 20 5 60 7 2
        D r 22 88 56 8 2
        K o 50 43 8 11
        W o 50 44 5 6
        L r 46 57 8 27 3"""),
    MOTO("Moto", "Strada", """
        K r 45 2 10 25 5
        K r 44 72 12 26 5
        S r 24 26 52 4 2
        m K r 20 24 11 8 3
        B p M42 22 Q50 16 58 22 L62 44 Q61 55 55 58 L45 58 Q39 55 38 44 Z
        N p M43 57 L57 57 L60 82 Q50 88 40 82 Z
        G p M43 22 Q50 14 57 22 L54 28 L46 28 Z
        m L p M39 40 L44 34 L45 50 L41 52 Z
        R r 45 84 10 4 2"""),
    BICI("Bicicletta", "Strada", """
        K r 47 2 6 32 3
        K r 47 66 6 32 3
        S r 26 26 48 4 2
        m K r 22 24 12 8 4
        B r 47 26 6 46 3
        m S r 36 55 11 5 1
        K p M50 58 Q59 62 58 76 Q50 81 42 76 Q41 62 50 58 Z"""),
    TRATTORE("Trattore", "Lavoro", """
        m K r 10 50 20 42 5
        m N r 14 54 12 3 1
        m N r 14 63 12 3 1
        m N r 14 72 12 3 1
        m N r 14 81 12 3 1
        m K r 23 12 12 22 4
        S r 30 68 40 6 1
        S r 34 20 32 5 1
        B r 37 4 26 52 5
        D r 41 8 18 3 1
        D r 41 14 18 3 1
        D r 41 20 18 3 1
        K o 58 34 3 3
        B r 31 50 38 40 5
        G r 35 54 30 11 2
        L r 35 67 30 18 3"""),
    MULETTO("Muletto", "Lavoro", """
        S r 34 1 7 34 1
        S r 59 1 7 34 1
        N r 27 31 46 7 2
        m K r 21 40 11 18 3
        m K r 23 74 9 15 3
        B p M29 38 L71 38 L72 84 Q70 96 50 96 Q30 96 28 84 Z
        N r 33 43 34 33 3
        Y r 36 46 28 4 1
        Y r 36 54 28 4 1
        Y r 36 62 28 4 1
        Y r 36 70 28 3 1
        O o 50 87 5 5"""),
    ESCAVATORE("Escavatore", "Lavoro", """
        m K r 14 40 17 54 5
        m N r 16 46 13 3 1
        m N r 16 56 13 3 1
        m N r 16 66 13 3 1
        m N r 16 76 13 3 1
        m N r 16 86 13 3 1
        B r 28 44 44 48 7
        G r 32 48 16 22 3
        D r 32 76 36 12 3
        Y r 53 14 10 52 3
        S r 56 20 4 38 1
        N p M42 3 L74 3 L71 17 L45 17 Z
        m S r 43 1 4 4 0"""),
    RUSPA("Ruspa", "Lavoro", """
        S p M8 8 Q50 1 92 8 L92 17 Q50 11 8 17 Z
        m N r 25 15 5 26 1
        m K r 17 32 15 58 5
        m N r 19 40 11 3 1
        m N r 19 51 11 3 1
        m N r 19 62 11 3 1
        m N r 19 73 11 3 1
        B r 32 24 36 66 5
        D r 38 28 24 20 3
        G r 35 52 30 10 2
        L r 35 63 30 20 3"""),
    CARRO("Carro armato", "Lavoro", """
        m K r 15 20 17 72 5
        m N r 17 28 13 3 1
        m N r 17 40 13 3 1
        m N r 17 52 13 3 1
        m N r 17 64 13 3 1
        m N r 17 76 13 3 1
        B r 30 18 40 76 5
        D r 47 0 6 44 2
        N r 45 0 10 7 2
        D o 50 56 17 19
        L o 50 56 13 15
        N o 56 60 5 5"""),
    TRENO("Treno", "Lavoro", """
        m S r 27 2 3 96 0
        B p M50 2 Q70 4 71 30 L71 97 L29 97 L29 30 Q30 4 50 2 Z
        G p M37 20 Q50 9 63 20 L61 30 Q50 25 39 30 Z
        W r 29 36 42 4 0
        L r 37 46 26 44 3
        S r 42 52 16 9 2
        S r 42 72 16 9 2
        m Y o 38 13 3 3"""),
    AEREO("Aereo", "Aria e spazio", """
        B p M50 34 L98 60 L98 68 L58 58 L42 58 L2 68 L2 60 Z
        B p M50 78 L70 91 L70 96 L50 91 L30 96 L30 91 Z
        m N r 25 44 8 14 4
        W p M50 1 Q58 6 58 24 L57 78 L53 97 L47 97 L43 78 L42 24 Q42 6 50 1 Z
        G p M45 13 Q50 8 55 13 L54 18 L46 18 Z
        D r 48 78 4 18 2"""),
    CACCIA("Caccia", "Aria e spazio", """
        ~ O p M42 91 L58 91 L50 100 Z
        B p M50 26 L90 70 L90 77 L60 72 L40 72 L10 77 L10 70 Z
        D p M50 70 L70 90 L68 95 L50 88 L32 95 L30 90 Z
        B p M50 1 L56 24 L60 62 L58 92 L42 92 L40 62 L44 24 Z
        G p M50 17 Q56 27 53 41 L47 41 Q44 27 50 17 Z
        m R o 23 69 4 4"""),
    ELICOTTERO("Elicottero", "Aria e spazio", """
        B r 47 54 6 38 2
        D r 36 84 28 5 2
        @50,95 N r 41 94 18 2 1
        m S r 29 22 3 40 1
        m S r 31 32 12 2 0
        m S r 31 50 12 2 0
        B p M50 12 Q67 16 66 40 Q64 60 50 64 Q36 60 34 40 Q33 16 50 12 Z
        G p M50 15 Q62 18 62 34 Q50 40 38 34 Q38 18 50 15 Z
        @50,40 K r 3 38 94 4 2
        @50,40 K r 48 -7 4 94 2
        S o 50 40 5 5"""),
    RAZZO("Razzo", "Aria e spazio", """
        ~ O p M38 80 Q50 120 62 80 Z
        ~ Y p M43 80 Q50 104 57 80 Z
        m R p M36 50 L18 78 L20 88 L38 78 Z
        W p M50 0 Q68 18 67 48 L62 82 L38 82 L33 48 Q32 18 50 0 Z
        R p M50 0 Q60 9 64 24 L36 24 Q40 9 50 0 Z
        S o 50 41 10 10
        G o 50 41 7 7
        B r 36 60 28 6 1
        N r 40 80 20 5 1"""),
    SHUTTLE("Shuttle", "Aria e spazio", """
        ~ O p M37 92 L47 92 L42 100 Z
        ~ O p M53 92 L63 92 L58 100 Z
        W p M50 30 L64 48 L90 80 L90 88 L10 88 L10 80 L36 48 Z
        m K p M35 50 L10 80 L10 88 L16 88 L38 54 Z
        W p M50 1 Q62 9 62 30 L62 90 L38 90 L38 30 Q38 9 50 1 Z
        K p M50 1 Q58 6 61 18 L39 18 Q42 6 50 1 Z
        G r 42 20 16 5 2
        B r 43 34 14 40 2
        m N r 38 86 9 7 2"""),
    UFO("UFO", "Aria e spazio", """
        ~ C o 50 50 49 49
        S o 50 50 44 44
        B o 50 50 37 37
        D o 50 50 26 26
        @50,50 Y o 50 11 4 4
        @50,50 Y o 50 89 4 4
        @50,50 R o 11 50 4 4
        @50,50 R o 89 50 4 4
        @50,50 V o 22 22 4 4
        @50,50 V o 78 78 4 4
        @50,50 C o 78 22 4 4
        @50,50 C o 22 78 4 4
        G o 50 50 19 19
        V o 50 50 9 11
        m K o 46 48 2 3"""),
    ASTRONAVE("Astronave", "Aria e spazio", """
        ~ C p M34 88 L44 88 L39 100 Z
        ~ C p M56 88 L66 88 L61 100 Z
        m D p M40 34 L6 70 L4 40 L9 40 L12 58 L40 44 Z
        B p M50 2 L63 40 L72 86 L58 90 L50 82 L42 90 L28 86 L37 40 Z
        L p M50 14 L57 42 L50 74 L43 42 Z
        G o 50 41 5 11
        m R r 4 36 5 9 1
        m N r 33 82 12 8 2"""),
    MONGOLFIERA("Mongolfiera", "Aria e spazio", """
        W o 50 50 46 46
        B p M50 50 L50 4 A46 46 0 0 1 82.5 17.5 Z
        B p M50 50 L96 50 A46 46 0 0 1 82.5 82.5 Z
        B p M50 50 L50 96 A46 46 0 0 1 17.5 82.5 Z
        B p M50 50 L4 50 A46 46 0 0 1 17.5 17.5 Z
        D o 50 50 11 11
        ~ Y o 50 50 6 6"""),
    BARCA("Barca", "Acqua", """
        ~ W p M28 88 L20 100 L36 96 Z
        ~ W p M72 88 L80 100 L64 96 Z
        W p M50 1 Q74 26 74 56 L70 93 L30 93 L26 56 Q26 26 50 1 Z
        O p M50 11 Q67 31 67 56 L64 87 L36 87 L33 56 Q33 31 50 11 Z
        B r 35 42 30 26 4
        G p M37 47 Q50 38 63 47 L61 53 L39 53 Z
        W r 39 73 22 8 3"""),
    MOTOSCAFO("Motoscafo", "Acqua", """
        ~ W p M36 90 L24 101 L50 97 L76 101 L64 90 Z
        B p M50 0 Q70 28 68 60 L65 91 L35 91 L32 60 Q30 28 50 0 Z
        W p M50 9 L55 38 L45 38 Z
        G p M36 46 Q50 36 64 46 L61 54 Q50 48 39 54 Z
        N r 38 56 24 26 4
        m W r 40 60 9 9 2
        W r 40 73 20 7 2
        K r 45 88 10 10 2"""),
    VELIERO("Veliero", "Acqua", """
        O p M50 1 Q72 30 70 62 L64 95 L36 95 L30 62 Q28 30 50 1 Z
        Y p M50 11 Q65 34 63 62 L59 89 L41 89 L37 62 Q35 34 50 11 Z
        W p M50 20 Q82 36 78 48 L22 48 Q18 36 50 20 Z
        W p M50 50 Q90 62 84 77 L16 77 Q10 62 50 50 Z
        B p M50 28 Q64 36 62 48 L38 48 Q36 36 50 28 Z
        N r 48 8 4 84 1"""),
    SOTTOMARINO("Sottomarino", "Acqua", """
        @50,95 S r 36 94 28 3 1
        m D p M40 76 L22 86 L24 91 L42 86 Z
        m D p M38 24 L25 30 L26 34 L38 32 Z
        B p M50 2 Q67 8 66 36 L62 78 Q58 93 50 94 Q42 93 38 78 L34 36 Q33 8 50 2 Z
        D o 50 42 8 18
        L o 50 40 5 11
        Y o 50 34 2.5 2.5"""),
    COCCINELLA("Coccinella", "Divertenti", """
        m K p M34 26 L16 18 L15 21 L32 31 Z
        m K p M24 50 L6 48 L6 52 L24 55 Z
        m K p M28 74 L12 86 L14 89 L32 79 Z
        K o 50 22 19 16
        m W o 42 15 4 4
        B o 50 56 34 38
        K r 48 22 4 72 1
        m K o 33 44 6 6
        m K o 30 64 6 6
        m K o 40 79 5 5"""),
    SQUALO("Squalo", "Divertenti", """
        m D p M36 40 L10 58 L12 63 L37 56 Z
        D p M50 74 L72 97 L50 90 L28 97 Z
        B p M50 1 Q66 16 64 44 L56 80 L50 94 L44 80 L36 44 Q34 16 50 1 Z
        L p M50 6 Q58 18 57 44 L50 78 L43 44 Q42 18 50 6 Z
        D p M50 34 L54 56 L50 60 L46 56 Z
        m K o 40 20 2.5 2.5"""),
    PAPERELLA("Paperella", "Divertenti", """
        ~ W o 50 58 47 40
        Y p M50 28 Q86 34 84 64 Q80 94 50 97 Q20 94 16 64 Q14 34 50 28 Z
        m O p M22 54 Q34 48 38 66 Q36 82 26 80 Q18 70 22 54 Z
        Y o 50 26 20 20
        O p M38 9 Q50 -4 62 9 Q50 16 38 9 Z
        m K o 40 19 3 3""");

    class Layer(val path: Path, val role: Char, val flicker: Boolean, val spin: FloatArray?)

    /** Parsed the first time it is drawn, then kept. */
    val layers: List<Layer> by lazy {
        art.trim().lines().flatMap { line ->
            var t = line.trim(); val twice = t.startsWith("m "); if (twice) t = t.drop(2)
            val flicker = t.startsWith("~ "); if (flicker) t = t.drop(2)
            val spin = if (t.startsWith("@")) t.substringBefore(' ').drop(1).split(',').map { it.toFloat() }.toFloatArray().also { t = t.substringAfter(' ') } else null
            val role = t[0]; val rest = t.substring(4)
            val p = when (t[2]) {
                'p' -> PathParser.createPathFromPathData(rest)
                'r' -> rest.split(' ').map { it.toFloat() }.let { Path().apply { addRoundRect(it[0], it[1], it[0] + it[2], it[1] + it[3], it[4], it[4], Path.Direction.CW) } }
                else -> rest.split(' ').map { it.toFloat() }.let { Path().apply { addOval(it[0] - it[2], it[1] - it[3], it[0] + it[2], it[1] + it[3], Path.Direction.CW) } }
            }
            val one = Layer(p, role, flicker, spin)
            if (!twice) listOf(one) else listOf(one, Layer(Path(p).apply { transform(android.graphics.Matrix().apply { setScale(-1f, 1f, 50f, 0f) }) }, role, flicker, spin))
        }
    }

    val moves get() = layers.any { it.flicker || it.spin != null }

    /** Draws it [size] wide with its middle at 0, 0. [time] in milliseconds drives what turns and flickers. */
    fun draw(c: Canvas, p: Paint, size: Float, body: Int, time: Long = 0) {
        c.save(); c.scale(size / 100, size / 100); c.translate(-50f, -50f); p.style = Paint.Style.FILL
        for (l in layers) {
            p.color = when (l.role) {
                'B' -> body; 'D' -> mix(body, Color.BLACK, .35f); 'L' -> mix(body, Color.WHITE, .3f); 'K' -> 0xFF15181A.toInt(); 'G' -> 0xFF24475C.toInt(); 'W' -> 0xFFF7F7F4.toInt()
                'R' -> 0xFFD8262C.toInt(); 'Y' -> 0xFFFFC928.toInt(); 'O' -> 0xFFF07F1D.toInt(); 'S' -> 0xFFA9B4BA.toInt(); 'N' -> 0xFF4A5358.toInt(); 'V' -> 0xFF62C84A.toInt(); else -> 0xFF4FC3EA.toInt()
            }
            if (l.flicker) p.alpha = (150 + 90 * kotlin.math.sin(time / 90.0 + l.role.code)).toInt()
            if (l.spin != null) { c.save(); c.rotate(time % 1200 * .3f, l.spin[0], l.spin[1]); c.drawPath(l.path, p); c.restore() } else c.drawPath(l.path, p)
            p.alpha = 255
        }
        c.restore()
    }

    companion object {
        private fun mix(a: Int, b: Int, k: Float): Int {
            fun f(s: Int) = ((a shr s and 255) * (1 - k) + (b shr s and 255) * k).toInt()
            return Color.rgb(f(16), f(8), f(0))
        }
    }
}
