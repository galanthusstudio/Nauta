package com.galanthusstudio.dritto

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.location.Location
import android.os.Bundle
import android.view.Gravity
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.OnLocationCameraTransitionListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.*
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs

/** La mappa MapLibre: sfondo OpenFreeMap, percorso, destinazione e posizione. */
@SuppressLint("MissingPermission")
class MapCtl(private val ctx: Context) {
    val view = MapView(ctx)
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var dark: Boolean? = null
    private var zoom = 0.0
    private var centered = false
    private var moving = false // passaggio alla visuale di guida in corso
    private val d = ctx.resources.displayMetrics.density
    var following by mutableStateOf(true); private set
    var loaded by mutableStateOf(false); private set
    var onHold: (P) -> Unit = {}
    var onPickRoute: (Int) -> Unit = {}

    init {
        view.onCreate(Bundle())
        view.addOnDidBecomeIdleListener { idle = true }
        view.getMapAsync { m ->
            map = m
            m.addOnCameraMoveListener { idle = false }
            m.uiSettings.apply { isCompassEnabled = true; compassGravity = Gravity.TOP or Gravity.END; setCompassMargins(0, px(150), px(16), 0)
                isLogoEnabled = false; attributionGravity = Gravity.BOTTOM or Gravity.START; setAttributionMargins(px(8), 0, 0, px(8)) }
            m.cameraPosition = CameraPosition.Builder().target(LatLng(42.4, 12.6)).zoom(5.0).build()
            m.addOnMapLongClickListener { onHold(P(it.latitude, it.longitude)); true }
            m.addOnMapClickListener { ll ->
                val pt = m.projection.toScreenLocation(ll); val r = 18 * d
                val f = m.queryRenderedFeatures(android.graphics.RectF(pt.x - r, pt.y - r, pt.x + r, pt.y + r), "alt").firstOrNull()
                f?.getNumberProperty("i")?.let { onPickRoute(it.toInt()); true } ?: false
            }
            dark?.let { val v = it; dark = null; theme(v) }
        }
    }
    private fun px(v: Int) = (v * d).toInt()

