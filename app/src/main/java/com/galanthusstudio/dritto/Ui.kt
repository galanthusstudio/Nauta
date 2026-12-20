package com.galanthusstudio.dritto

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Blue = Color(0xFF2F74FF)
private val Banner = Color(0xFF123B8F)
private val Day = lightColorScheme(primary = Color(0xFF1F5FE0), onPrimary = Color.White, secondaryContainer = Color(0xFFDDE8FF), onSecondaryContainer = Color(0xFF0D2C6B),
    background = Color.White, surface = Color.White, surfaceContainer = Color(0xFFF3F6FB), surfaceVariant = Color(0xFFEAEFF7), onSurface = Color(0xFF131A26), onSurfaceVariant = Color(0xFF566174), error = Color(0xFFC62F35))
private val Night = darkColorScheme(primary = Color(0xFF7CA9FF), onPrimary = Color(0xFF06204F), secondaryContainer = Color(0xFF1E3A70), onSecondaryContainer = Color(0xFFDDE8FF),
    background = Color(0xFF10141B), surface = Color(0xFF10141B), surfaceContainer = Color(0xFF181D27), surfaceVariant = Color(0xFF242B38), onSurface = Color(0xFFE9EDF5), onSurfaceVariant = Color(0xFFA3AEC1), error = Color(0xFFFF8A8E))

private enum class Slot { HOME, WORK }

@Composable
fun Screen(granted: Int, query: String?, queryUsed: () -> Unit, askPermission: () -> Unit, pip: Boolean, toPip: () -> Unit) {
    val night = when (Hub.theme) { Theme.AUTO -> isSystemInDarkTheme(); Theme.DAY -> false; Theme.NIGHT -> true }
    val ctl = rememberMap()
    var tab by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    var slot by remember { mutableStateOf<Slot?>(null) }
    var start by remember { mutableStateOf("") }
    var sheet by remember { mutableIntStateOf(0) }

    val act = LocalContext.current as? android.app.Activity
    LaunchedEffect(night) { ctl.theme(night); act?.let { androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView).apply { isAppearanceLightStatusBars = !night; isAppearanceLightNavigationBars = !night } } }
    LaunchedEffect(granted) { if (granted > 0) ctl.permission() }
    LaunchedEffect(Unit) { ctl.onHold = { if (!Hub.navigating) Hub.goPoint(it) }; ctl.onPickRoute = { Hub.choose(it) } }
    LaunchedEffect(Hub.here) { Hub.here?.let { ctl.position(it, if (Hub.navigating) Hub.step else null) } }
    LaunchedEffect(Hub.routes, Hub.chosen, Hub.dest) { ctl.draw() }
    LaunchedEffect(Hub.routes, Hub.dest, sheet) { if (Hub.dest != null && !Hub.navigating) ctl.overview(sheet) }
    var was by remember { mutableStateOf(Hub.navigating) }
    LaunchedEffect(Hub.navigating) { if (Hub.navigating) { tab = 0; searching = false; ctl.follow() } else if (was) ctl.calm(); was = Hub.navigating }
    LaunchedEffect(pip) { if (Hub.navigating && ctl.following) { delay(400); ctl.follow() } } // la finestra cambia misura: si rimette la freccia al posto giusto
    LaunchedEffect(query) { if (query != null && !Hub.navigating) { start = query; slot = null; tab = 0; searching = true; queryUsed() } }

    MaterialTheme(if (night) Night else Day) {
        val c = MaterialTheme.colorScheme
        Surface(Modifier.fillMaxSize(), color = c.background) {
            Column {
                Box(Modifier.weight(1f)) {
                    MapPane(ctl, Modifier.fillMaxSize())
                    when {
                        pip -> Mini()
                        Hub.navigating -> NavOverlay(ctl)
                        Hub.dest != null -> Preview({ sheet = it }, askPermission)
                        else -> Idle(ctl, { start = ""; slot = null; searching = true }, askPermission)
                    }
                    if (tab == 1 && !Hub.navigating) Places({ Hub.go(it); tab = 0 }, { slot = it; start = ""; searching = true })
                    if (tab == 2 && !Hub.navigating) Options()
                    if (searching && !Hub.navigating) Search(start, slot, { searching = false }) { p ->
                        searching = false
                        when (slot) { Slot.HOME -> Hub.changeHome(p); Slot.WORK -> Hub.changeWork(p); null -> { tab = 0; Hub.go(p) } }
                    }
                }
                if (!pip && !Hub.navigating && !searching && (Hub.dest == null || tab != 0)) NavigationBar(containerColor = c.surfaceContainer) {
                    @Composable fun RowScope.item(i: Int, label: String, icon: @Composable () -> Unit) = NavigationBarItem(tab == i, { tab = i }, icon, label = { Text(label) })
                    item(0, "Mappa") { Icon(painterResource(R.drawable.ic_map), null) }
                    item(1, "Luoghi") { Icon(Icons.Filled.Star, null) }
                    item(2, "Impostazioni") { Icon(Icons.Filled.Settings, null) }
                }
            }
        }
        BackHandler(Hub.navigating && !pip) { toPip() } // indietro durante la guida: il navigatore resta in piccolo
        BackHandler(searching || tab != 0 || (Hub.dest != null && !Hub.navigating)) { if (searching) searching = false else if (tab != 0) tab = 0 else { Hub.cancel(); ctl.follow() } }
    }
}

