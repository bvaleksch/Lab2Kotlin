package ru.valentin3131.lab2kotlin

import android.content.*
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import okhttp3.*
import ru.valentin3131.lab2kotlin.databinding.ActivitySettingsBinding
import java.io.IOException

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val client = OkHttpClient()
    private val gson = Gson()
    
    private lateinit var availableUsersAdapter: ArrayAdapter<String>
    private lateinit var trackedUsersAdapter: ArrayAdapter<String>

    private var myUserId = ""
    private var isTrackingEnabled = true
    private var isShowMeEnabled = true
    private val trackedUserIds = mutableSetOf<String>()
    private val allAvailableUsers = mutableSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Load data from Intent
        myUserId = intent.getStringExtra("my_user_id") ?: "User"
        isTrackingEnabled = intent.getBooleanExtra("is_tracking_enabled", true)
        isShowMeEnabled = intent.getBooleanExtra("is_show_me_enabled", true)
        val trackedList = intent.getStringArrayListExtra("tracked_user_ids") ?: arrayListOf()
        trackedUserIds.addAll(trackedList)

        setupUI()
        fetchInitialLocations()
    }

    private fun setupUI() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.tvNicknameSettings.text = "Nickname: $myUserId"
        binding.switchTrackMeSettings.isChecked = isTrackingEnabled
        binding.switchShowMeSettings.isChecked = isShowMeEnabled

        binding.btnEditNicknameSettings.setOnClickListener {
            showEditNicknameDialog()
        }

        binding.switchTrackMeSettings.setOnCheckedChangeListener { _, isChecked ->
            isTrackingEnabled = isChecked
            val intent = Intent(this, LocationService::class.java)
            intent.putExtra("action", "TOGGLE_TRACKING")
            intent.putExtra("enabled", isChecked)
            startService(intent)
            
            updateResult()
        }

        binding.switchShowMeSettings.setOnCheckedChangeListener { _, isChecked ->
            isShowMeEnabled = isChecked
            updateResult()
        }

        availableUsersAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, mutableListOf())
        availableUsersAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerAvailableUsersSettings.adapter = availableUsersAdapter

        trackedUsersAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, mutableListOf())
        trackedUsersAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerTrackedUsersSettings.adapter = trackedUsersAdapter

        binding.btnTrackUserSettings.setOnClickListener {
            val selectedUser = binding.spinnerAvailableUsersSettings.selectedItem as? String
            if (selectedUser != null && !trackedUserIds.contains(selectedUser)) {
                trackedUserIds.add(selectedUser)
                updateSpinners()
                updateResult()
            }
        }

        binding.btnRemoveUserSettings.setOnClickListener {
            val selectedUser = binding.spinnerTrackedUsersSettings.selectedItem as? String
            if (selectedUser != null) {
                trackedUserIds.remove(selectedUser)
                updateSpinners()
                updateResult()
            }
        }
        
        updateSpinners()
    }

    private fun updateResult() {
        val resultIntent = Intent()
        resultIntent.putExtra("my_user_id", myUserId)
        resultIntent.putExtra("is_tracking_enabled", isTrackingEnabled)
        resultIntent.putExtra("is_show_me_enabled", isShowMeEnabled)
        resultIntent.putStringArrayListExtra("tracked_user_ids", ArrayList(trackedUserIds))
        setResult(RESULT_OK, resultIntent)
    }

    private fun showEditNicknameDialog() {
        val input = EditText(this)
        input.setText(myUserId)
        input.setSelection(myUserId.length)

        MaterialAlertDialogBuilder(this)
            .setTitle("Edit Nickname")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val newNickname = input.text.toString().trim()
                if (newNickname.isNotEmpty()) {
                    myUserId = newNickname
                    binding.tvNicknameSettings.text = "Nickname: $myUserId"
                    
                    val intent = Intent(this, LocationService::class.java)
                    intent.putExtra("action", "UPDATE_ID")
                    intent.putExtra("new_id", myUserId)
                    startService(intent)
                    
                    updateResult()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateSpinners() {
        val availableToTrack = allAvailableUsers.filter { it != myUserId && !trackedUserIds.contains(it) }.sorted()
        availableUsersAdapter.clear()
        availableUsersAdapter.addAll(availableToTrack)
        
        val currentlyTracked = trackedUserIds.toList().sorted()
        trackedUsersAdapter.clear()
        trackedUsersAdapter.addAll(currentlyTracked)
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
                        }
                        updateSpinners()
                    }
                }
            }
        })
    }
}