    fun theme(night: Boolean) {
        if (dark == night) return
        dark = night; val m = map ?: return
        style = null
        m.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/" + if (night) "dark" else "bright")) { s ->
            style = s; names(s); if (night) brighten(s); layers(s, night); locate(m, s); draw(); loaded = true
        }
    }

    /** I nomi in italiano, non in inglese. */
    private fun names(s: Style) = s.layers.filterIsInstance<SymbolLayer>().forEach { l ->
        val ref = "shield" in l.id || "motorway" in l.id || "oneway" in l.id // sigle delle strade (SS1, A24): restano così
        if (!ref) l.setProperties(textField(coalesce(get("name:it"), get("name"), literal(""))))
    }

    /** Lo stile scuro di serie è quasi nero: strade e nomi vanno resi leggibili alla guida. */
    private fun brighten(s: Style) = s.layers.forEach { l ->
        fun c(v: String) = Color.parseColor(v)
        when (l) {
            is BackgroundLayer -> l.setProperties(backgroundColor(c("#1A2029")))
            is FillLayer -> l.setProperties(fillColor(c(when { l.id == "water" -> "#14304B"; "wood" in l.id || "park" in l.id -> "#1C2E28"; l.id == "building" -> "#232C39"; "resid" in l.id -> "#1D242F"; else -> "#1F2631" })))
            is LineLayer -> when {
                "casing" in l.id -> l.setProperties(lineColor(c("#12161D")))
                "motorway" in l.id -> l.setProperties(lineColor(c("#7A6C48")))
                "highway_major" in l.id -> l.setProperties(lineColor(c("#566479")))
                l.id == "highway_minor" -> l.setProperties(lineColor(c("#3F4B5C")), lineOpacity(1f))
                l.id == "highway_path" -> l.setProperties(lineColor(c("#333D4B")))
                l.id == "waterway" -> l.setProperties(lineColor(c("#14304B")))
            }
            is SymbolLayer -> if ("oneway" !in l.id) l.setProperties(textColor(c(if ("motorway" in l.id) "#EAD9A8" else if ("water" in l.id) "#7FA6CC" else "#C9D3E2")), textHaloColor(c("#151A22")), textHaloWidth(1.4f))
            else -> {}
        }
    }

    private fun layers(s: Style, night: Boolean) {
        val label = s.layers.firstOrNull { it is SymbolLayer }?.id
        fun add(l: Layer) { if (label != null) s.addLayerBelow(l, label) else s.addLayer(l) }
        fun width(k: Float) = lineWidth(interpolate(exponential(1.4f), zoom(), stop(8, 4f * k), stop(14, 7f * k), stop(18, 16f * k)))
        fun line(id: String, src: String, color: String, k: Float) = LineLayer(id, src).withProperties(lineColor(Color.parseColor(color)), width(k), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND))
        s.addSource(GeoJsonSource("alt")); s.addSource(GeoJsonSource("route")); s.addSource(GeoJsonSource("dest"))
        add(line("alt", "alt", if (night) "#5C6F86" else "#9FB2C8", 1f))
        add(line("route-edge", "route", if (night) "#0B2F7A" else "#1746A8", 1.45f)); add(line("route", "route", if (night) "#4D8DFF" else "#2F74FF", 1f))
        s.addLayer(CircleLayer("dest", "dest").withProperties(circleRadius(9f), circleColor(Color.parseColor("#E5484D")), circleStrokeColor(Color.WHITE), circleStrokeWidth(3.5f)))
    }

    private fun locate(m: MapLibreMap, s: Style) {
        if (!Hub.allowed()) return
        val o = LocationComponentOptions.builder(ctx).foregroundTintColor(Color.parseColor("#2F74FF")).bearingTintColor(Color.parseColor("#2F74FF"))
            .accuracyAlpha(0.12f).trackingGesturesManagement(true).trackingInitialMoveThreshold(40 * d).trackingMultiFingerMoveThreshold(400 * d).enableStaleState(false).build()
        m.locationComponent.apply {
            activateLocationComponent(LocationComponentActivationOptions.builder(ctx, s).locationComponentOptions(o).useDefaultLocationEngine(false).build())
            isLocationComponentEnabled = true
            addOnCameraTrackingChangedListener(object : OnCameraTrackingChangedListener {
                override fun onCameraTrackingDismissed() { following = false }
                override fun onCameraTrackingChanged(mode: Int) {}
            })
        }
        render(); Hub.here?.let { position(it, Hub.step) }
        if (following) follow()
    }
    fun permission() { val m = map; val s = style; if (m != null && s != null && !m.locationComponent.isLocationComponentActivated) locate(m, s) }
    private fun loc() = map?.locationComponent?.takeIf { style != null && it.isLocationComponentActivated }

    private fun render() { loc()?.renderMode = if (Hub.navigating) RenderMode.GPS else RenderMode.COMPASS }

    fun position(l: Location, step: Step?) {
        val c = loc() ?: return
        val p = Location(l)
        if (step != null) { // agganciata alla strada, con la freccia nella direzione di marcia
            p.latitude = step.at.lat; p.longitude = step.at.lon
            if (!step.offRoute) p.bearing = step.bearing.toFloat()
        }
        c.forceLocationUpdate(p)
        if (!centered) { centered = true; if (following) follow() }
        if (Hub.navigating && following) {
            val far = step != null && step.toNext > 700
            val z = when { Hub.mode != Mode.CAR -> 17.2; l.speed > 25 && far -> 14.8; l.speed > 16 && far -> 15.7; l.speed > 10 && far -> 16.3; else -> 17.0 }
            if (!moving && abs(z - zoom) > 0.2) { zoom = z; c.zoomWhileTracking(z, 900) }
        }
    }

    fun follow() {
        following = true; val c = loc() ?: return; render()
        if (Hub.here == null) { centered = false; return }
        if (Hub.navigating) {
            zoom = 17.0; moving = true
            c.setCameraMode(CameraMode.TRACKING_GPS, 700L, 17.0, null, 50.0, object : OnLocationCameraTransitionListener {
                // a visuale ferma si abbassa la freccia, così si vede più strada davanti
                override fun onLocationCameraTransitionFinished(mode: Int) { moving = false; if (Hub.navigating && following) view.post { loc()?.paddingWhileTracking(doubleArrayOf(0.0, view.height * 0.38, 0.0, 0.0), 400) } }
                override fun onLocationCameraTransitionCanceled(mode: Int) { moving = false }
            })
        } else {
            c.setCameraMode(CameraMode.TRACKING, 600L, 15.5, 0.0, 0.0, null)
        }
    }

    /** Fine guida: si torna alla vista normale. */
    fun calm() { map?.moveCamera(CameraUpdateFactory.paddingTo(0.0, 0.0, 0.0, 0.0)); follow() }

    fun draw() {
        val s = style ?: return
        fun ls(r: Route) = LineString.fromLngLats(r.points.map { Point.fromLngLat(it.lon, it.lat) })
        s.getSourceAs<GeoJsonSource>("alt")?.setGeoJson(FeatureCollection.fromFeatures(Hub.routes.mapIndexedNotNull { i, r ->
            if (i == Hub.chosen) null else Feature.fromGeometry(ls(r)).apply { addNumberProperty("i", i) } }))
        s.getSourceAs<GeoJsonSource>("route")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(Hub.route?.let { Feature.fromGeometry(ls(it)) })))
        s.getSourceAs<GeoJsonSource>("dest")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(Hub.dest?.let { Feature.fromGeometry(Point.fromLngLat(it.at.lon, it.at.lat)) })))
    }

    /** Inquadra percorso intero (o solo la destinazione finché si calcola). */
    fun overview(bottom: Int) {
        val m = map ?: return
        following = false; loc()?.cameraMode = CameraMode.NONE
        val rs = Hub.routes
        if (rs.isEmpty()) { Hub.dest?.let { m.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(LatLng(it.at.lat, it.at.lon)).zoom(14.0).tilt(0.0).bearing(0.0).padding(0.0, 0.0, 0.0, 0.0).build()), 500) }; return }
        val b = LatLngBounds.Builder(); rs.forEach { r -> r.points.forEach { b.include(LatLng(it.lat, it.lon)) } }
        runCatching { m.animateCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 0.0, 0.0, px(40), px(110), px(40), bottom + px(30)), 700) }
    }

    companion object { @Volatile var idle = false } // mappa ferma e disegnata: serve alle prove
}

@Composable
fun rememberMap(): MapCtl {
    val ctx = LocalContext.current
    val ctl = remember { MapCtl(ctx) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> ctl.view.onStart(); Lifecycle.Event.ON_RESUME -> ctl.view.onResume()
                Lifecycle.Event.ON_PAUSE -> ctl.view.onPause(); Lifecycle.Event.ON_STOP -> ctl.view.onStop()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o); ctl.view.onDestroy() }
    }
    return ctl
}

@Composable
fun MapPane(ctl: MapCtl, modifier: Modifier) = AndroidView({ ctl.view }, modifier)
