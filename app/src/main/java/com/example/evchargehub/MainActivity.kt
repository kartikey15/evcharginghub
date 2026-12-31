package com.example.evchargehub

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var latestLocation: Location? = null
    private var activeListener: LocationListener? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    private fun getBestCachedLocation(): Location? {
        if (!hasLocationPermission()) return null
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return latestLocation
        var best: Location? = latestLocation
        val providers = try {
            lm.getProviders(true)
        } catch (_: Exception) {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        }
        for (provider in providers) {
            val loc = try {
                lm.getLastKnownLocation(provider)
            } catch (_: Exception) {
                null
            } ?: continue
            if (best == null || loc.time > best.time ||
                (loc.time >= best.time - 120_000L && loc.accuracy < best.accuracy)
            ) {
                best = loc
            }
        }
        if (best != null) latestLocation = best
        return best
    }

    @SuppressLint("MissingPermission")
    private fun requestFreshLocation() {
        if (!hasLocationPermission()) return
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        stopLocationUpdates(lm)

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                latestLocation = location
                stopLocationUpdates(lm)
            }
        }
        activeListener = listener

        val candidates = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        var requested = false
        for (provider in candidates) {
            try {
                if (lm.isProviderEnabled(provider)) {
                    lm.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                    requested = true
                }
            } catch (_: Exception) {}
        }
        if (requested) {
            mainHandler.postDelayed({ stopLocationUpdates(lm) }, 12_000L)
        }
    }

    private fun stopLocationUpdates(lm: LocationManager? = null) {
        val listener = activeListener ?: return
        activeListener = null
        val manager = lm ?: (getSystemService(Context.LOCATION_SERVICE) as? LocationManager) ?: return
        try {
            manager.removeUpdates(listener)
        } catch (_: Exception) {}
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.parseColor("#0B0F19")
        window.navigationBarColor = Color.parseColor("#0B0F19")
        WebView.setWebContentsDebuggingEnabled(true)

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0B0F19"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.setGeolocationEnabled(true)
            settings.allowFileAccess = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

            addJavascriptInterface(object {
                @JavascriptInterface
                fun getLocation(): String {
                    if (!hasLocationPermission()) {
                        mainHandler.post {
                            ActivityCompat.requestPermissions(
                                this@MainActivity,
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                ),
                                1001
                            )
                        }
                        return ""
                    }
                    val loc = getBestCachedLocation()
                    mainHandler.post { requestFreshLocation() }
                    return if (loc != null) {
                        """{"lat":${loc.latitude},"lng":${loc.longitude},"accuracy":${loc.accuracy}}"""
                    } else {
                        ""
                    }
                }

                @JavascriptInterface
                fun saveKeys(ocmKey: String, gPlacesKey: String) {
                    getSharedPreferences("ev_chargehub_prefs", Context.MODE_PRIVATE)
                        .edit()
                        .putString("ocm_api_key", ocmKey.trim())
                        .putString("gplaces_api_key", gPlacesKey.trim())
                        .apply()
                }
            }, "AndroidBridge")

            webChromeClient = object : WebChromeClient() {
                override fun onGeolocationPermissionsShowPrompt(
                    origin: String?,
                    callback: GeolocationPermissions.Callback?
                ) {
                    callback?.invoke(origin, true, false)
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val url = request?.url?.toString() ?: return false
                    if (url.startsWith("file://")) return false
                    return try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        true
                    } catch (_: Exception) {
                        false
                    }
                }
            }

            loadUrl("file:///android_asset/index.html")
        }

        setContentView(webView)

        if (hasLocationPermission()) {
            getBestCachedLocation()
            requestFreshLocation()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                1001
            )
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasLocationPermission()) {
            requestFreshLocation()
        }
    }

    override fun onPause() {
        super.onPause()
        stopLocationUpdates()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1001 && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
            getBestCachedLocation()
            requestFreshLocation()
            webView.postDelayed({
                webView.evaluateJavascript("document.getElementById('gpsBtn') && document.getElementById('gpsBtn').click();", null)
            }, 600)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }
}
