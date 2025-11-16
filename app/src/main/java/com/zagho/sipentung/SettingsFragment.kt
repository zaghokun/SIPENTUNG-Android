package com.zagho.sipentung

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.RelativeLayout
import android.widget.Spinner
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.Fragment

class SettingsFragment : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        // Inflate layout baru yang kita buat
        return inflater.inflate(R.layout.fragment_settings, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Ambil SharedPreferences (tempat menyimpan setting)
        val sharedPrefs = requireActivity().getSharedPreferences("SipentungPrefs", Context.MODE_PRIVATE)

        // --- Setup Spinner (Dropdown) ---
        setupSpinner(view, R.id.spinner_heart_rate, R.array.sound_options_array)
        setupSpinner(view, R.id.spinner_blood_pressure, R.array.sound_options_array)
        setupSpinner(view, R.id.spinner_theme, R.array.theme_options_array)

        // --- Setup Klik Tombol ---
        val rowDevice = view.findViewById<RelativeLayout>(R.id.row_device_connection)
        rowDevice.setOnClickListener {
            Toast.makeText(requireContext(), "Buka halaman koneksi device...", Toast.LENGTH_SHORT).show()
            // TODO: Buka activity/fragment untuk koneksi BLE
        }

        val rowLanguage = view.findViewById<RelativeLayout>(R.id.row_language)
        rowLanguage.setOnClickListener {
            Toast.makeText(requireContext(), "Buka pilihan bahasa...", Toast.LENGTH_SHORT).show()
            // TODO: Buka dialog/activity ganti bahasa
        }

        val rowHelp = view.findViewById<RelativeLayout>(R.id.row_help)
        rowHelp.setOnClickListener {
            Toast.makeText(requireContext(), "Buka halaman Bantuan & Tentang", Toast.LENGTH_SHORT).show()
            // TODO: Buka activity Bantuan/Tentang
        }

        // --- (Opsional) Logika untuk Tema ---
        val themeSpinner = view.findViewById<Spinner>(R.id.spinner_theme)

        // Baca data tersimpan
        val currentTheme = sharedPrefs.getInt("APP_THEME", AppCompatDelegate.MODE_NIGHT_NO) // Default Terang
        themeSpinner.setSelection(if (currentTheme == AppCompatDelegate.MODE_NIGHT_YES) 1 else 0) // 0=Light, 1=Dark

        // Simpan data saat dipilih
        // (Catatan: Ini perlu listener yang lebih canggih, tapi untuk UI sudah cukup)
    }

    // Fungsi helper untuk setup spinner
    private fun setupSpinner(view: View, spinnerId: Int, arrayResourceId: Int) {
        val spinner = view.findViewById<Spinner>(spinnerId)
        ArrayAdapter.createFromResource(
            requireContext(),
            arrayResourceId,
            android.R.layout.simple_spinner_item
        ).also { adapter ->
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spinner.adapter = adapter
        }
    }
}