// ---------------------------------------------------------------- mappa

@Composable
private fun BoxScope.Idle(ctl: MapCtl, search: () -> Unit, askPermission: () -> Unit) {
    val c = MaterialTheme.colorScheme; val ctx = LocalContext.current
    Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp).widthIn(max = 560.dp)) {
        Row(Modifier.fillMaxWidth().shadow(6.dp, RoundedCornerShape(28.dp)).clip(RoundedCornerShape(28.dp)).background(c.surface).clickable(onClick = search).testTag("cerca").padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, null, tint = c.primary); Spacer(Modifier.width(12.dp)); Text("Dove vuoi andare?", color = c.onSurfaceVariant, fontSize = 17.sp)
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Hub.home?.let { Quick(Icons.Filled.Home, "Casa") { Hub.go(it) } }
            Hub.work?.let { w -> QuickPaint("Lavoro") { Hub.go(w) } }
        }
        if (!Hub.allowed()) Notice("Per navigare serve la posizione precisa.", "Consenti") {
            askPermission()
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}")).takeIf { denied(ctx) } ?: return@Notice)
        } else if (Hub.gpsOff) Notice("Il GPS del telefono è spento.", "Accendi") { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
    }
    Round(Modifier.align(Alignment.BottomEnd).padding(16.dp), painterResource(R.drawable.ic_locate), "La mia posizione", if (ctl.following) c.primary else c.onSurfaceVariant) { ctl.follow() }
}

private fun denied(ctx: android.content.Context) = (ctx as? android.app.Activity)?.shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_FINE_LOCATION) == false

@Composable
private fun Notice(text: String, action: String, go: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.padding(top = 10.dp).fillMaxWidth().shadow(4.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(c.surface).padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), color = c.onSurface); TextButton(go) { Text(action) }
    }
}

@Composable
private fun Quick(icon: ImageVector, t: String, go: () -> Unit) = QuickBox(t, go) { Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) }
@Composable
private fun QuickPaint(t: String, go: () -> Unit) = QuickBox(t, go) { Icon(painterResource(R.drawable.ic_work), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) }
@Composable
private fun QuickBox(t: String, go: () -> Unit, icon: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.shadow(4.dp, CircleShape).clip(CircleShape).background(c.surface).clickable(onClick = go).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { icon(); Spacer(Modifier.width(8.dp)); Text(t, color = c.onSurface, fontWeight = FontWeight.Medium) }
}

@Composable
private fun Round(m: Modifier, p: androidx.compose.ui.graphics.painter.Painter, label: String, tint: Color, go: () -> Unit) {
    Box(m.size(56.dp).shadow(6.dp, CircleShape).clip(CircleShape).background(MaterialTheme.colorScheme.surface).clickable(onClick = go), Alignment.Center) { Icon(p, label, tint = tint) }
}

