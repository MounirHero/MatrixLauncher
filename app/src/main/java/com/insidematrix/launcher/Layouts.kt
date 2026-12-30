package com.insidematrix.launcher

enum class Block(val title: String) {
    MAPPA("Mappa"), VELOCITA("Velocità"), MUSICA("Musica"), OROLOGIO("Orologio"), SVOLTA("Prossima svolta"),
    TELEFONO("Android Auto e CarPlay"), VIAGGIO("Computer di viaggio"), BUSSOLA("Bussola"), AUTO("Dati dell’auto"), APP("App preferite"), WIDGET("Widget")
}

/** A block on the 24 by 12 board. */
data class Slot(val block: Block, var x: Int, var y: Int, var w: Int, var h: Int, val widget: Int = -1) {
    fun clamp() {
        w = w.coerceIn(3, COLS); h = h.coerceIn(2, ROWS)
        x = x.coerceIn(0, COLS - w); y = y.coerceIn(0, ROWS - h)
    }

    companion object {
        const val COLS = 24
        const val ROWS = 12
        fun write(l: List<Slot>) = l.joinToString(";") { "${it.block.name},${it.x},${it.y},${it.w},${it.h},${it.widget}" }
        fun parse(s: String): List<Slot> = s.split(';').mapNotNull { part ->
            val f = part.split(',')
            val b = Block.values().firstOrNull { it.name == f[0] }
            val n = f.drop(1).mapNotNull(String::toIntOrNull)
            if (b == null || n.size != 5) null else Slot(b, n[0], n[1], n[2], n[3], n[4]).apply { clamp() }
        }
    }
}

private fun s(b: Block, x: Int, y: Int, w: Int, h: Int) = Slot(b, x, y, w, h)

/** An interface is a starting arrangement; everything in it can be moved afterwards. */
enum class Style(val title: String, val hint: String, val map: MapMode, val gauge: Gauge, val clock: ClockKind, val slots: List<Slot>) {
    SEGNALETICA("Segnaletica", "Mappa intera, velocità grande", MapMode.INTERA, Gauge.CIFRE, ClockKind.DIGITALE, listOf(
        s(Block.MAPPA, 7, 3, 17, 5), s(Block.SVOLTA, 0, 0, 10, 3), s(Block.OROLOGIO, 19, 0, 5, 2),
        s(Block.VELOCITA, 0, 7, 7, 5), s(Block.TELEFONO, 7, 10, 9, 2), s(Block.MUSICA, 16, 8, 8, 4))),
    STRUMENTI("Strumenti", "Un grande quadrante al centro", MapMode.PARTE, Gauge.LANCETTA, ClockKind.DIGITALE, listOf(
        s(Block.VELOCITA, 7, 0, 10, 12), s(Block.MAPPA, 0, 3, 7, 9), s(Block.SVOLTA, 0, 0, 7, 3), s(Block.OROLOGIO, 17, 0, 7, 3),
        s(Block.MUSICA, 17, 3, 7, 5), s(Block.TELEFONO, 17, 8, 7, 2), s(Block.VIAGGIO, 17, 10, 7, 2))),
    MOSAICO("Mosaico", "Tanti blocchi, tutto a vista", MapMode.PARTE, Gauge.CIFRE, ClockKind.DIGITALE, listOf(
        s(Block.MAPPA, 0, 0, 14, 8), s(Block.SVOLTA, 0, 0, 9, 3), s(Block.VELOCITA, 14, 0, 6, 5), s(Block.OROLOGIO, 20, 0, 4, 2),
        s(Block.BUSSOLA, 20, 2, 4, 3), s(Block.MUSICA, 14, 5, 10, 4), s(Block.APP, 0, 8, 14, 2), s(Block.VIAGGIO, 0, 10, 14, 2),
        s(Block.TELEFONO, 14, 9, 10, 3))),
    ESSENZIALE("Essenziale", "Solo quello che serve guidando", MapMode.NASCOSTA, Gauge.CIFRE, ClockKind.DIGITALE, listOf(
        s(Block.MAPPA, 16, 3, 8, 7), s(Block.VELOCITA, 3, 2, 13, 8), s(Block.OROLOGIO, 0, 0, 5, 2), s(Block.SVOLTA, 14, 0, 10, 3),
        s(Block.TELEFONO, 0, 10, 10, 2), s(Block.MUSICA, 10, 10, 14, 2))),
    DIVISO("Diviso", "Metà mappa, metà comandi", MapMode.PARTE, Gauge.ARCO, ClockKind.DIGITALE, listOf(
        s(Block.MAPPA, 0, 0, 12, 12), s(Block.SVOLTA, 0, 0, 10, 3), s(Block.VELOCITA, 12, 0, 8, 6), s(Block.OROLOGIO, 20, 0, 4, 3),
        s(Block.BUSSOLA, 20, 3, 4, 3), s(Block.MUSICA, 12, 6, 12, 4), s(Block.TELEFONO, 12, 10, 12, 2))),
    PANORAMA("Panorama", "Lo sfondo in primo piano", MapMode.NASCOSTA, Gauge.CIFRE, ClockKind.DIGITALE, listOf(
        s(Block.MAPPA, 15, 3, 9, 5), s(Block.OROLOGIO, 0, 0, 9, 4), s(Block.SVOLTA, 14, 0, 10, 3), s(Block.VELOCITA, 0, 8, 6, 4),
        s(Block.MUSICA, 6, 8, 9, 4), s(Block.VIAGGIO, 15, 8, 9, 2), s(Block.TELEFONO, 15, 10, 9, 2))),
    RALLY("Rally", "Nastro della velocità e dati di viaggio", MapMode.PARTE, Gauge.NASTRO, ClockKind.DIGITALE, listOf(
        s(Block.VELOCITA, 0, 0, 16, 5), s(Block.SVOLTA, 16, 0, 8, 3), s(Block.OROLOGIO, 16, 3, 8, 2), s(Block.MAPPA, 0, 5, 12, 7),
        s(Block.VIAGGIO, 12, 5, 12, 2), s(Block.BUSSOLA, 12, 7, 4, 2), s(Block.TELEFONO, 16, 7, 8, 2), s(Block.MUSICA, 12, 9, 12, 3))),
    CLASSICO("Classico", "Due quadranti come una volta", MapMode.PARTE, Gauge.LANCETTA, ClockKind.ANALOGICO, listOf(
        s(Block.VELOCITA, 0, 0, 9, 9), s(Block.OROLOGIO, 15, 0, 9, 9), s(Block.MAPPA, 9, 3, 6, 6), s(Block.SVOLTA, 9, 0, 6, 3),
        s(Block.MUSICA, 0, 9, 12, 3), s(Block.TELEFONO, 12, 9, 12, 3))),
    BACHECA("Bacheca", "Spazio libero per i widget delle app", MapMode.PARTE, Gauge.CIFRE, ClockKind.DIGITALE, listOf(
        s(Block.MAPPA, 0, 0, 8, 7), s(Block.VELOCITA, 0, 7, 8, 5), s(Block.OROLOGIO, 8, 0, 8, 2), s(Block.APP, 16, 0, 8, 2),
        s(Block.SVOLTA, 0, 0, 8, 3), s(Block.TELEFONO, 8, 10, 8, 2), s(Block.MUSICA, 16, 10, 8, 2)))
}
