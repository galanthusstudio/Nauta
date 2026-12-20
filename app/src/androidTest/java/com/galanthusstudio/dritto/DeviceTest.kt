package com.galanthusstudio.dritto

import android.graphics.Bitmap
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Prova vera sull'emulatore: cerca un indirizzo, calcola il percorso coi server reali e lo guida con un GPS simulato. */
@OptIn(ExperimentalTestApi::class)
class DeviceTest {
    @get:Rule(order = 0) val perm: GrantPermissionRule = GrantPermissionRule.grant(*listOfNotNull(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION, if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.POST_NOTIFICATIONS else null).toTypedArray())
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val garbatella = P(41.8600, 12.4870)

    private fun shot(n: String, map: Boolean = true) { ui.waitForIdle(); if (map) { MapCtl.idle = false; var w = 0; Thread.sleep(2500); while (!MapCtl.idle && w++ < 40) Thread.sleep(500); Thread.sleep(1500); ins.runOnMainSync { Log.i("DRITTO", "MAPPA $n ${MapCtl.last?.report()}") } } else Thread.sleep(2500); ins.uiAutomation.takeScreenshot()?.let { b -> File(ins.targetContext.getExternalFilesDir(null), "$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } } }
    private fun fix(p: P, bearing: Double, speed: Double) = ins.runOnMainSync { Hub.onFix(Location(LocationManager.GPS_PROVIDER).apply { latitude = p.lat; longitude = p.lon; this.bearing = bearing.toFloat(); this.speed = speed.toFloat(); accuracy = 6f; time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() }) }
    private fun at(r: Route, d: Double): Pair<P, Double> {
        val i = r.cum.indexOfLast { it <= d }.coerceIn(0, r.points.size - 2); val a = r.points[i]; val b = r.points[i + 1]
        val t = ((d - r.cum[i]) / (r.cum[i + 1] - r.cum[i]).coerceAtLeast(.01)).coerceIn(0.0, 1.0)
        return P(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t) to Geo.bearing(a, b)
    }

    @Before fun prep() { ins.runOnMainSync { Hub.gps(false); Hub.testing = true }; fix(garbatella, 0.0, 0.0) }

    @Test fun t1_dallaRicercaAllArrivo() {
        Thread.sleep(9000); shot("01-mappa")
        ui.onNodeWithTag("cerca").performClick()
        ui.onNodeWithTag("campo").performTextInput("via del corso 18 roma")
        ui.waitUntilAtLeastOneExists(hasTestTag("luogo"), 20000); Thread.sleep(1500); shot("02-ricerca", false)
        ui.onAllNodesWithTag("luogo")[0].performClick()
        ui.waitUntil(40000) { Hub.routes.isNotEmpty() || Hub.error != null }
        assertNull(Hub.error); Thread.sleep(6000); shot("03-percorso")
        ins.runOnMainSync { for (r in Hub.routes) { assertTrue("partenza fuori", MapCtl.last!!.shows(r.points.first())); assertTrue("arrivo fuori", MapCtl.last!!.shows(r.points.last())) } }
        val r = Hub.route!!
        Log.i("DRITTO", "PERCORSO ${r.meters} m ${r.seconds} s, ${Hub.routes.size} alternative; dest ${Hub.dest}")
        r.maneuvers.forEach { Log.i("DRITTO", "MANOVRA ${it.turn} ${it.exit} | ${it.text} | ${it.alert} | ${it.now} | ${it.after}") }
        NavService.spoken.clear()
        ui.onNodeWithTag("avvia").performClick(); ui.waitForIdle()
        var d = 0.0; var i = 0
        while (d < r.length + 12 && i < 2000) {
            val (p, b) = at(r, d); fix(p, b, 12.0)
            Hub.step?.let { if (!it.arrived) assertFalse("fuori strada a $d", it.offRoute) }
            Thread.sleep(if (i <= 26) 1000 else 150) // un pezzo in tempo reale, per la mappa
            if (i == 8) shot("04-guida"); if (i == 26) shot("05-guida")
            d += if (i < 26) 12 else 24; i++
        }
        NavService.spoken.forEach { Log.i("DRITTO", "VOCE $it") }
        assertTrue("non arrivato", Hub.step!!.arrived); shot("06-arrivo")
        ui.onNodeWithTag("termina").performClick(); ui.waitForIdle(); assertFalse(Hub.navigating); Thread.sleep(3000); shot("07-fine")
    }

    @Test fun t2_ricalcolo() {
        ins.runOnMainSync { Hub.go(Place("Piramide", "Roma", P(41.8763, 12.4810))) }
        ui.waitUntil(40000) { Hub.routes.isNotEmpty() || Hub.error != null }; val old = Hub.route!!
        ins.runOnMainSync { Hub.changeTheme(Theme.NIGHT); Hub.start() }
        for (k in 0..6) { val (p, b) = at(old, k * 10.0); fix(p, b, 10.0); Thread.sleep(1000) }
        shot("08-notte")
        // sbaglia strada: si allontana verso sud
        for (k in 1..14) { fix(P(41.8600 - k * 0.0002, 12.4870), 180.0, 10.0); Thread.sleep(1000); if (Hub.route !== old && !Hub.rerouting) break }
        shot("09-ricalcolo"); assertNotSame(old, Hub.route)
        ins.runOnMainSync { Hub.stop(); Hub.changeTheme(Theme.DAY) }
    }

    @Test fun t3_schermate() {
        ui.onNodeWithText("Luoghi").performClick(); shot("10-luoghi", false)
        ui.onNodeWithText("Impostazioni").performClick(); shot("11-impostazioni", false)
    }

    @Test fun t4_serverDiRiserva() = runBlocking {
        val r = Api.osrm(garbatella, P(41.8763, 12.4810), Mode.CAR, null).first()
        r.maneuvers.forEach { Log.i("DRITTO", "OSRM ${it.turn} ${it.text} | ${it.after}") }
        assertEquals(Turn.ARRIVE, r.maneuvers.last().turn); assertTrue(r.maneuvers.zipWithNext().all { (a, b) -> a.begin <= b.begin })
        Thread.sleep(1200)
        for (m in listOf(Mode.WALK, Mode.BIKE)) { assertTrue(Api.route(garbatella, P(41.8763, 12.4810), m, Avoid(), null).isNotEmpty()) }
        val a = Api.route(P(41.9, 12.5), P(45.46, 9.19), Mode.CAR, Avoid(tolls = true), null).first()
        Log.i("DRITTO", "SENZA PEDAGGI ${a.meters} ${a.toll}"); assertFalse(a.toll)
    }

    @Test fun t5_civici() = runBlocking {
        for (q in listOf("via giulio cesare 2 roma", "via tuscolana 500 roma", "via appia nuova 100 roma", "via casilina 300 roma", "via ostiense 160 roma", "via nomentana 200", "via roma 12 frascati", "corso vittorio emanuele 30 napoli", "via garibaldi 5 torino")) {
            val l = Api.search(q, garbatella)
            Log.i("DRITTO", "CIVICO $q -> " + l.take(3).joinToString(" | ") { "${it.name} [${it.detail}] n=${it.number}" })
            assertTrue("nessun risultato per $q", l.isNotEmpty())
            val first = l.first(); val rome = q.endsWith("roma") // le altre città sono solo registrate
            if (rome) assertTrue("manca il civico in ${first.name}", first.name.contains(Api.civic(q)!!))
            val town = Api.townWords(q); if (rome && town.isNotEmpty()) assertEquals("città sbagliata per $q: ${first.detail}", town.joinToString(" "), first.city.lowercase())
            if (rome && first.number.isNotEmpty()) {
                val r = Api.locateNumber(first)
                Log.i("DRITTO", "CIVICO   trovato: ${r.name} [${r.detail}] esatto=${r.exact} a ${Geo.dist(r.at, first.at).toInt()} m dalla via")
                assertTrue(Geo.dist(r.at, first.at) < 25000); assertEquals("", r.number)
            }
            Thread.sleep(2500)
        }
        // ricerca di riserva
        val n = Api.parseNominatim("""[{"lat":"41.9","lon":"12.5","category":"highway","name":"Via Tuscolana","address":{"road":"Via Tuscolana","city":"Roma","postcode":"00181"}}]""", "via tuscolana 500")
        assertEquals("Via Tuscolana, 500", n.first().name); assertEquals("500", n.first().number)
    }

    @Test fun t6_voci() {
        var n = -1
        NavService.voices(ins.targetContext) { n = it.size; it.forEach { v -> Log.i("DRITTO", "VOCE-TTS ${v.name} q=${v.quality} rete=${v.isNetworkConnectionRequired}") } }
        var w = 0; while (n < 0 && w++ < 40) Thread.sleep(250)
        Log.i("DRITTO", "VOCI ITALIANE $n")
        ui.onNodeWithText("Impostazioni").performClick(); ui.onNodeWithText("Voce del telefono").performScrollTo(); shot("12-voci", false)
    }
}
