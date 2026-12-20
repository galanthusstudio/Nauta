package com.galanthusstudio.dritto

import kotlin.math.*

/** Calcoli puri (niente Android): si provano anche sul computer. */
data class P(val lat: Double, val lon: Double)

enum class Mode(val label: String, val valhalla: String, val osrm: String) {
    CAR("Auto", "auto", "routed-car"), WALK("A piedi", "pedestrian", "routed-foot"), BIKE("Bici", "bicycle", "routed-bike")
}

enum class Turn { DEPART, ARRIVE, STRAIGHT, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT, UTURN, SHARP_LEFT, LEFT, SLIGHT_LEFT, ROUNDABOUT, FERRY }

class Maneuver(
    val turn: Turn, val text: String, val alert: String, val now: String, val after: String,
    val begin: Int, val meters: Double, val seconds: Double, val exit: Int = 0,
)

class Route(val points: List<P>, val maneuvers: List<Maneuver>, val meters: Double, val seconds: Double, val toll: Boolean) {
    /** distanza dall'inizio per ogni punto */
    val cum = DoubleArray(points.size).also { for (i in 1 until points.size) it[i] = it[i - 1] + Geo.dist(points[i - 1], points[i]) }
    val length get() = cum.last()
}

object Geo {
    private const val R = 6371008.8
    fun dist(a: P, b: P): Double {
        val dLat = Math.toRadians(b.lat - a.lat); val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
        return 2 * R * asin(min(1.0, sqrt(h)))
    }
    fun bearing(a: P, b: P): Double {
        val y = (b.lon - a.lon) * cos(Math.toRadians((a.lat + b.lat) / 2))
        return (Math.toDegrees(atan2(y, b.lat - a.lat)) + 360) % 360
    }
    fun angle(a: Double, b: Double): Double = abs(((a - b + 540) % 360 + 360) % 360 - 180)

    /** punto più vicino sul tratto a-b: (frazione 0..1, distanza in metri) */
    fun project(p: P, a: P, b: P): Pair<Double, Double> {
        val k = cos(Math.toRadians(p.lat)); val m = Math.toRadians(1.0) * R
        val bx = (b.lon - a.lon) * k * m; val by = (b.lat - a.lat) * m
        val px = (p.lon - a.lon) * k * m; val py = (p.lat - a.lat) * m
        val l = bx * bx + by * by
        val t = if (l == 0.0) 0.0 else ((px * bx + py * by) / l).coerceIn(0.0, 1.0)
        return t to hypot(px - t * bx, py - t * by)
    }

    fun decode(s: String, precision: Double = 1e6): List<P> {
        val out = ArrayList<P>(); var i = 0; var lat = 0L; var lon = 0L
        fun next(): Long {
            var r = 0L; var sh = 0
            while (true) { val c = s[i++].code - 63; r = r or ((c and 31).toLong() shl sh); sh += 5; if (c < 32) break }
            return if (r and 1L == 1L) (r shr 1).inv() else r shr 1
        }
        while (i < s.length) { lat += next(); lon += next(); out += P(lat / precision, lon / precision) }
        return out
    }
}

object Say {
    /** distanza da pronunciare */
    fun meters(m: Double): String = when {
        m >= 950 -> { val k = if (m >= 9500) (m / 1000).roundToInt().toDouble() else (m / 500).roundToInt() / 2.0
            if (k == 1.0) "1 chilometro" else num(k) + " chilometri" }
        m >= 300 -> "${(m / 100).roundToInt() * 100} metri"
        m >= 100 -> "${(m / 50).roundToInt() * 50} metri"
        else -> "${max(10, (m / 10).roundToInt() * 10)} metri"
    }
    /** distanza da mostrare */
    fun short(m: Double): String = when {
        m >= 99500 -> "${(m / 1000).roundToInt()} km"
        m >= 950 -> num((m / 100).roundToInt() / 10.0) + " km"
        m >= 100 -> "${(m / 50).roundToInt() * 50} m"
        else -> "${(m / 10).roundToInt() * 10} m"
    }
    fun time(s: Double): String { val m = max(1, (s / 60).roundToInt()); return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min" }
    private fun num(k: Double) = if (k == floor(k)) k.toInt().toString() else k.toString().replace('.', ',')
}

/** Stato della guida dopo ogni posizione GPS. */
class Step(
    val done: Double, val at: P, val bearing: Double, val next: Int, val toNext: Double,
    val remainM: Double, val remainS: Double, val offRoute: Boolean, val arrived: Boolean, val say: List<String>,
)

/** Segue il percorso: aggancia la posizione, sceglie la prossima svolta, decide cosa dire e quando si è fuori strada. */
class Guide(val route: Route, private val mode: Mode) {
    private val pts = route.points
    private var done = 0.0
    private var started = false
    private var off = 0
    private var arrived = false
    private var lastNext = -1
    private val said = IntArray(route.maneuvers.size)

