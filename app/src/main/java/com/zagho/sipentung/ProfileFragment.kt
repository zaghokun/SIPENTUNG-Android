package com.zagho.sipentung

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.ktx.auth
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase

class ProfileFragment : Fragment() {

    private lateinit var auth: FirebaseAuth
    private val db = Firebase.firestore
    private var userUid: String? = null
    private var userRole: String? = null

    // Deklarasi UI baru
    private lateinit var tvProfileName: TextView
    private lateinit var tvProfileDetails: TextView
    private lateinit var tvAvgHeartRate: TextView
    private lateinit var tvDaysMonitored: TextView
    private lateinit var tvDeviceStatus: TextView
    private lateinit var statusDot: View
    private lateinit var rowEditProfile: RelativeLayout
    private lateinit var rowMonitoringHistory: RelativeLayout
    private lateinit var rowLogout: RelativeLayout // Menggantikan btnLogout

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        // Ganti ke layout baru
        return inflater.inflate(R.layout.fragment_profile, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        auth = Firebase.auth

        // Hubungkan UI baru
        tvProfileName = view.findViewById(R.id.tv_profile_name)
        tvProfileDetails = view.findViewById(R.id.tv_profile_details)
        tvAvgHeartRate = view.findViewById(R.id.tv_avg_heart_rate)
        tvDaysMonitored = view.findViewById(R.id.tv_days_monitored)
        tvDeviceStatus = view.findViewById(R.id.tv_device_status_profile)
        statusDot = view.findViewById(R.id.status_dot)
        rowEditProfile = view.findViewById(R.id.row_edit_profile)
        rowMonitoringHistory = view.findViewById(R.id.row_monitoring_history)
        rowLogout = view.findViewById(R.id.row_logout) // Tombol logout baru

        // Hubungkan Kartu Kode Pasien dan TextView di dalamnya
        val cardPatientCode = view.findViewById<RelativeLayout>(R.id.card_patient_code)
        val tvPatientCode = view.findViewById<TextView>(R.id.tv_patient_code)


        // Ambil info dari arguments (Logika lama Anda, sudah benar)
        userRole = arguments?.getString("USER_ROLE")
        userUid = arguments?.getString("USER_UID")
        val patientIdToMonitor = arguments?.getString("PATIENT_ID_TO_MONITOR")

        // Tampilkan info berdasarkan peran
        if (userRole == "PATIENT") {
            // Pasien melihat datanya sendiri
            userUid?.let { loadUserData(it) }

            // Tampilkan kartu Kode Pasien dan isi UID-nya
            cardPatientCode.visibility = View.VISIBLE
            tvPatientCode.text = userUid

            // TODO: Tambahkan logic untuk cek status device dari Service
            // tvDeviceStatus.text = "HeartBand Pro - Connected"
            // statusDot.visibility = View.VISIBLE
        } else { // Asumsikan FAMILY
            // Keluarga melihat data pasien yang dipantau
            patientIdToMonitor?.let { loadUserData(it) }
            // Keluarga tidak perlu lihat status device
            view.findViewById<View>(R.id.row_device_status).visibility = View.GONE

            // Pastikan kartu Kode Pasien tersembunyi untuk Keluarga
            cardPatientCode.visibility = View.GONE
        }

        // --- Fungsionalitas Tombol ---
        rowEditProfile.setOnClickListener {
            Toast.makeText(requireContext(), "Buka Edit Profil...", Toast.LENGTH_SHORT).show()
        }

        rowMonitoringHistory.setOnClickListener {
            Toast.makeText(requireContext(), "Buka Riwayat Monitoring...", Toast.LENGTH_SHORT).show()
            // Anda bisa pindah ke StatsFragment di sini jika mau
            // requireActivity().supportFragmentManager.beginTransaction()
            //    .replace(R.id.fragment_container, StatsFragment().apply { arguments = this@ProfileFragment.arguments })
            //    .addToBackStack(null)
            //    .commit()
        }

        // Logika Logout Anda (dipindahkan ke row_logout)
        rowLogout.setOnClickListener {
            // Hentikan service monitoring (jika sedang berjalan)
            if (userRole == "PATIENT") {
                val serviceIntent = Intent(requireActivity(), BleMonitoringService::class.java)
                requireActivity().stopService(serviceIntent)
            }

            // Logout dari Firebase
            auth.signOut()

            // Pindah kembali ke LoginActivity
            val intent = Intent(requireActivity(), LoginActivity::class.java)
            startActivity(intent)

            // Tutup semua activity sebelumnya (MainActivity)
            requireActivity().finishAffinity()
        }
    }

    private fun loadUserData(userId: String) {
        db.collection("users").document(userId).get()
            .addOnSuccessListener { document ->
                if (!isAdded) return@addOnSuccessListener // Cek jika fragment masih ada
                if (document != null && document.exists()) {
                    val email = document.getString("email")

                    // Ambil nama dari email (sebelum @) sebagai placeholder
                    val name = email?.split("@")?.get(0)?.replaceFirstChar { it.uppercase() } ?: "Pengguna"

                    tvProfileName.text = name

                    // Kita tidak punya data "Umur" atau "Wanita" di Firestore
                    // Jadi kita tampilkan role dan email
                    val roleDisplay = document.getString("role")?.lowercase()?.replaceFirstChar { it.uppercase() }
                    tvProfileDetails.text = "$roleDisplay • $email"

                    // TODO: Ambil data "Avg Heart Rate" dan "Days Monitored"
                    // Ini butuh query tambahan ke koleksi 'vitals_log'
                    tvAvgHeartRate.text = "74" // Data dummy
                    tvDaysMonitored.text = "127" // Data dummy

                } else {
                    Log.w("ProfileFragment", "Dokumen user tidak ditemukan untuk UID: $userId")
                    tvProfileName.text = "User Tidak Ditemukan"
                    tvProfileDetails.text = "UID: $userId"
                }
            }
            .addOnFailureListener { exception ->
                Log.e("ProfileFragment", "Gagal mengambil data user", exception)
                tvProfileName.text = "Gagal Memuat"
            }
    }
}