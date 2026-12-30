package com.example.evchargehub

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.*
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.*

class EVCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    override fun onCreateSession(): Session = EVCarSession()
}

class EVCarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen = EVCarScreen(carContext)
}

data class CarStation(
    val name: String,
    val operator: String,
    val kw: Int,
    val lat: Double,
    val lng: Double,
    val distKm: Double
)

class EVCarScreen(carContext: CarContext) : Screen(carContext) {

    private var loading = true
    private var stations: List<CarStation> = emptyList()
    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        fetchStations()
    }

    private fun getUserLocation(): Pair<Double, Double> {
        val hasPerm = ContextCompat.checkSelfPermission(
            carContext, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            try {
                val lm = carContext.getSystemService(LocationManager::class.java)
                val loc = lm?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?: lm?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                if (loc != null) return Pair(loc.latitude, loc.longitude)
            } catch (_: Exception) {}
        }
        return Pair(28.6289, 77.0815)
    }

    private fun distKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return r * 2 * atan2(sqrt(a), sqrt(1 - a))
    }

    private fun fetchStations() {
        loading = true
        invalidate()

        Thread {
            val (uLat, uLng) = getUserLocation()
            val results = mutableListOf<CarStation>()

            try {
                val q = "[out:json][timeout:10];node[\"amenity\"=\"charging_station\"](around:15000,$uLat,$uLng);out 15;"
                val conn = URL("https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(q, "UTF-8"))
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val body = conn.inputStream.bufferedReader().readText()
                val elements = JSONObject(body).optJSONArray("elements")
                if (elements != null) {
                    for (i in 0 until elements.length()) {
                        val el = elements.getJSONObject(i)
                        val tags = el.optJSONObject("tags") ?: JSONObject()
                        val lat = el.getDouble("lat")
                        val lng = el.getDouble("lon")
                        val rawKw = tags.optString("socket:type2_combo:output", tags.optString("output", "30"))
                        val kw = Regex("\\d+").find(rawKw)?.value?.toIntOrNull() ?: 30
                        val name = tags.optString("name").ifBlank { tags.optString("operator", "EV Charger") }
                        val op = tags.optString("operator").ifBlank { tags.optString("brand", "Public Charger") }
                        results.add(CarStation(name, op, kw, lat, lng, distKm(uLat, uLng, lat, lng)))
                    }
                }
            } catch (_: Exception) {}

            if (results.isEmpty()) {
                val fallback = listOf(
                    CarStation("Unity One Mall Hub", "Tata Power EZ Charge", 60, 28.6289, 77.0815, 0.0),
                    CarStation("Janakpuri District Centre", "Statiq", 60, 28.6295, 77.0785, 0.0),
                    CarStation("Pacific Mall Tagore Garden", "Jio-bp pulse", 120, 28.6425, 77.1065, 0.0),
                    CarStation("Vegas Mall Dwarka", "ChargeZone", 60, 28.6009, 77.0298, 0.0),
                    CarStation("Aerocity Worldmark 1", "Statiq / Tata Power", 120, 28.5512, 77.1211, 0.0)
                )
                results.addAll(fallback.map { it.copy(distKm = distKm(uLat, uLng, it.lat, it.lng)) })
            }

            stations = results.sortedBy { it.distKm }.take(6)
            loading = false
            mainHandler.post { invalidate() }
        }.start()
    }

    override fun onGetTemplate(): Template {
        val builder = PlaceListMapTemplate.Builder()
            .setTitle("EV ChargeHub")
            .setHeaderAction(Action.APP_ICON)
            .setCurrentLocationEnabled(true)
            .setOnContentRefreshListener { fetchStations() }

        if (loading) {
            return builder.setLoading(true).build()
        }

        val listBuilder = ItemList.Builder()
        stations.forEach { st ->
            val distance = Distance.create(maxOf(0.1, st.distKm), Distance.UNIT_KILOMETERS)
            val detailText = SpannableString("  • ${st.kw} kW • ${st.operator}")
            detailText.setSpan(DistanceSpan.create(distance), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

            val place = Place.Builder(CarLocation.create(st.lat, st.lng))
                .setMarker(PlaceMarker.Builder().build())
                .build()

            val row = Row.Builder()
                .setTitle(st.name)
                .addText(detailText)
                .setMetadata(Metadata.Builder().setPlace(place).build())
                .setOnClickListener {
                    val uri = Uri.parse("geo:${st.lat},${st.lng}?q=${st.lat},${st.lng}(${Uri.encode(st.name)})")
                    try {
                        carContext.startCarApp(Intent(CarContext.ACTION_NAVIGATE, uri))
                    } catch (_: Exception) {}
                }
                .build()

            listBuilder.addItem(row)
        }

        return builder.setItemList(listBuilder.build()).build()
    }
}