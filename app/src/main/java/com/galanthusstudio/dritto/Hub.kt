package com.galanthusstudio.dritto

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        org.maplibre.android.MapLibre.getInstance(this)
        // le zone già viste restano nel telefono e si aprono anche senza rete
        runCatching { org.maplibre.android.offline.OfflineManager.getInstance(this).setMaximumAmbientCacheSize(300L * 1024 * 1024, null) }
        Hub.init(this)
    }
}

enum class Theme(val label: String) { AUTO("Automatico"), DAY("Giorno"), NIGHT("Notte") }

/** Stato unico dell'app: posizione, destinazione, percorso, guida, luoghi salvati, impostazioni. Si usa dal thread principale. */
@SuppressLint("StaticFieldLeak", "MissingPermission")
object Hub {
    lateinit var ctx: Context
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefs by lazy { ctx.getSharedPreferences("dritto", Context.MODE_PRIVATE) }

    fun init(c: Context) { ctx = c.applicationContext; load() }

    // ---- impostazioni e luoghi
    var voice by mutableStateOf(true); private set
    var voiceName by mutableStateOf<String?>(null); private set
    var theme by mutableStateOf(Theme.AUTO); private set
    var avoid by mutableStateOf(Avoid()); private set
    var home by mutableStateOf<Place?>(null); private set
    var work by mutableStateOf<Place?>(null); private set
    val saved = mutableStateListOf<Place>()
    val recent = mutableStateListOf<Place>()

    private fun load() {
        voice = prefs.getBoolean("voice", true); voiceName = prefs.getString("vn", null); theme = Theme.entries[prefs.getInt("theme", 0)]; mode = Mode.entries[prefs.getInt("mode", 0)]
        avoid = Avoid(prefs.getBoolean("a1", false), prefs.getBoolean("a2", false), prefs.getBoolean("a3", false))
        fun one(k: String) = prefs.getString(k, null)?.let { Place.of(JSONObject(it)) }
        fun many(k: String) = JSONArray(prefs.getString(k, "[]")).let { a -> (0 until a.length()).map { Place.of(a.getJSONObject(it)) } }
        home = one("home"); work = one("work"); saved.clear(); saved += many("saved"); recent.clear(); recent += many("recent")
    }
    private fun store() {
        fun arr(l: List<Place>) = JSONArray().apply { l.forEach { put(it.json()) } }.toString()
        prefs.edit().putBoolean("voice", voice).putString("vn", voiceName).putInt("theme", theme.ordinal).putInt("mode", mode.ordinal)
            .putBoolean("a1", avoid.tolls).putBoolean("a2", avoid.highways).putBoolean("a3", avoid.ferries)
            .putString("home", home?.json()?.toString()).putString("work", work?.json()?.toString())
            .putString("saved", arr(saved)).putString("recent", arr(recent)).apply()
    }
    fun changeVoice(v: Boolean) { voice = v; if (!v) NavService.hush(); store() }
    fun changeVoiceName(n: String?) { voiceName = n; store(); NavService.preview(ctx) }
    fun changeTheme(t: Theme) { theme = t; store() }
    fun changeAvoid(a: Avoid) { avoid = a; store(); if (dest != null && !navigating) plan() }
    fun changeHome(p: Place?) { home = p?.copy(); store() }
    fun changeWork(p: Place?) { work = p?.copy(); store() }
    fun isSaved(p: Place) = saved.any { it.at == p.at }
    fun toggleSaved(p: Place) { if (!saved.removeAll { it.at == p.at }) saved.add(0, p); store() }
    fun clearRecent() { recent.clear(); store() }