// ---------------------------------------------------------------- scelta del percorso

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoxScope.Preview(height: (Int) -> Unit, askPermission: () -> Unit) {
    val c = MaterialTheme.colorScheme; val d = Hub.dest ?: return
    Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 620.dp).fillMaxWidth().onSizeChanged { height(it.height) }.shadow(16.dp, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(c.surface).navigationBarsPadding().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(d.name, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = c.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (d.detail.isNotEmpty()) Text(d.detail, color = c.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            IconButton({ Hub.toggleSaved(d) }) { Icon(Icons.Filled.Star, "Salva tra i luoghi", tint = if (Hub.isSaved(d)) Color(0xFFF5A524) else c.onSurfaceVariant.copy(alpha = .45f)) }
            IconButton({ Hub.cancel() }) { Icon(Icons.Filled.Close, "Chiudi", tint = c.onSurfaceVariant) }
        }
        if (!d.exact && d.number.isEmpty()) Text(if (d.street.isNotEmpty()) "Questo civico non è sulla mappa: ti porto sulla via." else "Il numero civico non è sulla mappa: ti porto sulla via.", Modifier.padding(top = 6.dp), color = c.error, fontSize = 14.sp)
        if (d.street.isNotEmpty() && d.number.isEmpty()) Civic(d)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 14.dp)) {
            Mode.entries.forEachIndexed { i, m -> SegmentedButton(Hub.mode == m, { if (Hub.mode != m) Hub.changeMode(m) }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(m.label) } }
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 84.dp).padding(top = 12.dp), Alignment.CenterStart) {
            when {
                Hub.busy -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp); Spacer(Modifier.width(14.dp)); Text(if (d.number.isNotEmpty()) "Cerco il civico ${d.number}…" else "Cerco la strada migliore…", color = c.onSurfaceVariant) }
                Hub.error != null -> Row(verticalAlignment = Alignment.CenterVertically) { Text(Hub.error!!, Modifier.weight(1f), color = c.error); TextButton({ if (!Hub.allowed()) askPermission(); Hub.plan() }) { Text("Riprova") } }
                else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(Hub.routes) { i, r ->
                        val on = i == Hub.chosen
                        Column(Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) c.secondaryContainer else c.surfaceVariant).clickable { Hub.choose(i) }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(Say.time(r.seconds), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (on) c.onSecondaryContainer else c.onSurface)
                            Text(Say.short(r.meters) + if (r.toll) " · pedaggio" else "", color = if (on) c.onSecondaryContainer else c.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        Button({ Hub.start() }, Modifier.fillMaxWidth().padding(top = 12.dp).height(56.dp).testTag("avvia"), enabled = Hub.route != null, shape = RoundedCornerShape(18.dp)) { Text("Avvia", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
    }
}

/** Per aggiungere o cambiare il civico quando la destinazione è una via. */
@Composable
private fun Civic(d: Place) {
    val c = MaterialTheme.colorScheme
    var x by remember(d) { mutableStateOf("") }
    fun go() { val n = Api.civic(x.trim()) ?: return; Hub.go(d.copy(name = "${d.street}, $n", number = n)) }
    Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surfaceVariant).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
            if (x.isEmpty()) Text(if (d.exact) "Aggiungi il numero civico" else "Prova un altro civico", color = c.onSurfaceVariant)
            BasicTextField(x, { x = it.take(8) }, Modifier.fillMaxWidth().testTag("civico"), singleLine = true, textStyle = LocalTextStyle.current.copy(color = c.onSurface, fontSize = 17.sp), cursorBrush = SolidColor(c.primary),
                keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { go() }))
        }
        TextButton(::go, enabled = Api.civic(x.trim()) != null) { Text("Vai") }
    }
}

// ---------------------------------------------------------------- guida

