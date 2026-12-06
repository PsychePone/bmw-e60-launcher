package pl.grabiec.e60launcher

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

fun hasLocation(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

/**
 * Prawdziwa mapa (MapLibre + kafle OpenStreetMap z OpenFreeMap, bez klucza) w kolorach projektu.
 * Jedna instancja pod wszystkimi ekranami – panele leżą na niej jak w Tesli.
 */
@Composable
fun LiveMap(state: AppState, locationGranted: Boolean) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scale = LocalDensity.current.density
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    val mapView = remember {
        MapLibre.getInstance(ctx)
        MapView(ctx).apply {
            onCreate(null)
            getMapAsync { m ->
                m.uiSettings.isCompassEnabled = false
                m.uiSettings.isLogoEnabled = false
                m.uiSettings.isAttributionEnabled = false
                m.uiSettings.isRotateGesturesEnabled = false
                m.cameraPosition = CameraPosition.Builder().target(LatLng(52.2297, 21.0122)).zoom(15.0).build() // Warszawa
                val json = ctx.assets.open("map_style.json").bufferedReader().use { it.readText() }
                m.setStyle(Style.Builder().fromJson(json)) { s -> style = s; map = m }
            }
        }
    }

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); mapView.onDestroy() }
    }

    // Pozycja auta: na Starcie w wolnym polu po prawej, na innych ekranach na prawo od panelu.
    LaunchedEffect(map, state.screen) {
        val m = map ?: return@LaunchedEffect
        // Układ z mapą: mapa ma własny kafel, więc auto na środku kafla (bez przesunięcia pod panele).
        m.moveCamera(CameraUpdateFactory.paddingTo(0.0, 0.0, 0.0, 0.0))
    }

    LaunchedEffect(map, style, locationGranted) { enableLocation(ctx, map ?: return@LaunchedEffect, style ?: return@LaunchedEffect, locationGranted) }

    // na Start: wracamy do śledzenia auta (po przesunięciu mapy palcem)
    LaunchedEffect(state.screen, map) {
        val lc = map?.locationComponent ?: return@LaunchedEffect
        if (state.screen == Screen.START && lc.isLocationComponentActivated) lc.cameraMode = CameraMode.TRACKING_GPS
    }

    AndroidView({ mapView }, Modifier.fillMaxSize())
}

@SuppressLint("MissingPermission")
private fun enableLocation(ctx: Context, m: MapLibreMap, s: Style, granted: Boolean) {
    if (!granted || !hasLocation(ctx)) return
    val lc = m.locationComponent
    if (lc.isLocationComponentActivated) return
    val opts = LocationComponentOptions.builder(ctx)
        .foregroundTintColor(0xFF3E6AE1.toInt())
        .bearingTintColor(0xFF3E6AE1.toInt())
        .gpsDrawable(R.drawable.ic_puck)
        .accuracyAlpha(0.08f)
        .accuracyColor(0xFF3E6AE1.toInt())
        .pulseEnabled(false)
        .build()
    lc.activateLocationComponent(
        LocationComponentActivationOptions.builder(ctx, s).locationComponentOptions(opts).useDefaultLocationEngine(true).build()
    )
    lc.isLocationComponentEnabled = true
    lc.renderMode = RenderMode.GPS
    lc.cameraMode = CameraMode.TRACKING_GPS
    lc.zoomWhileTracking(16.0)
}