    // ---- posizione
    var here by mutableStateOf<Location?>(null); private set
    var gpsOff by mutableStateOf(false); private set
    var gpsWeak by mutableStateOf(false); private set
    private var lastGps = 0L
    private val lm by lazy { ctx.getSystemService(LocationManager::class.java) }
    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) = onFix(l)
        override fun onProviderEnabled(p: String) { gpsOff = !lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }
        override fun onProviderDisabled(p: String) { gpsOff = !lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }
        @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
    }
    private var watch: Job? = null
    var testing = false // nelle prove le posizioni arrivano dal test

    fun allowed() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun coarse() = allowed() || ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Accende il GPS quando l'app è aperta o si sta navigando; altrimenti lo spegne (batteria). */
    fun gps(on: Boolean) {
        if (testing) return
        watch?.cancel(); lm.removeUpdates(listener)
        if (!on || !coarse()) return
        val all = lm.allProviders
        gpsOff = !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
        if (here == null) all.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }?.let { here = it }
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) if (p in all)
            runCatching { lm.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper()) }
        watch = scope.launch { while (true) { delay(2000); gpsWeak = navigating && SystemClock.elapsedRealtime() - lastGps > 6000 } }
    }

    fun onFix(l: Location) {
        val now = SystemClock.elapsedRealtime()
        if (l.provider == LocationManager.GPS_PROVIDER) { lastGps = now; gpsWeak = false }
        else if (navigating || now - lastGps < 15000) return // in guida conta solo il GPS vero
        here = l
        if (navigating) follow(l)
        else origin?.let { if (dest != null && fresh(l) && Geo.dist(it, P(l.latitude, l.longitude)) > 300) plan() } // eravamo altrove: si ricalcola
    }

    // ---- destinazione e percorso
    var dest by mutableStateOf<Place?>(null); private set
    var mode by mutableStateOf(Mode.CAR); private set
    var routes by mutableStateOf<List<Route>>(emptyList()); private set
    var chosen by mutableStateOf(0); private set
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    private var job: Job? = null
    private var origin: P? = null // da dove è stato calcolato il percorso in anteprima
    private fun fresh(l: Location?) = l != null && SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos < 60_000_000_000L && (!l.hasAccuracy() || l.accuracy < 200)
    val route get() = routes.getOrNull(chosen)

    fun go(p: Place) {
        if (p.number.isNotEmpty()) { // prima si trova il civico, poi si calcola il percorso
            job?.cancel(); dest = p; routes = emptyList(); error = null; busy = true
            job = scope.launch {
                val r = try { Api.locateNumber(p) } catch (e: CancellationException) { throw e } catch (e: Exception) { p.copy(number = "", exact = false) }
                go(r)
            }
            return
        }
        dest = p; recent.removeAll { it.at == p.at || (it.name == p.name && it.detail == p.detail) }; recent.add(0, p)
        while (recent.size > 20) recent.removeAt(recent.size - 1)
        store(); plan()
    }
    fun changeMode(m: Mode) { mode = m; store(); plan() }
    fun choose(i: Int) { chosen = i }
    fun cancel() { job?.cancel(); dest = null; routes = emptyList(); error = null; busy = false }

    /** Posizione scelta sulla mappa tenendo premuto. */
    fun goPoint(p: P) { scope.launch { go(Api.reverse(p) ?: Place("Punto sulla mappa", "%.5f, %.5f".format(java.util.Locale.US, p.lat, p.lon), p)) } }

    fun plan() {
        val to = dest ?: return
        job?.cancel(); routes = emptyList(); chosen = 0; error = null; busy = true; origin = null
        job = scope.launch {
            try {
                var waited = 0
                // l'ultima posizione nota può essere vecchia di ore: si aspetta quella vera
                while (!fresh(here) && waited < 30) { delay(500); waited++ }
                val h = here ?: run { error = if (!coarse()) "Serve il permesso per la posizione" else if (gpsOff) "Il GPS è spento" else "Non trovo ancora la tua posizione"; return@launch }
                val p = P(h.latitude, h.longitude); origin = p
                routes = Api.route(p, to.at, mode, avoid, null)
            } catch (e: CancellationException) { throw e }
            catch (e: NoRoute) { error = e.message }
            catch (e: Exception) { error = "Non riesco a calcolare il percorso. Controlla la connessione." }
            finally { if (isActive) busy = false }
        }
    }

    // ---- guida
    var navigating by mutableStateOf(false); private set
    var step by mutableStateOf<Step?>(null); private set
    var rerouting by mutableStateOf(false); private set
    private var guide: Guide? = null
    private var nextTry = 0L

    fun start() {
        val r = route ?: return
        guide = Guide(r, mode); step = null; navigating = true; rerouting = false; nextTry = 0; lastGps = SystemClock.elapsedRealtime()
        routes = listOf(r); chosen = 0
        if (!testing) ContextCompat.startForegroundService(ctx, Intent(ctx, NavService::class.java))
        NavService.say(ctx, r.maneuvers.first().text)
        here?.let { if (it.provider == LocationManager.GPS_PROVIDER) follow(it) }
    }

    fun stop() {
        navigating = false; guide = null; step = null; rerouting = false; NavService.hush()
        job?.cancel(); ctx.stopService(Intent(ctx, NavService::class.java)); cancel()
    }

    private fun follow(l: Location) {
        val g = guide ?: return; val p = P(l.latitude, l.longitude)
        val heading = if (l.hasBearing() && l.speed > 2.5f) l.bearing.toDouble() else null
        val s = g.update(p, heading, l.speed.toDouble(), if (l.hasAccuracy()) l.accuracy.toDouble() else 20.0)
        step = s
        s.say.forEach { NavService.say(ctx, it) }
        NavService.refresh()
        if (s.offRoute && !rerouting && SystemClock.elapsedRealtime() > nextTry) reroute(p, heading)
    }

    private fun reroute(p: P, heading: Double?) {
        val to = dest ?: return; rerouting = true
        job = scope.launch {
            try {
                val r = Api.route(p, to.at, mode, avoid, heading).first()
                if (!navigating) return@launch
                routes = listOf(r); chosen = 0; guide = Guide(r, mode); nextTry = SystemClock.elapsedRealtime() + 5000
                NavService.say(ctx, "Ho ricalcolato il percorso.")
                here?.let { follow(it) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { nextTry = SystemClock.elapsedRealtime() + 5000 } // senza rete: si tiene il percorso vecchio e si riprova
            finally { rerouting = false }
        }
    }
}
