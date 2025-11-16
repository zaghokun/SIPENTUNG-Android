package com.zagho.sipentung

import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.google.android.material.bottomappbar.BottomAppBar
import com.google.android.material.floatingactionbutton.FloatingActionButton

class MainActivity : AppCompatActivity() {

    private var userRole: String = "PATIENT"

    private val dashboardFragment = DashboardFragment()
    private val settingsFragment = SettingsFragment()
    private val profileFragment = ProfileFragment()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Ambil data dari LoginActivity
        userRole = intent.getStringExtra("USER_ROLE") ?: "PATIENT"
        val userUid = intent.getStringExtra("USER_UID")
        val patientIdToMonitor = intent.getStringExtra("PATIENT_ID_TO_MONITOR")
        Log.d("MainActivity", "User Role: $userRole, UID: $userUid")

        // Siapkan bundle berisi semua info user
        val bundle = Bundle().apply {
            putString("USER_ROLE", userRole)
            putString("USER_UID", userUid)
            putString("PATIENT_ID_TO_MONITOR", patientIdToMonitor)
        }

        // Berikan bundle ke semua fragment
        dashboardFragment.arguments = bundle
        settingsFragment.arguments = bundle
        profileFragment.arguments = bundle

        // Hubungkan komponen UI
        val bottomAppBar = findViewById<BottomAppBar>(R.id.bottom_app_bar)
        val fabHome = findViewById<FloatingActionButton>(R.id.fab_home)

        // Tampilkan dashboard pertama kali (hanya saat pertama dibuat)
        if (savedInstanceState == null) {
            replaceFragment(dashboardFragment)
        }

        // Tombol Home (FAB)
        fabHome.setOnClickListener {
            replaceFragment(dashboardFragment)
        }

        // Menu item di BottomAppBar (Settings dan Profile)
        bottomAppBar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.nav_settings -> {
                    replaceFragment(settingsFragment)
                    true
                }
                R.id.nav_profile -> {
                    replaceFragment(profileFragment)
                    true
                }
                else -> false
            }
        }
    }

    // Fungsi ganti fragment
    private fun replaceFragment(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                android.R.anim.fade_in,
                android.R.anim.fade_out
            )
            .replace(R.id.fragment_container, fragment)
            .commit()
    }
}
