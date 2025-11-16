package com.zagho.sipentung

import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.ktx.auth
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase

class RegisterActivity : AppCompatActivity() {

    private lateinit var auth: FirebaseAuth
    private val db = Firebase.firestore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_register)

        auth = Firebase.auth

        val etEmail = findViewById<EditText>(R.id.et_email_register)
        val etPassword = findViewById<EditText>(R.id.et_password_register)
        val rgRoles = findViewById<RadioGroup>(R.id.rg_roles)
        val btnRegister = findViewById<Button>(R.id.btn_register)
        val tvGoToLogin = findViewById<TextView>(R.id.tv_go_to_login)
        val etPatientCode = findViewById<EditText>(R.id.et_patient_code)

        // Listener untuk RadioGroup (muncul/sembunyikan Kode Pasien)
        rgRoles.setOnCheckedChangeListener { group, checkedId ->
            if (checkedId == R.id.rb_family) {
                etPatientCode.visibility = View.VISIBLE
            } else {
                etPatientCode.visibility = View.GONE
            }
        }

        btnRegister.setOnClickListener {
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString().trim()
            val patientCode = etPatientCode.text.toString().trim()

            if (email.isEmpty() || password.isEmpty()) {
                Toast.makeText(this, "Email dan Password tidak boleh kosong", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            if (password.length < 6) {
                Toast.makeText(this, "Password minimal 6 karakter", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val selectedRoleId = rgRoles.checkedRadioButtonId
            val role = if (selectedRoleId == R.id.rb_patient) "PATIENT" else "FAMILY"

            if (role == "FAMILY" && patientCode.isEmpty()) {
                Toast.makeText(this, "Keluarga harus memasukkan Kode Pasien", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // Buat akun baru di Firebase Auth
            auth.createUserWithEmailAndPassword(email, password)
                .addOnCompleteListener { task ->
                    if (task.isSuccessful) {
                        Log.d("Register", "createUserWithEmail:success")
                        val user = auth.currentUser
                        // Simpan info tambahan (role & kode pasien) ke Firestore
                        saveUserRole(user!!.uid, email, role, patientCode)
                    } else {
                        Log.w("Register", "createUserWithEmail:failure", task.exception)
                        Toast.makeText(this, "Registrasi Gagal: ${task.exception?.message}", Toast.LENGTH_LONG).show()
                    }
                }
        }

        tvGoToLogin.setOnClickListener {
            finish()
        }
    }

    private fun saveUserRole(userId: String, email: String, role: String, patientCode: String) {

        val userData = mutableMapOf<String, Any>(
            "email" to email,
            "role" to role,
            "uid" to userId
        )

        if (role == "FAMILY") {
            userData["monitoringPatientId"] = patientCode
        }

        // Simpan data user ke koleksi "users"
        db.collection("users").document(userId)
            .set(userData)
            .addOnSuccessListener {
                Log.d("Register", "User role berhasil disimpan ke Firestore")
                Toast.makeText(this, "Registrasi Berhasil!", Toast.LENGTH_SHORT).show()
                finish()
            }
            .addOnFailureListener { e ->
                Log.w("Register", "Error menyimpan user role", e)
                Toast.makeText(this, "Gagal menyimpan data role.", Toast.LENGTH_SHORT).show()
            }
    }
}