    private class Hit(val along: Double, val away: Double, val seg: Int, val t: Double)

    private fun nearest(p: P, from: Double, to: Double): Hit? {
        var best: Hit? = null
        for (i in 0 until pts.size - 1) {
            if (route.cum[i + 1] < from) continue
            if (route.cum[i] > to) break
            val (t, d) = Geo.project(p, pts[i], pts[i + 1])
            if (best == null || d < best.away - 0.01) best = Hit(route.cum[i] + t * (route.cum[i + 1] - route.cum[i]), d, i, t)
        }
        return best
    }

    fun update(p: P, bearing: Double?, speed: Double, accuracy: Double): Step {
        val limit = max(if (mode == Mode.CAR) 35.0 else 25.0, min(accuracy, 60.0) * 1.3)
        // prima vicino a dove eravamo (così su strade parallele, anse e incroci non salta), poi ovunque
        var h = nearest(p, done - 40, done + max(150.0, speed * 8))
        if (h == null || h.away > limit) {
            val g = nearest(p, 0.0, route.length)
            // avanti sì, indietro solo all'inizio: se si torna indietro è una deviazione e si ricalcola
            if (g != null && (h == null || g.away < h.away) && (!started || g.along > done)) h = g
        }
        h!!
        val a = pts[h.seg]; val b = pts[h.seg + 1]
        val dir = Geo.bearing(a, b)
        val wrongWay = bearing != null && speed > 2.5 && Geo.angle(bearing, dir) > 120
        val bad = (h.away > limit && accuracy < 80) || wrongWay
        off = if (bad) off + 1 else 0
        if (h.away <= limit && !wrongWay) { done = if (started) max(done - 15, h.along) else h.along; started = true }

        val ms = route.maneuvers
        var n = ms.indexOfFirst { route.cum[it.begin] > done + 3 && it.turn != Turn.DEPART }
        if (n < 0) n = ms.size - 1
        val toNext = max(0.0, route.cum[ms[n].begin] - done)
        val remainM = max(0.0, route.length - done)
        val cur = max(0, n - 1)
        val curLen = max(1.0, route.cum[ms[n].begin] - route.cum[ms[cur].begin])
        val remainS = ms[cur].seconds * (toNext / curLen).coerceIn(0.0, 1.0) + (n until ms.size).sumOf { ms[it].seconds }

        val say = ArrayList<String>()
        if (remainM < (if (mode == Mode.CAR) 30 else 15) && h.away < limit && !arrived) { arrived = true; say += "Sei arrivato a destinazione." }
        else if (!arrived && !bad) {
            val (prep, now) = when (mode) {
                Mode.CAR -> (speed * 22).coerceIn(180.0, 700.0) to (speed * 5).coerceIn(30.0, 140.0)
                Mode.BIKE -> 130.0 to 30.0
                Mode.WALK -> 60.0 to 15.0
            }
            if (n != lastNext) {
                if (lastNext >= 0 && n > lastNext && toNext > prep * 2.5 && ms[cur].after.isNotBlank()) say += ms[cur].after
                lastNext = n
            }
            val m = ms[n]; val last = m.turn == Turn.ARRIVE
            val stage = when { toNext <= now -> 3; toNext <= prep -> 2; speed > 22 && toNext <= 2000 -> 1; else -> 0 }
            if (stage > said[n]) {
                when {
                    stage == 3 -> if (!last) say += m.now
                    stage == 2 && toNext < now * 1.5 -> {}
                    stage == 1 && toNext < 1300 -> {}
                    last -> say += "Tra ${Say.meters(toNext)} sarai arrivato."
                    else -> say += "Tra ${Say.meters(toNext)}, ${m.alert.replaceFirstChar { it.lowercase() }}"
                }
                said[n] = stage
            }
        }
        val at = if (h.away <= limit) P(a.lat + (b.lat - a.lat) * h.t, a.lon + (b.lon - a.lon) * h.t) else p
        return Step(done, at, dir, n, toNext, remainM, remainS, off >= 3 && !arrived, arrived, say)
    }
}
