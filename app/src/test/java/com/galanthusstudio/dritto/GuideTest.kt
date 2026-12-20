package com.galanthusstudio.dritto

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos

class GuideTest {
    // 1 km a nord, poi 1 km a est, poi arrivo
    private val k = 1 / 111195.0
    private val o = P(41.86, 12.48)
    private fun at(n: Double, e: Double) = P(o.lat + n * k, o.lon + e * k / cos(Math.toRadians(41.86)))
    private fun route(): Route {
        val pts = (0..10).map { at(it * 100.0, 0.0) } + (1..10).map { at(1000.0, it * 100.0) }
        val ms = listOf(
            Maneuver(Turn.DEPART, "Vai a nord", "", "", "Continua per 1 chilometro.", 0, 1000.0, 80.0),
            Maneuver(Turn.RIGHT, "Svolta a destra", "Svolta a destra in Via Roma.", "Svolta a destra in Via Roma.", "Continua per 1 chilometro.", 10, 1000.0, 80.0),
            Maneuver(Turn.ARRIVE, "Arrivo", "", "", "", 20, 0.0, 0.0))
        return Route(pts, ms, 2000.0, 160.0, false)
    }

    @Test fun guidaCompleta() {
        val g = Guide(route(), Mode.CAR); val said = ArrayList<String>(); var last: Step? = null
        for (i in 0..145) {
            val d = i * 14.0
            val noise = if (i % 2 == 0) 6.0 else -6.0
            val p = if (d <= 1000) at(d, noise) else at(1000 + noise, minOf(d - 1000, 1000.0))
            last = g.update(p, if (d <= 1000) 0.0 else 90.0, 14.0, 8.0)
            assertFalse("fuori strada a $d", last.offRoute)
            said += last.say
        }
        println(said)
        assertEquals(listOf("Tra 300 metri, svolta a destra in Via Roma.", "Svolta a destra in Via Roma.", "Continua per 1 chilometro.", "Tra 300 metri sarai arrivato.", "Sei arrivato a destinazione."), said)
        assertTrue(last!!.arrived)
    }

    @Test fun svoltaSbagliata() {
        val g = Guide(route(), Mode.CAR); var n = 0
        for (i in 0..70) g.update(at(i * 14.0, 0.0), 0.0, 14.0, 8.0)
        for (i in 1..10) { n++; if (g.update(at(1000 + i * 14.0, 0.0), 0.0, 14.0, 8.0).offRoute) break }
        assertTrue("ricalcolo troppo lento: $n", n <= 7)
    }

    @Test fun inversioneDiMarcia() {
        val g = Guide(route(), Mode.CAR); var n = 0
        for (i in 0..40) g.update(at(i * 14.0, 0.0), 0.0, 14.0, 8.0)
        for (i in 1..10) { n++; if (g.update(at(560 - i * 14.0, 0.0), 180.0, 14.0, 8.0).offRoute) break }
        assertEquals(3, n)
    }

    @Test fun unSaltoDelGpsNonRicalcola() {
        val g = Guide(route(), Mode.CAR)
        for (i in 0..20) g.update(at(i * 14.0, 0.0), 0.0, 14.0, 8.0)
        assertFalse(g.update(at(290.0, 120.0), 0.0, 14.0, 8.0).offRoute)
        assertFalse(g.update(at(308.0, 0.0), 0.0, 14.0, 8.0).offRoute)
    }

    @Test fun galleria() { // 700 m senza GPS, poi si riaggancia
        val g = Guide(route(), Mode.CAR)
        for (i in 0..20) g.update(at(i * 14.0, 0.0), 0.0, 14.0, 8.0)
        val s = g.update(at(980.0, 0.0), 0.0, 14.0, 8.0)
        assertEquals(980.0, s.done, 5.0); assertFalse(s.offRoute)
    }

    @Test fun numeri() {
        assertEquals("1 chilometro", Say.meters(1010.0)); assertEquals("1,5 chilometri", Say.meters(1480.0))
        assertEquals("350 metri".length, 9); assertEquals("1 h 5 min", Say.time(3900.0)); assertEquals("2,3 km", Say.short(2310.0))
        assertEquals("1 km", Say.short(960.0))
        val d = Geo.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 1e5)
        assertEquals(38.5, d[0].lat, 1e-9); assertEquals(-126.453, d[2].lon, 1e-9)
        assertEquals(1.0, Geo.angle(0.0, 359.0), 1e-9); assertEquals(180.0, Geo.angle(10.0, 190.0), 1e-9)
    }

    @Test fun primaIndirizzo() {
        fun f(p: String) = """{"geometry":{"coordinates":[12.47,41.9]},"properties":{$p,"street":"Via del Corso","housenumber":"18","city":"Roma","countrycode":"IT"}}"""
        val l = Api.parsePlaces("""{"features":[${f("\"name\":\"Museo\"")},${f("\"osm_key\":\"place\"")}]}""", "via del corso 18 roma")
        assertEquals(listOf("Via del Corso, 18", "Museo"), l.map { it.name })
    }

    @Test fun civici() {
        assertEquals("12", Api.civic("via roma 12")); assertEquals("12A", Api.civic("via roma, 12a roma")); assertEquals("5/B", Api.civic("via po 5/b"))
        assertNull(Api.civic("via roma")); assertEquals("4", Api.civic("via 4 novembre")) // il controllo sul nome della via si fa dopo
        val st = """{"geometry":{"coordinates":[12.5,41.88]},"properties":{"osm_key":"highway","name":"Via Tuscolana","city":"Roma","countrycode":"IT"}}"""
        val nov = """{"geometry":{"coordinates":[12.5,41.88]},"properties":{"osm_key":"highway","name":"Via 4 Novembre","city":"Roma","countrycode":"IT"}}"""
        val a = Api.parsePlaces("""{"features":[$st]}""", "via tuscolana 500 roma").first()
        assertEquals("Via Tuscolana, 500", a.name); assertEquals("500", a.number); assertEquals("Roma", a.city)
        val b = Api.parsePlaces("""{"features":[$nov]}""", "via 4 novembre roma").first()
        assertEquals("Via 4 Novembre", b.name); assertEquals("", b.number); assertEquals("Via 4 Novembre", b.street)
    }

    @Test fun stessaVia() {
        assertTrue(Api.sameStreet("via garibaldi 5 torino", "Via Giuseppe Garibaldi")); assertFalse(Api.sameStreet("via roma 12 frascati", "Via del Fontanile Tuscolano")); assertFalse(Api.sameStreet("via giulio cesare 2 roma", "Via Giulio Cesare Ceccarelli")); assertTrue(Api.sameStreet("via giulio cesare 2 roma", "Viale Giulio Cesare")); assertFalse(Api.sameStreet("via roma 12 frascati", "Via Frascati")); assertTrue(Api.sameStreet("via roma 12 frascati", "Via Roma"))
        assertTrue(Api.sameStreet("corso vittorio emanuele 30 napoli", "Corso Vittorio Emanuele III")); assertEquals(listOf("frascati"), Api.townWords("via roma 12 frascati"))
        assertEquals(emptyList<String>(), Api.townWords("via roma 12"))
    }

    @Test fun frasi() {
        assertEquals("Svolta a destra, poi svolta a sinistra su Via Roma.", Api.tidy("Svolta a destra. poi Svolta a sinistra su Via Roma."))
        assertEquals("Entra nella rotonda e prendi la seconda uscita per Via Roma.", Api.tidy("Entra nella rotonda e prendi la 2a uscita per Via Roma."))
    }
}
