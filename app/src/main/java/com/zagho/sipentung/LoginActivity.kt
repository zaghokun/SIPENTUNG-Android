package com.zagho.sipentung

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.ktx.auth
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase

class LoginActivity : AppCompatActivity() {

    private lateinit var auth: FirebaseAuth
    private val db = Firebase.firestore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        auth = Firebase.auth

        // Cek apakah user sudah login
        if (auth.currentUser != null) {
            Log.d("Login", "User sudah login, cek role...")
            checkUserRoleAndNavigate(auth.currentUser!!.uid)
        }
        // Jika belum login, biarkan layout tampil

        // Hubungkan variabel
        val etEmail = findViewById<EditText>(R.id.et_email_login)
        val etPassword = findViewById<EditText>(R.id.et_password_login)
        val btnLogin = findViewById<Button>(R.id.btn_login)
        val tvGoToRegister = findViewById<TextView>(R.id.tv_go_to_register)

        // Atur listener
        btnLogin.setOnClickListener {
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString().trim()

            if (email.isEmpty() || password.isEmpty()) {
                Toast.makeText(this, "Email dan Password tidak boleh kosong", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            auth.signInWithEmailAndPassword(email, password)
                .addOnCompleteListener { task ->
                    if (task.isSuccessful) {
                        Log.d("Login", "signInWithEmail:success")
                        checkUserRoleAndNavigate(auth.currentUser!!.uid)
                    } else {
                        Log.w("Login", "signInWithEmail:failure", task.exception)
                        Toast.makeText(this, "Login Gagal: ${task.exception?.message}", Toast.LENGTH_SHORT).show()
                    }
                }
        }

        tvGoToRegister.setOnClickListener {
            val intent = Intent(this, RegisterActivity::class.java)
            startActivity(intent)
        }
    }

    private fun checkUserRoleAndNavigate(userId: String) {
        db.collection("users").document(userId).get()
            .addOnSuccessListener { document ->
                if (document != null && document.exists()) {
                    val role = document.getString("role") ?: "PATIENT"
                    Log.d("Login", "Role: $role. Membuka MainActivity.")
                    val intent = Intent(this, MainActivity::class.java)
                    intent.putExtra("USER_ROLE", role)
                    intent.putExtra("USER_UID", userId)

                    if (role == "FAMILY") {
                        val patientId = document.getString("monitoringPatientId")
                        if (patientId != null) {
                            intent.putExtra("PATIENT_ID_TO_MONITOR", patientId)
                        } else {
                            Log.e("Login", "Role FAMILY tapi 'monitoringPatientId' tidak ada!")
                            Toast.makeText(this, "Error: Akun keluarga ini tidak terhubung ke pasien.", Toast.LENGTH_LONG).show()
                            auth.signOut()
                            return@addOnSuccessListener
                        }
                    }

                    startActivity(intent)
                    finish()

                } else {
                    Log.w("Login", "Data user tidak ditemukan di Firestore.")
                    Toast.makeText(this, "Data user tidak ditemukan.", Toast.LENGTH_SHORT).show()
                    auth.signOut()
                }
            }
            .addOnFailureListener { exception ->
                Log.w("Login", "Gagal mengambil data user", exception)
                Toast.makeText(this, "Gagal mengambil data user.", Toast.LENGTH_SHORT).show()
            }
    }
}