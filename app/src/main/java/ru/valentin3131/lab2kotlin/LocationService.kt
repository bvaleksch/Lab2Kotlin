package ru.valentin3131.lab2kotlin

import android.app.*
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.microsoft.signalr.HubConnection
import com.microsoft.signalr.HubConnectionBuilder
import java.util.*

class LocationService : Service() {

    private lateinit var locationManager: LocationManager
    private lateinit var hubConnection: HubConnection
    private var currentUserId = ""
    private var isTrackingEnabled = true

    companion object {
        private const val TAG = "LocationService"
        const val CHANNEL_ID = "LocationServiceChannel"
        const val ACTION_LOCATION_UPDATE = "ru.valentin3131.lab2kotlin.LOCATION_UPDATE"
        const val EXTRA_USER_ID = "user_id"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LNG = "lng"
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            Log.d(TAG, "Location received: ${location.latitude}, ${location.longitude} for user: $currentUserId")
            if (currentUserId.isNotEmpty()) {
                broadcastLocation(currentUserId, location.latitude, location.longitude)

                if (isTrackingEnabled && hubConnection.connectionState == com.microsoft.signalr.HubConnectionState.CONNECTED) {
                    hubConnection.send("UpdateLocation", currentUserId, location.latitude, location.longitude)
                }
            }
        }
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service onCreate")
        createNotificationChannel()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        
        hubConnection = HubConnectionBuilder
            .create("http://82.202.169.135:5000/locationHub")
            .build()

        hubConnection.on("ReceiveLocation", { userId: String, lat: Double, lng: Double, updatedAt: String ->
            if (userId != currentUserId) {
                broadcastLocation(userId, lat, lng)
            }
        }, String::class.java, Double::class.java, Double::class.java, String::class.java)

        Thread {
            try {
                hubConnection.start().blockingAwait()
                Log.d(TAG, "Hub connected")
            } catch (e: Exception) {
                Log.e(TAG, "Hub connection error", e)
            }
        }.start()

        startLocationUpdates()
    }

    private fun broadcastLocation(userId: String, lat: Double, lng: Double) {
        val intent = Intent(ACTION_LOCATION_UPDATE)
        intent.setPackage(packageName)
        intent.putExtra(EXTRA_USER_ID, userId)
        intent.putExtra(EXTRA_LAT, lat)
        intent.putExtra(EXTRA_LNG, lng)
        sendBroadcast(intent)
    }

    private fun startLocationUpdates() {
        try {
            val providers = locationManager.getProviders(true)
            Log.d(TAG, "Available providers: $providers")
            for (provider in providers) {
                locationManager.requestLocationUpdates(provider, 1000L, 0f, locationListener)
                
                // Also broadcast last known location immediately
                locationManager.getLastKnownLocation(provider)?.let {
                    Log.d(TAG, "Last known location from $provider: ${it.latitude}, ${it.longitude}")
                    locationListener.onLocationChanged(it)
                }
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission error", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.getStringExtra("action")
        val newId = intent?.getStringExtra("new_id")
        val initialId = intent?.getStringExtra("initial_id")
        val enabled = intent?.getBooleanExtra("enabled", true) ?: true

        if (initialId != null && currentUserId.isEmpty()) {
            currentUserId = initialId
        }

        if (action == "UPDATE_ID" && newId != null) {
            currentUserId = newId
            Log.d(TAG, "UserId updated to: $currentUserId")
        }
        
        if (action == "TOGGLE_TRACKING") {
            isTrackingEnabled = enabled
            Log.d(TAG, "Tracking enabled: $isTrackingEnabled")
        } else if (intent?.hasExtra("enabled") == true) {
            isTrackingEnabled = enabled
        }

        updateNotification()
        return START_STICKY
    }

    private fun updateNotification() {
        val statusText = if (isTrackingEnabled) "Sharing location as $currentUserId" else "Location sharing is paused"
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Location Tracker")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
        startForeground(1, notification)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                CHANNEL_ID, "Location Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(serviceChannel)
        }
    }

    override fun onDestroy() {
        locationManager.removeUpdates(locationListener)
        hubConnection.stop()
        super.onDestroy()
    }
}
