package ru.valentin3131.lab2kotlin

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.widget.*
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.yandex.mapkit.Animation
import com.yandex.mapkit.MapKitFactory
import com.yandex.mapkit.geometry.Point
import com.yandex.mapkit.map.*
import com.yandex.runtime.image.ImageProvider
import okhttp3.*
import ru.valentin3131.lab2kotlin.databinding.ActivityMainBinding
import java.io.IOException
import java.util.*
import java.util.concurrent.ConcurrentHashMap

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var mapObjects: MapObjectCollection
    private val userMarkers = ConcurrentHashMap<String, PlacemarkMapObject>()
    private val client = OkHttpClient()
    private val gson = Gson()

    private lateinit var myUserId: String
    private var isTrackingEnabled = true
    private var isShowMeEnabled = true
    private var isFirstLocationUpdate = true
    private val trackedUserIds = mutableSetOf<String>()
    private val allAvailableUsers = mutableSetOf<String>()

    private lateinit var settingsLauncher: ActivityResultLauncher<Intent>

    private val locationUpdateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == LocationService.ACTION_LOCATION_UPDATE) {
                val userId = intent.getStringExtra(LocationService.EXTRA_USER_ID) ?: return
                val lat = intent.getDoubleExtra(LocationService.EXTRA_LAT, 0.0)
                val lng = intent.getDoubleExtra(LocationService.EXTRA_LNG, 0.0)
                
                if (userId != myUserId) {
                    allAvailableUsers.add(userId)
                }
                
                if ((userId == myUserId && isShowMeEnabled) || trackedUserIds.contains(userId)) {
                    runOnUiThread { 
                        updateUserMarker(userId, lat, lng)
                        if (userId == myUserId && isFirstLocationUpdate) {
                            moveCameraToPoint(lat, lng)
                            isFirstLocationUpdate = false
                        }
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        val prefs = getSharedPreferences("app_prefs", MODE_PRIVATE)
        myUserId = prefs.getString("user_id", null) ?: ("Me_" + UUID.randomUUID().toString().take(4)).also {
            prefs.edit().putString("user_id", it).apply()
        }

        MapKitFactory.setApiKey(BuildConfig.MY_API_KEY)
        MapKitFactory.initialize(this)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)

        mapObjects = binding.mapview.map.mapObjects.addCollection()

        settingsLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val data = result.data
                data?.getStringExtra("my_user_id")?.let { 
                    if (it != myUserId) {
                        val oldId = myUserId
                        myUserId = it 
                        prefs.edit().putString("user_id", it).apply()
                        userMarkers[oldId]?.let { marker -> mapObjects.remove(marker) }
                        userMarkers.remove(oldId)
                    }
                }
                data?.getBooleanExtra("is_tracking_enabled", true)?.let { 
                    isTrackingEnabled = it 
                }
                data?.getBooleanExtra("is_show_me_enabled", true)?.let { 
                    isShowMeEnabled = it 
                    if (!it) {
                        userMarkers[myUserId]?.let { marker -> mapObjects.remove(marker) }
                        userMarkers.remove(myUserId)
                    }
                }
                data?.getStringArrayListExtra("tracked_user_ids")?.let { 
                    val newList = it.toSet()
                    val removed = trackedUserIds - newList
                    removed.forEach { id ->
                        userMarkers[id]?.let { marker -> mapObjects.remove(marker) }
                        userMarkers.remove(id)
                    }
                    trackedUserIds.clear()
                    trackedUserIds.addAll(newList)
                }
                fetchInitialLocations()
            }
        }

        checkPermissionsAndStartService()
        fetchInitialLocations()
    }

    private fun moveCameraToPoint(lat: Double, lng: Double) {
        binding.mapview.map.move(
            CameraPosition(Point(lat, lng), 14.0f, 0.0f, 0.0f),
            Animation(Animation.Type.SMOOTH, 1.5f),
            null
        )
    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_settings) {
            val intent = Intent(this, SettingsActivity::class.java)
            intent.putExtra("my_user_id", myUserId)
            intent.putExtra("is_tracking_enabled", isTrackingEnabled)
            intent.putExtra("is_show_me_enabled", isShowMeEnabled)
            intent.putStringArrayListExtra("tracked_user_ids", ArrayList(trackedUserIds))
            settingsLauncher.launch(intent)
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun checkPermissionsAndStartService() {
        val permissions = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) permissions.add(Manifest.permission.POST_NOTIFICATIONS)

        val requestPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results.all { it.value }) startLocationService()
        }

        if (permissions.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            startLocationService()
        } else {
            requestPermissionLauncher.launch(permissions.toTypedArray())
        }
    }

    private fun startLocationService() {
        val serviceIntent = Intent(this, LocationService::class.java)
        serviceIntent.putExtra("initial_id", myUserId)
        serviceIntent.putExtra("enabled", isTrackingEnabled)
        ContextCompat.startForegroundService(this, serviceIntent)
    }

    private fun fetchInitialLocations() {
        val request = Request.Builder().url("http://82.202.169.135:5000/locations").build()
        client.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: Call, e: IOException) {}
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!response.isSuccessful) return
                    val body = response.body?.string() ?: return
                    val locations: List<LocationModel> = gson.fromJson(body, object : TypeToken<List<LocationModel>>() {}.type)
                    runOnUiThread {
                        locations.forEach { 
                            if (it.id != myUserId) allAvailableUsers.add(it.id)
                            if ((it.id == myUserId && isShowMeEnabled) || trackedUserIds.contains(it.id)) {
                                updateUserMarker(it.id, it.latitude, it.longitude)
                            }
                        }
                    }
                }
            }
        })
    }

    private fun updateUserMarker(userId: String, lat: Double, lng: Double) {
        val point = Point(lat, lng)
        val marker = userMarkers[userId]
        if (marker != null) {
            marker.geometry = point
        } else {
            val newMarker = mapObjects.addPlacemark(point)
            val icon = createMarkerWithText(userId.take(12), if (userId == myUserId) Color.BLUE else Color.RED)
            newMarker.setIcon(ImageProvider.fromBitmap(icon))
            userMarkers[userId] = newMarker
        }
    }

    private fun createMarkerWithText(text: String, color: Int): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = 35f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val textBounds = Rect()
        paint.getTextBounds(text, 0, text.length, textBounds)
        val iconBitmap = BitmapFactory.decodeResource(resources, android.R.drawable.ic_menu_mylocation)
        val width = iconBitmap.width.coerceAtLeast(textBounds.width()) + 20
        val height = iconBitmap.height + textBounds.height() + 30
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawBitmap(iconBitmap, (width - iconBitmap.width) / 2f, 0f, null)
        canvas.drawText(text, width / 2f, iconBitmap.height.toFloat() + 30f, paint)
        return bitmap
    }

    override fun onStart() {
        super.onStart()
        MapKitFactory.getInstance().onStart()
        binding.mapview.onStart()
        val filter = IntentFilter(LocationService.ACTION_LOCATION_UPDATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(locationUpdateReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(locationUpdateReceiver, filter)
        }
    }

    override fun onStop() {
        binding.mapview.onStop()
        MapKitFactory.getInstance().onStop()
        unregisterReceiver(locationUpdateReceiver)
        super.onStop()
    }
}
