package com.zagho.sipentung

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.formatter.ValueFormatter
import com.google.firebase.auth.ktx.auth
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class DashboardFragment : Fragment() {

    // --- Variabel Peran & Data ---
    private var userRole: String = "PATIENT"
    private var userUid: String? = null
    private var patientIdToMonitor: String? = null

    // --- Variabel Firebase ---
    private val db = Firebase.firestore
    private var alertListener: ListenerRegistration? = null

    // --- Variabel UI (SESUAI XML BARU ANDA) ---
    private lateinit var tvHealthStatusTitle: TextView
    private lateinit var tvBpmValueCircle: TextView // BPM di dalam lingkaran
    private lateinit var tvBpValueCircle: TextView // BP di dalam lingkaran
    private lateinit var tvStatusCircle: TextView // "Normal" di dalam lingkaran
    private lateinit var circleBackground: LinearLayout // Latar belakang lingkaran

    private lateinit var cardDevice: LinearLayout
    private lateinit var tvDeviceStatus: TextView
    private lateinit var btnConnect: Button
    private lateinit var btnDisconnect: Button

    private lateinit var tvBpmCard: TextView // BPM di kartu
    private lateinit var tvSpo2Card: TextView // SpO2 di kartu
    private lateinit var tvMlStatusCard: TextView // Status ML di kartu

    private lateinit var chartDashboard: LineChart
    private lateinit var tvStatsLoading: TextView

    // --- (Handler Izin & Broadcast Receiver... sama) ---
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.entries.all { it.value }
        if (allGranted) {
            startMonitoringService()
        } else {
            Toast.makeText(requireContext(), "Semua izin diperlukan", Toast.LENGTH_LONG).show()
        }
    }

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!isAdded) return // Pastikan fragment masih "attached"
            when (intent.action) {
                BleMonitoringService.ACTION_STATUS_UPDATE -> {
                    val statusText = intent.getStringExtra(BleMonitoringService.EXTRA_STATUS_TEXT) ?: "Terputus"
                    parseAndDisplayStatus(statusText)
                }
                BleMonitoringService.ACTION_BPM_UPDATE -> {
                    val data = intent.getStringExtra(BleMonitoringService.EXTRA_DATA) ?: "0"
                    val bpmText = if (data == "0") "-- BPM" else "$data BPM"
                    tvBpmCard.text = bpmText
                    tvBpmValueCircle.text = "💓 $bpmText" // Update lingkaran juga
                }
                BleMonitoringService.ACTION_SPO2_UPDATE -> {
                    val data = intent.getStringExtra(BleMonitoringService.EXTRA_DATA) ?: "0.0"
                    val spo2Text = if (data == "0.0") "-- %" else "$data %"
                    tvSpo2Card.text = spo2Text
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        // Inflate layout baru
        return inflater.inflate(R.layout.fragment_dashboard, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // 1. Hubungkan semua UI
        tvHealthStatusTitle = view.findViewById(R.id.tv_health_status_title)
        tvBpmValueCircle = view.findViewById(R.id.tv_bpm_value)
        tvBpValueCircle = view.findViewById(R.id.tv_bp_value)
        tvStatusCircle = view.findViewById(R.id.tv_status)
        circleBackground = view.findViewById(R.id.circle_background) // Ambil lingkaran

        cardDevice = view.findViewById(R.id.card_device)
        tvDeviceStatus = view.findViewById(R.id.tv_device_status)
        btnConnect = view.findViewById(R.id.btn_connect)
        btnDisconnect = view.findViewById(R.id.btn_disconnect)

        tvBpmCard = view.findViewById(R.id.tv_bpm)
        tvSpo2Card = view.findViewById(R.id.tv_spo2)
        tvMlStatusCard = view.findViewById(R.id.tv_ml_status)

        chartDashboard = view.findViewById(R.id.chart_dashboard)
        tvStatsLoading = view.findViewById(R.id.tv_stats_loading)

        // PENTING: Set BP ke N/A (Sensor Anda tidak bisa mengukur ini)
        tvBpValueCircle.text = "BP: N/A"

        // 2. Ambil info peran dari arguments
        userRole = arguments?.getString("USER_ROLE") ?: "PATIENT"
        userUid = arguments?.getString("USER_UID")
        patientIdToMonitor = arguments?.getString("PATIENT_ID_TO_MONITOR")

        // 3. Terapkan logika berdasarkan peran
        if (userRole == "PATIENT") {
            setupPatientUI()
            loadChartData(userUid) // Pasien memuat data grafiknya sendiri
        } else {
            setupFamilyUI()
            loadChartData(patientIdToMonitor) // Keluarga memuat data grafik pasien
        }
    }

    // --- Logika untuk PASIEN ---
    private fun setupPatientUI() {
        Log.d("DashboardFragment", "Setup UI untuk PASIEN")
        tvHealthStatusTitle.text = "Health Status"

        // Tampilkan kartu perangkat
        cardDevice.visibility = View.VISIBLE

        btnConnect.setOnClickListener { checkPermissionsAndStartService() }
        btnDisconnect.setOnClickListener { stopMonitoringService() }

        // Daftarkan receiver untuk mendengarkan service
        val filter = IntentFilter()
        filter.addAction(BleMonitoringService.ACTION_STATUS_UPDATE)
        filter.addAction(BleMonitoringService.ACTION_BPM_UPDATE)
        filter.addAction(BleMonitoringService.ACTION_SPO2_UPDATE)
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(broadcastReceiver, filter)
    }

    // --- Logika untuk KELUARGA ---
    private fun setupFamilyUI() {
        Log.d("DashboardFragment", "Setup UI untuk KELUARGA")

        // Sembunyikan kartu perangkat
        cardDevice.visibility = View.GONE
        tvHealthStatusTitle.text = "Pantau Pasien" // Ganti judul

        if (patientIdToMonitor != null) {
            startListeningToFirebase(patientIdToMonitor!!)
        } else {
            Log.e("DashboardFragment", "Keluarga login tapi patientIdToMonitor NULL")
            tvMlStatusCard.text = "Akun Anda belum terhubung ke Pasien manapun."
        }
    }

    // --- Fungsi Broadcast Receiver Helper (untuk Pasien) ---
    private fun parseAndDisplayStatus(statusText: String) {
        when {
            statusText.contains("AFIB DETECTED") -> {
                tvDeviceStatus.text = "Terhubung"
                tvDeviceStatus.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_green_dark))
                tvMlStatusCard.text = "Peringatan! AFib Terdeteksi"
                tvMlStatusCard.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_red_dark))
                tvStatusCircle.text = "Peringatan"
                tvStatusCircle.setBackgroundResource(R.drawable.bg_status_red)
                // TODO: Ganti background lingkaran (circleBackground) ke gradien merah
            }
            statusText.contains("NORMAL") -> {
                tvDeviceStatus.text = "Terhubung"
                tvDeviceStatus.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_green_dark))
                tvMlStatusCard.text = "Kondisi Normal"
                tvMlStatusCard.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_green_dark))
                tvStatusCircle.text = "Normal"
                tvStatusCircle.setBackgroundResource(R.drawable.bg_status_green)
                // TODO: Ganti background lingkaran ke hijau
            }
            statusText.contains("Letakkan Jari") -> {
                tvDeviceStatus.text = "Terhubung"
                tvDeviceStatus.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_green_dark))
                tvMlStatusCard.text = "Letakkan Jari di Sensor"
                tvMlStatusCard.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.darker_gray))
                tvStatusCircle.text = "Letakkan Jari"
                tvStatusCircle.setBackgroundResource(R.drawable.bg_status_gray)
                // TODO: Ganti background lingkaran ke abu-abu
            }
            statusText.contains("Mengumpulkan data") -> {
                tvDeviceStatus.text = "Terhubung"
                tvDeviceStatus.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_green_dark))
                tvMlStatusCard.text = "Menganalisis..."
                tvMlStatusCard.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.darker_gray))
                tvStatusCircle.text = "Menganalisis"
                tvStatusCircle.setBackgroundResource(R.drawable.bg_status_gray)
            }
            else -> { // (Scanning, Terputus, Gagal, dll)
                tvDeviceStatus.text = statusText
                tvDeviceStatus.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_red_dark))
                tvMlStatusCard.text = "---"
                tvMlStatusCard.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.darker_gray))
                tvStatusCircle.text = "Offline"
                tvStatusCircle.setBackgroundResource(R.drawable.bg_status_gray)
                tvBpmCard.text = "-- BPM"
                tvSpo2Card.text = "-- %"
                tvBpmValueCircle.text = "💓 -- BPM"
            }
        }
    }

    // --- Fungsi Firebase (untuk Keluarga) ---
    private fun startListeningToFirebase(patientId: String) {
        alertListener?.remove()

        // Query untuk mendengarkan 1 peringatan TERBARU
        val alertsQuery = db.collection("patients").document(patientId)
            .collection("alerts")
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .limit(1)

        alertListener = alertsQuery.addSnapshotListener { snapshots, e ->
            if (e != null) { /* ... (Handle error) ... */ return@addSnapshotListener }
            if (!isAdded) return@addSnapshotListener

            if (snapshots != null && !snapshots.isEmpty) {
                // Ada data peringatan
                val latestAlert = snapshots.documents[0]
                val message = latestAlert.getString("message") ?: "Status tidak diketahui"
                val bpm = latestAlert.getLong("bpm") ?: 0
                val spo2 = latestAlert.getDouble("spo2") ?: 0.0

                tvMlStatusCard.text = "Peringatan Terakhir: $message"
                tvMlStatusCard.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_red_dark))
                tvStatusCircle.text = "Peringatan"
                tvStatusCircle.setBackgroundResource(R.drawable.bg_status_red)
                tvBpmCard.text = "$bpm BPM"
                tvBpmValueCircle.text = "💓 $bpm BPM"
                tvSpo2Card.text = "$spo2 %"
                // TODO: Ganti background lingkaran ke merah
            } else {
                // Belum ada peringatan
                tvMlStatusCard.text = "Kondisi Normal"
                tvMlStatusCard.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_green_dark))
                tvStatusCircle.text = "Normal"
                tvStatusCircle.setBackgroundResource(R.drawable.bg_status_green)
                tvBpmCard.text = "-- BPM"
                tvBpmValueCircle.text = "💓 -- BPM"
                tvSpo2Card.text = "-- %"
                // TODO: Ganti background lingkaran ke hijau
            }
        }
    }

    // --- Fungsi untuk memuat data GRAFIK ---
    private fun loadChartData(patientId: String?) {
        if (patientId == null) {
            tvStatsLoading.text = "Error: ID Pasien tidak ditemukan"
            return
        }
        tvStatsLoading.text = "Memuat data riwayat..."
        val sevenDaysAgo = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)

        db.collection("patients").document(patientId)
            .collection("vitals_log")
            .whereGreaterThan("timestamp", sevenDaysAgo)
            .orderBy("timestamp", Query.Direction.ASCENDING)
            .get()
            .addOnSuccessListener { querySnapshot ->
                if (!isAdded) return@addOnSuccessListener
                if (querySnapshot.isEmpty) {
                    tvStatsLoading.text = "Belum ada data riwayat."
                    return@addOnSuccessListener
                }
                val bpmEntries = ArrayList<Entry>()
                val referenceTimestamp = querySnapshot.documents.first().getLong("timestamp") ?: 0
                for (doc in querySnapshot.documents) {
                    val timestamp = doc.getLong("timestamp") ?: 0
                    val bpm = doc.getLong("bpm")?.toFloat()
                    val timeInHours = (timestamp - referenceTimestamp).toFloat() / (1000 * 60 * 60)
                    if (bpm != null && bpm > 0) {
                        bpmEntries.add(Entry(timeInHours, bpm))
                    }
                }
                if (bpmEntries.isEmpty()) {
                    tvStatsLoading.text = "Data riwayat valid tidak ditemukan."
                    return@addOnSuccessListener
                }
                setupChart(chartDashboard, bpmEntries, "BPM", Color.RED)
                tvStatsLoading.visibility = View.GONE
                chartDashboard.visibility = View.VISIBLE
            }
            .addOnFailureListener { e ->
                Log.e("DashboardFragment", "Gagal mengambil data vitals_log", e)
                if (isAdded) tvStatsLoading.text = "Gagal mengambil data riwayat."
            }
    }

    private fun setupChart(chart: LineChart, entries: List<Entry>, label: String, color: Int) {
        if (entries.isEmpty()) {
            chart.clear()
            chart.invalidate()
            return
        }
        val dataSet = LineDataSet(entries, label)
        dataSet.color = color
        dataSet.setCircleColor(color)
        dataSet.valueTextColor = Color.BLACK
        dataSet.valueTextSize = 10f
        dataSet.setDrawCircles(false)
        dataSet.lineWidth = 2f
        val lineData = LineData(dataSet)
        chart.data = lineData
        val xAxis = chart.xAxis
        xAxis.position = XAxis.XAxisPosition.BOTTOM
        xAxis.granularity = 1.0f
        xAxis.valueFormatter = object : ValueFormatter() {
            override fun getFormattedValue(value: Float): String {
                return "${value.toInt()} jam"
            }
        }
        chart.axisRight.isEnabled = false
        chart.description.text = ""
        chart.legend.isEnabled = false
        chart.invalidate()
    }
    // --- AKHIR FUNGSI GRAFIK ---

    // --- (Fungsi Helper Lainnya... SAMA) ---
    private fun fetchUserName() {
        // Kita tidak punya tvGreeting lagi, jadi bisa hapus/simplifikasi
        val uid = Firebase.auth.currentUser?.uid
        if (uid != null) {
            db.collection("users").document(uid).get()
                .addOnSuccessListener { doc ->
                    if (isAdded && doc != null && doc.exists()) {
                        val email = doc.getString("email")?.split("@")?.get(0) ?: "Pengguna"
                        // Ganti judul
                        tvHealthStatusTitle.text = "Status: $email"
                    }
                }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        if (userRole == "PATIENT") {
            LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(broadcastReceiver)
        }
        alertListener?.remove()
    }

    // --- (Fungsi Start/Stop Service & Izin... SAMA) ---
    private fun checkPermissionsAndStartService() {
        val requiredPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            arrayOf(Manifest.permission.BLUETOOTH, Manifest.permission.BLUETOOTH_ADMIN, Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val permissionsToRequest = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(requireContext(), it) != PackageManager.PERMISSION_GRANTED
        }
        if (permissionsToRequest.isEmpty()) {
            startMonitoringService()
        } else {
            requestPermissionLauncher.launch(permissionsToRequest.toTypedArray())
        }
    }

    private fun startMonitoringService() {
        if (userUid == null) {
            Toast.makeText(requireContext(), "Error: Tidak bisa memulai service tanpa ID User.", Toast.LENGTH_LONG).show()
            return
        }
        val serviceIntent = Intent(requireActivity(), BleMonitoringService::class.java)
        serviceIntent.putExtra("PATIENT_UID", userUid)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            requireActivity().startForegroundService(serviceIntent)
        } else {
            requireActivity().startService(serviceIntent)
        }
        Toast.makeText(requireContext(), "Monitoring Service Dimulai", Toast.LENGTH_SHORT).show()
    }

    private fun stopMonitoringService() {
        val serviceIntent = Intent(requireActivity(), BleMonitoringService::class.java)
        requireActivity().stopService(serviceIntent)
        Toast.makeText(requireContext(), "Monitoring Service Dihentikan", Toast.LENGTH_SHORT).show()

        // Reset UI
        tvDeviceStatus.text = "Terputus"
        tvDeviceStatus.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.holo_red_dark))
        tvMlStatusCard.text = "---"
        tvMlStatusCard.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.darker_gray))
        tvBpmCard.text = "-- BPM"
        tvSpo2Card.text = "-- %"
        tvBpmValueCircle.text = "💓 -- BPM"
        tvStatusCircle.text = "Offline"
        tvStatusCircle.setBackgroundResource(R.drawable.bg_status_gray)
    }
}