package com.galanthusstudio.dritto

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** street/city: la via e il comune, se il luogo è una strada; number: civico chiesto ma ancora da trovare. */
data class Place(val name: String, val detail: String, val at: P, val exact: Boolean = true, val street: String = "", val city: String = "", val number: String = "") {
    fun json() = JSONObject().put("n", name).put("d", detail).put("lat", at.lat).put("lon", at.lon).put("s", street).put("c", city).put("x", exact)
    companion object { fun of(o: JSONObject) = Place(o.getString("n"), o.optString("d"), P(o.getDouble("lat"), o.getDouble("lon")), o.optBoolean("x", true), o.optString("s"), o.optString("c")) }
}

data class Avoid(val tolls: Boolean = false, val highways: Boolean = false, val ferries: Boolean = false)

class NoRoute(m: String) : Exception(m)

/** Servizi liberi su dati OpenStreetMap: Photon (ricerca), Valhalla e OSRM di FOSSGIS (percorsi). Massimo 1 richiesta al secondo. */
object Api {
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()
    private const val AGENT = "Dritto/1.0 (Android; studio.galanthus@gmail.com)"
    private var lastRoute = 0L

    private suspend fun call(r: Request.Builder): Pair<Int, String> = withContext(Dispatchers.IO) {
        http.newCall(r.header("User-Agent", AGENT).build()).execute().use { it.code to (it.body?.string() ?: "") }
    }

