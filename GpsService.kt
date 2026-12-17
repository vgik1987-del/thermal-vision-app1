package com.thermalapp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

class GpsService : Service() {

    companion object {
        const val CHANNEL_ID = "gps_channel"
        const val NOTIF_ID = 1

        @Volatile var lat: Double = 0.0
        @Volatile var lon: Double = 0.0
        @Volatile var speedKmh: Float = 0f
        @Volatile var hasFix: Boolean = false

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, GpsService::class.java))
        }
    }

    private val listener = LocationListener { loc -> applyLocation(loc) }

    private fun applyLocation(loc: Location) {
        lat = loc.latitude
        lon = loc.longitude
        speedKmh = loc.speed * 3.6f   // loc.speed в м/с
        hasFix = true
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "GPS", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("GPS активен")
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)

        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, listener)
        } catch (_: SecurityException) {
        }
    }

    override fun onDestroy() {
        try {
            (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(listener)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
