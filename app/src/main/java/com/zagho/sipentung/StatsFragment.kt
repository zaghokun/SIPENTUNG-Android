package com.zagho.sipentung

import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.formatter.ValueFormatter
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class StatsFragment : Fragment() {

    private val db = Firebase.firestore
    private var patientIdToFetch: String? = null

    private lateinit var bpmChart: LineChart
    private lateinit var spo2Chart: LineChart
    private lateinit var tvLoading: TextView

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_stats, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        bpmChart = view.findViewById(R.id.chart_bpm)
        spo2Chart = view.findViewById(R.id.chart_spo2)
        tvLoading = view.findViewById(R.id.tv_stats_loading)

        // 1. Tentukan ID pasien mana yang datanya akan diambil
        val userRole = arguments?.getString("USER_ROLE")
        if (userRole == "PATIENT") {
            patientIdToFetch = arguments?.getString("USER_UID")
        } else { // Asumsikan FAMILY
            patientIdToFetch = arguments?.getString("PATIENT_ID_TO_MONITOR")
        }

        // 2. Mulai ambil data
        if (patientIdToFetch != null) {
            loadChartData(patientIdToFetch!!)
        } else {
            Log.e("StatsFragment", "Tidak bisa memuat statistik, ID Pasien null")
            tvLoading.text = "Error: Tidak bisa memuat data (ID Pasien tidak ditemukan)"
        }
    }

    private fun loadChartData(patientId: String) {
        tvLoading.text = "Memuat data riwayat..."

        // Tentukan batas waktu (7 hari terakhir)
        val sevenDaysAgo = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)

        // Query ke koleksi "vitals_log"
        db.collection("patients").document(patientId)
            .collection("vitals_log")
            .whereGreaterThan("timestamp", sevenDaysAgo)
            .orderBy("timestamp", Query.Direction.ASCENDING) // Urutkan dari terlama ke terbaru
            .get()
            .addOnSuccessListener { querySnapshot ->
                if (querySnapshot.isEmpty) {
                    tvLoading.text = "Belum ada data riwayat."
                    return@addOnSuccessListener
                }

                val bpmEntries = ArrayList<Entry>()
                val spo2Entries = ArrayList<Entry>()

                // Ambil timestamp referensi (paling awal) untuk sumbu X
                val referenceTimestamp = querySnapshot.documents.first().getLong("timestamp") ?: 0

                for (doc in querySnapshot.documents) {
                    val timestamp = doc.getLong("timestamp") ?: 0
                    val bpm = doc.getLong("bpm")?.toFloat()
                    val spo2 = doc.getDouble("spo2")?.toFloat()

                    // Ubah timestamp menjadi "jam" relatif dari data pertama
                    val timeInHours = (timestamp - referenceTimestamp).toFloat() / (1000 * 60 * 60)

                    if (bpm != null && bpm > 0) { // Filter data 0
                        bpmEntries.add(Entry(timeInHours, bpm))
                    }
                    if (spo2 != null && spo2 > 0) { // Filter data 0
                        spo2Entries.add(Entry(timeInHours, spo2))
                    }
                }

                if (bpmEntries.isEmpty() && spo2Entries.isEmpty()) {
                    tvLoading.text = "Data riwayat valid tidak ditemukan."
                    return@addOnSuccessListener
                }

                // Gambar grafik
                setupChart(bpmChart, bpmEntries, "BPM", Color.RED)
                setupChart(spo2Chart, spo2Entries, "SpO2", Color.BLUE)

                tvLoading.visibility = View.GONE // Sembunyikan teks "Loading"
            }
            .addOnFailureListener { e ->
                Log.e("StatsFragment", "Gagal mengambil data vitals_log", e)
                tvLoading.text = "Gagal mengambil data riwayat."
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
        dataSet.setDrawCircles(false) // Jangan gambar titik (terlalu banyak)
        dataSet.lineWidth = 2f

        val lineData = LineData(dataSet)
        chart.data = lineData

        // Kustomisasi Sumbu X (Waktu)
        val xAxis = chart.xAxis
        xAxis.position = XAxis.XAxisPosition.BOTTOM
        xAxis.granularity = 1.0f // Tampilkan label per 1 jam
        xAxis.valueFormatter = object : ValueFormatter() {
            override fun getFormattedValue(value: Float): String {
                // Tampilkan sebagai "Jam ke-X"
                return "${value.toInt()} jam"
            }
        }

        // Kustomisasi Sumbu Y (Nilai)
        chart.axisRight.isEnabled = false // Matikan sumbu Y kanan
        chart.description.text = "" // Hapus deskripsi
        chart.legend.isEnabled = false // Matikan legenda

        chart.invalidate() // Refresh grafik
    }
}