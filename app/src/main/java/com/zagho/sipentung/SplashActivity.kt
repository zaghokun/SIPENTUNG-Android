package com.zagho.sipentung

import android.animation.Animator
import android.animation.ObjectAnimator
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.app.AppCompatActivity

class SplashActivity : AppCompatActivity() {

    private val FADE_IN_DURATION: Long = 800  // 0.8 detik
    private val PAUSE_DURATION: Long = 1500 // 1.5 detik
    private val FADE_OUT_DURATION: Long = 500 // 0.5 detik

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        // Hanya ambil logo
        val logoImageView = findViewById<View>(R.id.iv_splash_logo)

        // --- TAHAP 1: FADE IN (MUNCUL) ---
        val fadeInLogo = ObjectAnimator.ofFloat(logoImageView, "alpha", 0f, 1f)
        fadeInLogo.duration = FADE_IN_DURATION
        fadeInLogo.interpolator = DecelerateInterpolator()

        // --- TAHAP 2: DIAM (PAUSE) ---
        fadeInLogo.addListener(object : Animator.AnimatorListener {
            override fun onAnimationEnd(animation: Animator) {
                // Setelah FADE IN selesai, tunggu 1.5 detik
                Handler(Looper.getMainLooper()).postDelayed({
                    // --- TAHAP 3: FADE OUT (HILANG) ---
                    animateFadeOut(logoImageView)
                }, PAUSE_DURATION)
            }
            override fun onAnimationStart(animation: Animator) {}
            override fun onAnimationCancel(animation: Animator) {}
            override fun onAnimationRepeat(animation: Animator) {}
        })

        // Mulai TAHAP 1
        fadeInLogo.start()
    }

    // Fungsi untuk TAHAP 3: FADE OUT
    private fun animateFadeOut(logo: View) {
        val fadeOutLogo = ObjectAnimator.ofFloat(logo, "alpha", 1f, 0f)
        fadeOutLogo.duration = FADE_OUT_DURATION
        fadeOutLogo.interpolator = AccelerateInterpolator()

        // Tambahkan Listener: SETELAH animasi HILANG selesai...
        fadeOutLogo.addListener(object : Animator.AnimatorListener {
            override fun onAnimationStart(animation: Animator) {}
            override fun onAnimationEnd(animation: Animator) {
                // ...baru pindah ke LoginActivity
                val intent = Intent(this@SplashActivity, LoginActivity::class.java)
                startActivity(intent)
                finish()
            }
            override fun onAnimationCancel(animation: Animator) {}
            override fun onAnimationRepeat(animation: Animator) {}
        })

        // Mulai animasi Fade Out
        fadeOutLogo.start()
    }
}