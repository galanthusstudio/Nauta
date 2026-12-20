package com.galanthusstudio.dritto

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*

class MainActivity : ComponentActivity() {
    private var granted by mutableIntStateOf(0)
    private var query by mutableStateOf<String?>(null)
    private var pip by mutableStateOf(false)
    private val canPip by lazy { packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE) }

    private fun pipParams() = android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(3, 4)).apply {
        // da Android 12 la finestrella si apre da sola uscendo dall'app (home, app recenti)
        if (Build.VERSION.SDK_INT >= 31) { setAutoEnterEnabled(Hub.navigating); setSeamlessResizeEnabled(false) }
    }.build()
    private fun updatePip() { if (canPip) runCatching { setPictureInPictureParams(pipParams()) } }
    fun toPip() { if (canPip && Hub.navigating) runCatching { enterPictureInPictureMode(pipParams()) }.onFailure { moveTaskToBack(true) } else moveTaskToBack(true) }

    override fun onUserLeaveHint() { super.onUserLeaveHint(); if (Hub.navigating && Build.VERSION.SDK_INT < 31) toPip() }
    override fun onPictureInPictureModeChanged(inPip: Boolean, cfg: android.content.res.Configuration) { super.onPictureInPictureModeChanged(inPip, cfg); pip = inPip }
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { Hub.gps(true); granted++; if (Hub.dest != null && Hub.route == null) Hub.plan() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.auto(0, 0), SystemBarStyle.auto(0, 0))
        if (b == null) { permissions(); open(intent) }
        setContent {
            LaunchedEffect(Hub.navigating) { updatePip(); if (Hub.navigating) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            Screen(granted, query, { query = null }, ::permissions, pip, ::toPip)
        }
    }

    fun permissions() {
        val l = arrayListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.POST_NOTIFICATIONS
        ask.launch(l.toTypedArray())
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); open(i) }

    /** Indirizzi aperti da altre app (rubrica, messaggi, siti): geo:lat,lon?q=... */
    private fun open(i: Intent?) {
        val u = i?.data?.takeIf { i.action == Intent.ACTION_VIEW } ?: return
        val raw = u.schemeSpecificPart ?: return
        val q = raw.substringAfter("q=", "").substringBefore("&").replace('+', ' ').trim()
        val num = Regex("(-?\\d{1,2}\\.\\d+),\\s*(-?\\d{1,3}\\.\\d+)")
        val m = num.find(q) ?: if (q.isEmpty()) num.find(raw) else null
        if (m != null) {
            val p = P(m.groupValues[1].toDouble(), m.groupValues[2].toDouble()); val label = q.substringAfter("(", "").substringBefore(")")
            if (!Hub.navigating) { if (label.isNotBlank()) Hub.go(Place(label, "", p)) else Hub.goPoint(p) }
        } else if (q.isNotEmpty()) query = q
    }

    override fun onStart() { super.onStart(); visible = true; Hub.gps(true) }
    override fun onStop() { visible = false; if (!Hub.navigating) Hub.gps(false); super.onStop() }

    companion object { var visible = false }
}