/** Il navigatore in piccolo, quando si passa ad altre app. */
@Composable
private fun BoxScope.Mini() {
    val r = Hub.route ?: return; val s = Hub.step
    val i = s?.next ?: minOf(1, r.maneuvers.size - 1); val m = r.maneuvers[i]
    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Banner).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        TurnIcon(if (s?.arrived == true) Turn.ARRIVE else m.turn, m.exit, Modifier.size(30.dp)); Spacer(Modifier.width(6.dp))
        Column {
            Text(if (s?.arrived == true) "Arrivato" else Say.short(s?.toNext ?: r.cum[m.begin]), color = Color.White, fontSize = 17.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
            Text(m.text.trimEnd('.').substringAfterLast(" su ").substringAfterLast(" in "), color = Color.White.copy(alpha = .85f), fontSize = 11.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (s != null && !s.arrived) Text(Say.time(s.remainS), Modifier.align(Alignment.BottomStart).padding(4.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).padding(horizontal = 6.dp, vertical = 2.dp), color = Color(0xFF131A26), fontSize = 12.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun BoxScope.NavOverlay(ctl: MapCtl) {
    val c = MaterialTheme.colorScheme; val r = Hub.route ?: return; val s = Hub.step
    val i = s?.next ?: minOf(1, r.maneuvers.size - 1); val m = r.maneuvers[i]; val then = r.maneuvers.getOrNull(i + 1)
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
    Column(Modifier.align(if (wide) Alignment.TopStart else Alignment.TopCenter).statusBarsPadding().displayCutoutPadding().padding(10.dp).then(if (wide) Modifier.width(380.dp) else Modifier.fillMaxWidth())) {
        Column(Modifier.fillMaxWidth().shadow(8.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(Banner)) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                TurnIcon(if (s?.arrived == true) Turn.ARRIVE else m.turn, m.exit, Modifier.size(64.dp)); Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    if (s?.arrived == true) Text("Sei arrivato", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    else {
                        Text(Say.short(s?.toNext ?: r.cum[m.begin]), color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                        Text(m.text.trimEnd('.'), color = Color.White, fontSize = 18.sp, lineHeight = 23.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (then != null && s?.arrived != true && m.meters < 250 && then.turn != Turn.ARRIVE && !(m.turn == Turn.ROUNDABOUT && then.turn == Turn.ROUNDABOUT && then.exit == 0)) Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .22f)).padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Poi", color = Color.White.copy(alpha = .85f)); Spacer(Modifier.width(10.dp)); TurnIcon(then.turn, then.exit, Modifier.size(28.dp))
                Spacer(Modifier.width(10.dp)); Text(then.text.trimEnd('.'), color = Color.White.copy(alpha = .85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val info = when { Hub.rerouting || s?.offRoute == true -> "Ricalcolo il percorso…"; Hub.gpsOff -> "Il GPS è spento"; Hub.gpsWeak -> "Segnale GPS assente"; s == null -> "Aspetto il segnale GPS…"; else -> null }
        if (info != null) Text(info, Modifier.padding(top = 8.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(c.surface).padding(horizontal = 16.dp, vertical = 8.dp), color = c.onSurface, fontWeight = FontWeight.Medium)
    }
    Column(Modifier.align(if (wide) Alignment.BottomStart else Alignment.BottomCenter).navigationBarsPadding().displayCutoutPadding().padding(10.dp).then(if (wide) Modifier.width(380.dp) else Modifier.fillMaxWidth())) {
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
            val v = ((Hub.here?.speed ?: 0f) * 3.6f).toInt()
            Column(Modifier.size(68.dp).shadow(6.dp, CircleShape).clip(CircleShape).background(c.surface), Arrangement.Center, Alignment.CenterHorizontally) {
                Text("$v", fontSize = 24.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, color = c.onSurface); Text("km/h", fontSize = 11.sp, lineHeight = 12.sp, color = c.onSurfaceVariant)
            }
            Spacer(Modifier.weight(1f))
            if (!ctl.following) { Round(Modifier, painterResource(R.drawable.ic_locate), "Torna alla guida", c.primary) { ctl.follow() }; Spacer(Modifier.width(10.dp)) }
            Round(Modifier, painterResource(if (Hub.voice) R.drawable.ic_volume else R.drawable.ic_volume_off), if (Hub.voice) "Togli la voce" else "Attiva la voce", c.onSurface) { Hub.changeVoice(!Hub.voice) }
        }
        Row(Modifier.fillMaxWidth().shadow(8.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(c.surface).padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val left = s?.remainS ?: r.seconds
            Column(Modifier.weight(1f)) {
                if (s?.arrived == true) Text(Hub.dest?.name ?: "", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = c.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                else Text(Say.time(left), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = c.onSurface)
                if (s?.arrived != true) Text("${Say.short(s?.remainM ?: r.length)} · arrivo ${SimpleDateFormat("HH:mm", Locale.ITALY).format(Date(System.currentTimeMillis() + (left * 1000).toLong()))}", color = c.onSurfaceVariant, fontSize = 16.sp)
            }
            Button({ Hub.stop() }, Modifier.height(52.dp).testTag("termina"), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(Color(0xFFD13B40), Color.White)) { Text(if (s?.arrived == true) "Fine" else "Termina", fontSize = 16.sp) }
        }
    }
}

/** Le frecce disegnate: gambo dal basso, punta nella direzione della svolta. */
@Composable
fun TurnIcon(t: Turn, exit: Int, m: Modifier) = Box(m, Alignment.Center) {
    if (t == Turn.ARRIVE) Icon(Icons.Filled.Place, "Arrivo", Modifier.fillMaxSize(), tint = Color.White)
    else if (t == Turn.FERRY) Text("⛴", fontSize = 30.sp, color = Color.White)
    else {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val st = Stroke(w * .12f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun head(x: Float, y: Float, deg: Float) = rotate(deg, Offset(x, y)) {
                drawPath(Path().apply { moveTo(x - w * .17f, y + w * .15f); lineTo(x, y - w * .03f); lineTo(x + w * .17f, y + w * .15f) }, Color.White, style = st) }
            when (t) {
                Turn.ROUNDABOUT -> {
                    drawCircle(Color.White, w * .27f, Offset(w * .5f, w * .42f), style = Stroke(w * .1f)); drawLine(Color.White, Offset(w * .5f, w * .69f), Offset(w * .5f, w * .94f), w * .12f, StrokeCap.Round)
                }
                Turn.UTURN -> {
                    drawPath(Path().apply { moveTo(w * .72f, w * .9f); lineTo(w * .72f, w * .38f); arcTo(Rect(w * .28f, w * .14f, w * .72f, w * .58f), 0f, -180f, false); lineTo(w * .28f, w * .68f) }, Color.White, style = st); head(w * .28f, w * .72f, 180f)
                }
                else -> {
                    val deg = when (t) { Turn.SLIGHT_RIGHT -> 40f; Turn.RIGHT -> 90f; Turn.SHARP_RIGHT -> 135f; Turn.SLIGHT_LEFT -> -40f; Turn.LEFT -> -90f; Turn.SHARP_LEFT -> -135f; else -> 0f }
                    val a = Math.toRadians(deg.toDouble()); val k = if (deg == 0f) 0f else if (deg > 0) -.14f else .14f
                    val cx = w * (.5f + k); val cy = w * if (deg == 0f) .5f else .46f; val l = w * .38f
                    val x = cx + l * kotlin.math.sin(a).toFloat(); val y = cy - l * kotlin.math.cos(a).toFloat()
                    drawPath(Path().apply { moveTo(cx, w * .92f); lineTo(cx, cy); lineTo(x, y) }, Color.White, style = st); head(x, y, deg)
                }
            }
        }
        if (t == Turn.ROUNDABOUT && exit > 0) Text("$exit", Modifier.align(Alignment.TopCenter).padding(top = 10.dp), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
    }
}

// ---------------------------------------------------------------- ricerca

@Composable
private fun Search(start: String, slot: Slot?, close: () -> Unit, pick: (Place) -> Unit) {
    val c = MaterialTheme.colorScheme
    var q by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(start, androidx.compose.ui.text.TextRange(start.length))) }
    var found by remember { mutableStateOf<List<Place>?>(null) }
    var fail by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var again by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val text = q.text.trim()
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(text, again) {
        fail = false
        if (text.length < 3) { found = null; busy = false; return@LaunchedEffect }
        busy = true; delay(400)
        try { found = Api.search(text, Hub.here?.let { P(it.latitude, it.longitude) }) } catch (e: CancellationException) { throw e } catch (e: Exception) { fail = true; found = null }
        busy = false
    }
    Surface(Modifier.fillMaxSize(), color = c.background) {
        Column(Modifier.statusBarsPadding().imePadding()) {
            Row(Modifier.padding(10.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceVariant).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro", tint = c.onSurface) }
                Box(Modifier.weight(1f).padding(vertical = 17.dp)) {
                    if (q.text.isEmpty()) Text(when (slot) { Slot.HOME -> "Indirizzo di casa"; Slot.WORK -> "Indirizzo del lavoro"; null -> "Via, numero, città o luogo" }, color = c.onSurfaceVariant, fontSize = 17.sp)
                    BasicTextField(q, { q = it }, Modifier.fillMaxWidth().focusRequester(focus).testTag("campo"), singleLine = true, textStyle = LocalTextStyle.current.copy(color = c.onSurface, fontSize = 17.sp), cursorBrush = SolidColor(c.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { again++ }))
                }
                if (q.text.isNotEmpty()) IconButton({ q = androidx.compose.ui.text.input.TextFieldValue("") }) { Icon(Icons.Filled.Close, "Cancella", tint = c.onSurfaceVariant) }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp)) else Spacer(Modifier.height(2.dp))
            LazyColumn(Modifier.fillMaxSize(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
                val l = found
                when {
                    fail -> item { Hint("Non riesco a cercare. Controlla la connessione.", "Riprova") { again++ } }
                    l != null && l.isEmpty() && !busy -> item { Hint("Nessun risultato. Prova ad aggiungere la città, oppure tieni premuto un punto sulla mappa.") }
                    l != null -> items(l) { p -> PlaceRow(p, Icons.Filled.Place, meters(p)) { pick(p) } }
                    text.isEmpty() -> {
                        if (slot == null) { Hub.home?.let { h -> item { PlaceRow(h.copy(name = "Casa", detail = h.name), Icons.Filled.Home, null) { pick(h) } } }
                            Hub.work?.let { w -> item { PlaceRow(w.copy(name = "Lavoro", detail = w.name), null, null) { pick(w) } } } }
                        items(Hub.recent.toList()) { p -> PlaceRow(p, Icons.Filled.Refresh, meters(p)) { pick(p) } }
                    }
                }
            }
        }
    }
}

private fun meters(p: Place) = Hub.here?.let { Say.short(Geo.dist(P(it.latitude, it.longitude), p.at)) }

@Composable
private fun Hint(t: String, action: String? = null, go: () -> Unit = {}) = Column(Modifier.padding(20.dp)) { Text(t, color = MaterialTheme.colorScheme.onSurfaceVariant); if (action != null) TextButton(go) { Text(action) } }

@Composable
private fun PlaceRow(p: Place, icon: ImageVector?, right: String?, end: (@Composable () -> Unit)? = null, go: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(onClick = go).testTag("luogo").padding(start = 20.dp, end = if (end == null) 20.dp else 6.dp, top = 13.dp, bottom = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, tint = c.primary) else Icon(painterResource(R.drawable.ic_work), null, tint = c.primary)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(p.name, color = c.onSurface, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.detail.isNotEmpty()) Text(p.detail, color = c.onSurfaceVariant, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (right != null) Text(right, color = c.onSurfaceVariant, fontSize = 14.sp); end?.invoke()
    }
}

// ---------------------------------------------------------------- luoghi e impostazioni

@Composable
private fun Title(t: String) = Text(t, Modifier.padding(start = 20.dp, top = 20.dp, bottom = 12.dp), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
@Composable
private fun Section(t: String) = Text(t, Modifier.padding(start = 20.dp, top = 22.dp, bottom = 6.dp), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Places(go: (Place) -> Unit, set: (Slot) -> Unit) = Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    LazyColumn(Modifier.statusBarsPadding()) {
        item { Title("Luoghi") }
        @Composable fun edit(a: () -> Unit) = TextButton(a) { Text("Cambia") }
        item { val h = Hub.home; PlaceRow(Place("Casa", h?.let { listOf(it.name, it.detail).filter { s -> s.isNotEmpty() }.joinToString(" · ") } ?: "Tocca per aggiungere l'indirizzo", P(0.0, 0.0)), Icons.Filled.Home, null, if (h == null) null else ({ edit { set(Slot.HOME) } })) { if (h == null) set(Slot.HOME) else go(h) } }
        item { val w = Hub.work; PlaceRow(Place("Lavoro", w?.let { listOf(it.name, it.detail).filter { s -> s.isNotEmpty() }.joinToString(" · ") } ?: "Tocca per aggiungere l'indirizzo", P(0.0, 0.0)), null, null, if (w == null) null else ({ edit { set(Slot.WORK) } })) { if (w == null) set(Slot.WORK) else go(w) } }
        item { Section("Preferiti") }
        if (Hub.saved.isEmpty()) item { Text("Tocca la stella quando scegli una destinazione: la ritrovi qui.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(Hub.saved.toList()) { p -> PlaceRow(p, Icons.Filled.Star, meters(p), { IconButton({ Hub.toggleSaved(p) }) { Icon(Icons.Filled.Delete, "Togli", tint = MaterialTheme.colorScheme.onSurfaceVariant) } }) { go(p) } }
        if (Hub.recent.isNotEmpty()) item { Row(verticalAlignment = Alignment.Bottom) { Section("Recenti"); Spacer(Modifier.weight(1f)); TextButton({ Hub.clearRecent() }) { Text("Svuota") } } }
        items(Hub.recent.toList()) { p -> PlaceRow(p, Icons.Filled.Refresh, meters(p)) { go(p) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Options() = Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Title("Impostazioni")
        @Composable fun sw(t: String, v: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { set(!v) }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { Text(t, Modifier.weight(1f), color = c.onSurface, fontSize = 17.sp); Switch(v, set) }
        Section("Guida")
        sw("Indicazioni vocali", Hub.voice) { Hub.changeVoice(it) }
        Voices()
        Section("Percorso in auto")
        sw("Evita i pedaggi", Hub.avoid.tolls) { Hub.changeAvoid(Hub.avoid.copy(tolls = it)) }
        sw("Evita le autostrade", Hub.avoid.highways) { Hub.changeAvoid(Hub.avoid.copy(highways = it)) }
        sw("Evita i traghetti", Hub.avoid.ferries) { Hub.changeAvoid(Hub.avoid.copy(ferries = it)) }
        Section("Aspetto della mappa")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) { Theme.entries.forEachIndexed { i, t -> SegmentedButton(Hub.theme == t, { Hub.changeTheme(t) }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(t.label, fontSize = 13.sp, maxLines = 1) } } }
        Section("Informazioni")
        Text("Dritto ${BuildConfig.VERSION_NAME}\n\nMappe: OpenFreeMap © OpenMapTiles, dati © OpenStreetMap contributors. Percorsi: Valhalla e OSRM, server FOSSGIS. Ricerca: Photon di komoot. Motore della mappa: MapLibre.\n\nNessun account e nessuna pubblicità. Per calcolare il percorso, partenza e destinazione vengono inviate al server dei percorsi; i luoghi salvati restano nel telefono.",
            Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = c.onSurfaceVariant, lineHeight = 21.sp)
    }
}

/** Le voci italiane del telefono: tocca per sentirla e sceglierla. */
@Composable
private fun Voices() {
    val c = MaterialTheme.colorScheme; val ctx = LocalContext.current
    var list by remember { mutableStateOf<List<android.speech.tts.Voice>?>(null) }
    LaunchedEffect(Unit) { NavService.voices(ctx) { list = it } }
    @Composable fun row(t: String, sub: String, on: Boolean, go: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = go).testTag("voce").padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(on, go); Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) { Text(t, color = c.onSurface, fontSize = 17.sp); Text(sub, color = c.onSurfaceVariant, fontSize = 13.sp) }
        Icon(painterResource(R.drawable.ic_volume), "Ascolta", tint = c.primary)
    }
    Text("Tocca una voce per ascoltarla e sceglierla.", Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp), color = c.onSurfaceVariant, fontSize = 14.sp)
    row("Voce del telefono", "Quella impostata in Android", Hub.voiceName == null) { Hub.changeVoiceName(null) }
    list?.forEachIndexed { i, v ->
        val q = when { v.quality >= android.speech.tts.Voice.QUALITY_VERY_HIGH -> "qualità molto alta"; v.quality >= android.speech.tts.Voice.QUALITY_HIGH -> "qualità alta"; else -> "qualità normale" }
        row("Voce ${i + 1}", "$q · " + if (v.isNetworkConnectionRequired) "serve internet" else "funziona senza internet", Hub.voiceName == v.name) { Hub.changeVoiceName(v.name) }
    }
    TextButton({ runCatching { ctx.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { runCatching { ctx.startActivity(Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } },
        Modifier.padding(horizontal = 8.dp)) { Text("Scarica altre voci dalle impostazioni di Android") }
}