    suspend fun search(q: String, near: P?): List<Place> {
        val u = "https://photon.komoot.io/api".toHttpUrl().newBuilder().addQueryParameter("q", q).addQueryParameter("limit", "12")
        // posizione arrotondata (~1 km): basta per dare la precedenza ai posti vicini
        near?.let { u.addQueryParameter("lat", "%.2f".format(java.util.Locale.US, it.lat)).addQueryParameter("lon", "%.2f".format(java.util.Locale.US, it.lon)) }
        val (code, body) = try { call(Request.Builder().url(u.build())) } catch (e: java.io.IOException) { 0 to "" }
        if (code != 200) return nominatim(q, near) // servizio di riserva
        var l = parsePlaces(body, q)
        val town = townWords(q)
        if (near != null && town.isNotEmpty() && l.none { inTown(it, town) }) { // città scritta ma risultati altrove: si cerca senza preferire la zona
            u.removeAllQueryParameters("lat").removeAllQueryParameters("lon")
            runCatching { call(Request.Builder().url(u.build())) }.getOrNull()?.takeIf { it.first == 200 }?.let { l = parsePlaces(it.second, q) }
        }
        val want = civic(q) ?: return l
        val exact = l.filter { it.number.isEmpty() && it.name.endsWith(", $want", true) && sameStreet(q, it.name.substringBeforeLast(",")) }
        if (exact.isNotEmpty() || l.any { it.number.isNotEmpty() && sameStreet(q, it.street) }) return l
        // il civico non c'è e nemmeno la via tra i risultati (es. negozi con lo stesso numero): si cerca la via senza numero
        val q2 = q.split(Regex("[\\s,]+")).filter { it.uppercase() != want }.joinToString(" ").trim()
        // prima la via così com'è scritta, poi senza "via" davanti (a Roma è Viale Giulio Cesare)
        val found = ArrayList<Place>()
        for (qq in listOf(q2, q2.replace(Regex("^(via|viale|v\\.le|corso|piazza|piazzale|largo|vicolo)\\s+", RegexOption.IGNORE_CASE), "")).distinct()) {
            u.setQueryParameter("q", qq).setQueryParameter("limit", "20")
            val (code2, body2) = runCatching { call(Request.Builder().url(u.build())) }.getOrDefault(0 to "")
            if (code2 == 200) found += parsePlaces(body2, qq)
            log("ricerca via '$qq': $code2, ${found.count { it.street.isNotEmpty() }} vie")
            if (found.any { it.street.isNotEmpty() && sameStreet(q, it.street) && (town.isEmpty() || inTown(it, town)) }) break
        }
        val streets = found.filter { it.street.isNotEmpty() && !Regex("\\b${Regex.escape(want)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(it.street) }
            .filter { sameStreet(q, it.street) }.distinctBy { it.street + it.city }.map { it.copy(name = "${it.street}, $want", number = want) }
            .sortedBy { if (inTown(it, town)) 0 else 1 }
            .let { st -> if (town.isEmpty() || st.any { inTown(it, town) }) st else
                runCatching { nominatim(q2, near) }.onFailure { log("nominatim: $it") }.getOrDefault(emptyList()).filter { it.street.isNotEmpty() && inTown(it, town) && sameStreet(q, it.street) }
                    .distinctBy { it.street }.map { it.copy(name = "${it.street}, $want", number = want) } + st }
        return (streets + l.sortedBy { if (sameStreet(q, it.street.ifEmpty { it.name.substringBeforeLast(",") })) 0 else 1 }).distinctBy { it.name + it.detail }
    }

    suspend fun reverse(p: P): Place? = runCatching {
        val (code, body) = call(Request.Builder().url("https://photon.komoot.io/reverse?lat=${p.lat}&lon=${p.lon}"))
        if (code == 200) parsePlaces(body, "").firstOrNull()?.copy(at = p) else null
    }.getOrNull()

    fun parsePlaces(body: String, q: String): List<Place> {
        val streets = ArrayList<Place>()
        val fs = JSONObject(body).getJSONArray("features"); val out = ArrayList<Place>(); val address = ArrayList<Place>()
        val want = civic(q); val number = want != null
        for (i in 0 until fs.length()) {
            val f = fs.getJSONObject(i); val pr = f.getJSONObject("properties"); val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            fun s(k: String) = pr.optString(k, "")
            val house = s("housenumber")
            val street = s("street").let { if (it.isNotEmpty() && house.isNotEmpty()) "$it, $house" else it }
            val name = s("name").ifEmpty { street }.ifEmpty { s("city") }
            if (name.isEmpty()) continue
            val detail = listOf(street, s("district").ifEmpty { s("locality") }, listOf(s("postcode"), s("city")).filter { it.isNotEmpty() }.joinToString(" "), s("county").takeIf { s("city").isEmpty() } ?: "", s("country").takeIf { s("countrycode") != "IT" } ?: "")
                .filter { it.isNotEmpty() && it != name }.distinct().joinToString(" · ")
            val street2 = s("osm_key") == "highway"
            val town = s("city").ifEmpty { s("locality") }.ifEmpty { s("county") }
            val at = P(c.getDouble(1), c.getDouble(0))
            if (street2 && house.isEmpty() && s("name").isNotEmpty()) {
                // una via: se è stato scritto un civico (e non fa parte del nome, come in Via 4 Novembre) lo si cerca dopo
                if (want != null && !Regex("\\b${Regex.escape(want)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(s("name")))
                    streets += Place("${s("name")}, $want", detail, at, true, s("name"), town, want)
                else out += Place(name, detail, at, true, s("name"), town)
                continue
            }
            // chi scrive un civico cerca l'indirizzo: prima quello, poi i locali che hanno lo stesso indirizzo
            val list = if (number && house.isNotEmpty() && s("name").isEmpty() && sameStreet(q, s("street")) && Regex("\\b${Regex.escape(house)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(q)) address else out
            list += Place(name, detail, at, city = town)
        }
        // la via col civico da cercare serve solo se quell'indirizzo non c'è già tra i risultati
        val todo = streets.filter { st -> address.none { norm(it.name).startsWith(norm(st.street)) && it.detail.contains(st.city) } }.distinctBy { it.street + it.city }
        val town = townWords(q)
        fun rank(l: List<Place>) = l.sortedBy { if (inTown(it, town)) 0 else 1 }
        return (rank(address) + rank(todo) + out).distinctBy { it.name + it.detail }
    }

    private val generic = setOf("via", "viale", "piazza", "piazzale", "corso", "largo", "vicolo", "strada", "lungotevere", "della", "delle", "dello", "degli", "dei", "del", "di", "de", "da", "le", "la", "il", "lo")
    private fun words(s: String) = norm2(s).split(" ").filter { it.length >= 2 }
    private fun norm2(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("[^a-z0-9]+"), " ").trim()
    /** La via trovata è quella scritta? Basta il suo nome principale (es. Garibaldi per Via Giuseppe Garibaldi). */
    fun sameStreet(q: String, street: String): Boolean {
        val w = words(street).filter { it !in generic && !Regex("^[ivxl]+$").matches(it) }
        val qw = words(q).toSet() - townWords(q).toSet()
        return w.isEmpty() || w.last() in qw // Via Giulio Cesare Ceccarelli non è Via Giulio Cesare
    }
    /** Le parole scritte dopo il civico: di solito la città (via roma 12 frascati). */
    fun townWords(q: String): List<String> {
        val t = q.split(Regex("[\\s,]+")); val i = t.indexOfLast { Regex("^\\d{1,4}(/?[a-zA-Z]{1,2}|/\\d{1,2})?$").matches(it) }
        return if (i < 0) emptyList() else words(t.drop(i + 1).joinToString(" ")).filter { it.length >= 3 && it !in generic }
    }
    private fun inTown(p: Place, town: List<String>) = town.isNotEmpty() && norm2(p.city) == town.joinToString(" ") // Genzano di Roma non è Roma

    /** Ricerca di riserva (Nominatim, sempre dati OpenStreetMap), se Photon non risponde. */
    private suspend fun nominatim(q: String, near: P?): List<Place> {
        val wait = lastNominatim + 1100 - System.currentTimeMillis(); if (wait > 0) delay(wait); lastNominatim = System.currentTimeMillis()
        val u = "https://nominatim.openstreetmap.org/search".toHttpUrl().newBuilder().addQueryParameter("q", q).addQueryParameter("format", "jsonv2")
            .addQueryParameter("addressdetails", "1").addQueryParameter("limit", "10").addQueryParameter("accept-language", "it")
        near?.let { u.addQueryParameter("viewbox", "${it.lon - 1},${it.lat + 1},${it.lon + 1},${it.lat - 1}") }
        val (code, body) = call(Request.Builder().url(u.build()))
        if (code != 200) throw java.io.IOException("ricerca $code")
        return parseNominatim(body, q)
    }

    fun parseNominatim(body: String, q: String): List<Place> {
        val a = JSONArray(body); val out = ArrayList<Place>(); val want = civic(q)
        for (i in 0 until a.length()) {
            val r = a.getJSONObject(i); val ad = r.optJSONObject("address") ?: JSONObject(); fun s(k: String) = ad.optString(k, "")
            val road = s("road"); val house = s("house_number"); val town = s("city").ifEmpty { s("town") }.ifEmpty { s("village") }.ifEmpty { s("municipality") }
            val at = P(r.getString("lat").toDouble(), r.getString("lon").toDouble())
            val own = r.optString("name")
            val name = when { own.isNotEmpty() && own != road -> own; road.isNotEmpty() && house.isNotEmpty() -> "$road, $house"; road.isNotEmpty() -> road; else -> r.optString("display_name").substringBefore(",") }
            val detail = listOf(if (name.startsWith(road)) "" else listOf(road, house).filter { it.isNotEmpty() }.joinToString(", "), s("suburb").ifEmpty { s("quarter") }, listOf(s("postcode"), town).filter { it.isNotEmpty() }.joinToString(" "))
                .filter { it.isNotEmpty() }.distinct().joinToString(" · ")
            val isRoad = r.optString("category") == "highway"
            out += if (isRoad && want != null && !Regex("\\b${Regex.escape(want)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(road)) Place("$road, $want", detail, at, true, road, town, want)
                else Place(name, detail, at, true, if (isRoad) road else "", town)
        }
        return out.distinctBy { it.name + it.detail }
    }

    /** Il civico scritto nella ricerca: l'ultimo numero (anche 12A, 12/B), se c'è. */
    fun civic(q: String): String? = q.split(Regex("[\\s,]+")).lastOrNull { Regex("^\\d{1,4}(/?[a-zA-Z]{1,2}|/\\d{1,2})?$").matches(it) }?.uppercase()

    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        .replace(Regex("^v\\.?le\\b"), "viale").replace(Regex("^p\\.?za\\b"), "piazza").replace(Regex("[^a-z0-9]"), "")

    private var lastNominatim = 0L
    private fun log(m: String) { runCatching { android.util.Log.i("DRITTO", "API $m") } }

    /**
     * Trova il civico chiesto su una via. Prima il punto esatto (Photon, poi Nominatim che conosce anche le numerazioni a intervalli);
     * se manca, lo stima tra i civici vicini dello stesso lato (in Italia pari da una parte, dispari dall'altra).
     */
    suspend fun locateNumber(p: Place): Place {
        val n = p.number; val base = n.takeWhile { it.isDigit() }.toIntOrNull() ?: return p.copy(number = "")
        val name = "${p.street}, $n"; val where = p.city
        val found = java.util.TreeMap<Int, P>()
        suspend fun photon(k: String) = runCatching {
            val u = "https://photon.komoot.io/api".toHttpUrl().newBuilder().addQueryParameter("q", "${p.street} $k ${p.city}").addQueryParameter("limit", "15")
                .addQueryParameter("lat", p.at.lat.toString()).addQueryParameter("lon", p.at.lon.toString()).build()
            val (code, body) = call(Request.Builder().url(u))
            if (code != 200) { log("civico $k: photon $code"); return@runCatching null }
            val fs = JSONObject(body).getJSONArray("features"); var exact: P? = null
            for (i in 0 until fs.length()) {
                val f = fs.getJSONObject(i); val pr = f.getJSONObject("properties"); val c = f.getJSONObject("geometry").getJSONArray("coordinates")
                val pt = P(c.getDouble(1), c.getDouble(0))
                if (norm(pr.optString("street")) != norm(p.street) || Geo.dist(pt, p.at) > 25000 || (p.city.isNotEmpty() && pr.optString("city").isNotEmpty() && norm(pr.optString("city")) != norm(p.city))) continue
                val h = pr.optString("housenumber").uppercase().replace(" ", ""); val hn = h.takeWhile { it.isDigit() }.toIntOrNull() ?: continue
                if (h == n.replace(" ", "")) exact = pt
                if (hn !in found) found[hn] = pt
            }
            log("civico $k: ${fs.length()} risultati, numeri sulla via ${found.keys}")
            exact
        }.onFailure { log("civico $k: $it") }.getOrNull()
        photon(n)?.let { return Place(name, listOf("Civico trovato", where).filter { it.isNotEmpty() }.joinToString(" · "), it, true, p.street, p.city) }
        runCatching {
            val wait = lastNominatim + 1100 - System.currentTimeMillis(); if (wait > 0) delay(wait); lastNominatim = System.currentTimeMillis()
            val u = "https://nominatim.openstreetmap.org/search".toHttpUrl().newBuilder().addQueryParameter("street", "$n ${p.street}")
                .addQueryParameter("city", p.city).addQueryParameter("countrycodes", "it").addQueryParameter("format", "jsonv2")
                .addQueryParameter("addressdetails", "1").addQueryParameter("limit", "3").addQueryParameter("accept-language", "it").build()
            val (code, body) = call(Request.Builder().url(u))
            if (code == 200) { val a = JSONArray(body)
                for (i in 0 until a.length()) { val r = a.getJSONObject(i); val ad = r.optJSONObject("address") ?: continue
                    val pt = P(r.getString("lat").toDouble(), r.getString("lon").toDouble())
                    if (norm(ad.optString("road")) == norm(p.street) && ad.optString("house_number").takeWhile { it.isDigit() } == base.toString() && Geo.dist(pt, p.at) < 25000)
                        return Place(name, listOf("Civico trovato", where).filter { it.isNotEmpty() }.joinToString(" · "), pt, true, p.street, p.city) } }
        }
        // stima: civici vicini dello stesso lato, allargando la ricerca finché ce n'è uno sotto e uno sopra
        for (d in listOf(2, 10, 30)) {
            val below = { found.headMap(base).keys.lastOrNull { it % 2 == base % 2 } }
            val above = { found.tailMap(base, false).keys.firstOrNull { it % 2 == base % 2 } }
            if (below() != null && above() != null) break
            for (k in listOf(base - d, base + d)) if (k > 0 && k !in found && (if (k < base) below() == null else above() == null)) { photon(k.toString()); delay(700) }
        }
        val same = found.filterKeys { it % 2 == base % 2 }.ifEmpty { found }
        val lo = same.keys.filter { it < base }.maxOrNull(); val hi = same.keys.filter { it > base }.minOrNull()
        return when {
            lo != null && hi != null && hi - lo <= 120 -> { val a = same[lo]!!; val b = same[hi]!!; val t = (base - lo).toDouble() / (hi - lo)
                Place(name, "Posizione stimata tra il $lo e il $hi · $where", P(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t), true, p.street, p.city) }
            lo != null && base - lo <= 20 -> Place(name, "Posizione stimata vicino al $lo · $where", same[lo]!!, true, p.street, p.city)
            hi != null && hi - base <= 20 -> Place(name, "Posizione stimata vicino al $hi · $where", same[hi]!!, true, p.street, p.city)
            found.size >= 2 -> { // numeri lontani: si prolunga la numerazione lungo la via tra i due civici noti più vicini
                val (a, b) = found.keys.sortedBy { kotlin.math.abs(it - base) }.take(2).sorted()
                val pa = found[a]!!; val pb = found[b]!!
                if (b == a || Geo.dist(pa, pb) < 30) Place(name, where, p.at, false, p.street, p.city)
                else { val t = ((base - a).toDouble() / (b - a)).coerceIn(-1.5, 2.5)
                    Place(name, "Posizione stimata dai civici $a e $b · $where", P(pa.lat + (pb.lat - pa.lat) * t, pa.lon + (pb.lon - pa.lon) * t), true, p.street, p.city) }
            }
            else -> Place(name, where, p.at, false, p.street, p.city)
        }
    }

    /** Percorsi trovati, il migliore per primo. */
    suspend fun route(from: P, to: P, mode: Mode, avoid: Avoid, heading: Double?): List<Route> {
        val wait = lastRoute + 1100 - System.currentTimeMillis(); if (wait > 0) delay(wait)
        lastRoute = System.currentTimeMillis()
        val err = try { return valhalla(from, to, mode, avoid, heading) } catch (e: NoRoute) { throw e } catch (e: java.io.IOException) { e } catch (e: org.json.JSONException) { e }
        // server di riserva: non sa evitare pedaggi e autostrade, quindi si usa solo se non sono stati chiesti
        if (mode == Mode.CAR && avoid != Avoid()) throw err
        return osrm(from, to, mode, heading)
    }

    private fun loc(p: P) = JSONObject().put("lat", p.lat).put("lon", p.lon)

    suspend fun valhalla(from: P, to: P, mode: Mode, avoid: Avoid, heading: Double?): List<Route> {
        val a = loc(from); if (heading != null && mode == Mode.CAR) a.put("heading", heading.toInt() % 360).put("heading_tolerance", 60)
        val opt = JSONObject()
        if (mode == Mode.CAR) { if (avoid.tolls) opt.put("use_tolls", 0); if (avoid.highways) opt.put("use_highways", 0) }
        if (avoid.ferries) opt.put("use_ferry", 0)
        val req = JSONObject().put("locations", JSONArray().put(a).put(loc(to))).put("costing", mode.valhalla)
            .put("costing_options", JSONObject().put(mode.valhalla, opt)).put("language", "it-IT").put("units", "kilometers")
        if (heading == null) req.put("alternates", 2)
        val (code, body) = call(Request.Builder().url("https://valhalla1.openstreetmap.de/route").post(req.toString().toRequestBody("application/json".toMediaType())))
        if (code == 400 && JSONObject(body).optInt("error_code") in setOf(154, 170, 171, 441, 442)) throw NoRoute("Nessuna strada trovata per questa destinazione")
        if (code != 200) throw java.io.IOException("percorso $code")
        return parseValhalla(body)
    }

    fun parseValhalla(body: String): List<Route> {
        val o = JSONObject(body); val out = arrayListOf(trip(o.getJSONObject("trip")))
        o.optJSONArray("alternates")?.let { for (i in 0 until it.length()) out += trip(it.getJSONObject(i).getJSONObject("trip")) }
        return out
    }

    private val nth = listOf("prima", "seconda", "terza", "quarta", "quinta", "sesta", "settima", "ottava", "nona", "decima")
    /** Frasi di Valhalla più naturali da leggere e da ascoltare. */
    fun tidy(s: String) = s.replace(Regex("\\b(\\d+)a uscita")) { m -> (nth.getOrNull(m.groupValues[1].toInt() - 1) ?: m.groupValues[1] + "ª") + " uscita" }
        .replace(Regex("[.,]? poi (\\p{L})")) { ", poi " + it.groupValues[1].lowercase() }.trim()

    private fun trip(t: JSONObject): Route {
        val leg = t.getJSONArray("legs").getJSONObject(0); val sum = t.getJSONObject("summary")
        val pts = Geo.decode(leg.getString("shape")).let { if (it.size < 2) it + it else it }
        val ms = leg.getJSONArray("maneuvers")
        val list = (0 until ms.length()).map { i ->
            val m = ms.getJSONObject(i); val text = tidy(m.optString("instruction"))
            Maneuver(turn(m.getInt("type")), text, tidy(m.optString("verbal_transition_alert_instruction")).ifEmpty { text },
                tidy(m.optString("verbal_pre_transition_instruction")).ifEmpty { text }, m.optString("verbal_post_transition_instruction"),
                m.getInt("begin_shape_index").coerceAtMost(pts.size - 1), m.getDouble("length") * 1000, m.getDouble("time"), m.optInt("roundabout_exit_count"))
        }
        return Route(pts, list, sum.getDouble("length") * 1000, sum.getDouble("time"), sum.optBoolean("has_toll"))
    }

    private fun turn(t: Int) = when (t) {
        1, 2, 3 -> Turn.DEPART; 4, 5, 6 -> Turn.ARRIVE
        9, 18, 20, 23, 37 -> Turn.SLIGHT_RIGHT; 10 -> Turn.RIGHT; 11 -> Turn.SHARP_RIGHT; 12, 13 -> Turn.UTURN
        14 -> Turn.SHARP_LEFT; 15 -> Turn.LEFT; 16, 19, 21, 24, 38 -> Turn.SLIGHT_LEFT
        26, 27 -> Turn.ROUNDABOUT; 28, 29 -> Turn.FERRY; else -> Turn.STRAIGHT
    }

    suspend fun osrm(from: P, to: P, mode: Mode, heading: Double?): List<Route> {
        val b = if (heading != null && mode == Mode.CAR) "&bearings=${heading.toInt() % 360},60;" else ""
        val (code, body) = call(Request.Builder().url("https://routing.openstreetmap.de/${mode.osrm}/route/v1/driving/${from.lon},${from.lat};${to.lon},${to.lat}?steps=true&overview=false&geometries=polyline6&alternatives=${heading == null}$b"))
        if (code == 400 && "NoRoute" in body) throw NoRoute("Nessuna strada trovata per questa destinazione")
        if (code != 200) throw java.io.IOException("percorso $code")
        return parseOsrm(body)
    }

    fun parseOsrm(body: String): List<Route> {
        val rs = JSONObject(body).getJSONArray("routes")
        return (0 until rs.length()).map { r ->
            val o = rs.getJSONObject(r); val st = o.getJSONArray("legs").getJSONObject(0).getJSONArray("steps")
            val pts = ArrayList<P>(); val list = ArrayList<Maneuver>()
            for (i in 0 until st.length()) {
                val s = st.getJSONObject(i); val m = s.getJSONObject("maneuver")
                val g = Geo.decode(s.getString("geometry"))
                val begin = if (pts.isEmpty()) 0 else pts.size - 1
                pts += if (pts.isEmpty()) g else g.drop(1)
                val street = s.optString("name").ifEmpty { s.optString("ref") }; val type = m.getString("type"); val exit = m.optInt("exit")
                val turn = when {
                    type == "depart" -> Turn.DEPART; type == "arrive" -> Turn.ARRIVE
                    type.startsWith("round") || type.startsWith("rotary") || type.startsWith("exit r") -> Turn.ROUNDABOUT
                    else -> when (m.optString("modifier")) {
                        "slight right" -> Turn.SLIGHT_RIGHT; "right" -> Turn.RIGHT; "sharp right" -> Turn.SHARP_RIGHT; "uturn" -> Turn.UTURN
                        "sharp left" -> Turn.SHARP_LEFT; "left" -> Turn.LEFT; "slight left" -> Turn.SLIGHT_LEFT; else -> Turn.STRAIGHT } }
                if (turn == Turn.STRAIGHT && type == "new name") { // solo un cambio di nome: non è una svolta
                    val l = list.removeAt(list.size - 1)
                    list += Maneuver(l.turn, l.text, l.alert, l.now, l.after, l.begin, l.meters + s.getDouble("distance"), l.seconds + s.getDouble("duration"), l.exit); continue
                }
                val into = if (street.isEmpty()) "" else " in $street"
                val text = when (turn) {
                    Turn.DEPART -> "Parti" + if (street.isEmpty()) "" else " da $street"
                    Turn.ARRIVE -> "Sei arrivato a destinazione"
                    Turn.ROUNDABOUT -> if (exit > 0) "Alla rotatoria prendi la ${exit}ª uscita$into" else "Esci dalla rotatoria$into"
                    Turn.UTURN -> "Fai inversione a U$into"
                    Turn.RIGHT -> "Svolta a destra$into"; Turn.LEFT -> "Svolta a sinistra$into"
                    Turn.SHARP_RIGHT -> "Svolta stretta a destra$into"; Turn.SHARP_LEFT -> "Svolta stretta a sinistra$into"
                    Turn.SLIGHT_RIGHT -> "Tieni la destra$into"; Turn.SLIGHT_LEFT -> "Tieni la sinistra$into"
                    else -> "Prosegui dritto$into" } + "."
                val len = s.getDouble("distance")
                list += Maneuver(turn, text.dropLast(1), text, text, if (len > 100) "Continua per ${Say.meters(len)}." else "", begin, len, s.getDouble("duration"), exit)
            }
            Route(pts, list, o.getDouble("distance"), o.getDouble("duration"), false)
        }
    }
}
