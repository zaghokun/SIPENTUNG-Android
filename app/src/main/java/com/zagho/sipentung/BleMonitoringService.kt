package com.zagho.sipentung

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.LinkedList
import java.util.Queue
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

// --- Definisikan UUID ---
private const val SERVICE_UUID = "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
private const val BPM_CHARACTERISTIC_UUID = "beb5483e-36e1-4688-b7f5-ea07361b26a8"
private const val SPO2_CHARACTERISTIC_UUID = "f78EaF0a-f02a-454e-b46a-7140b0b8c388"
private const val IBI_CHARACTERISTIC_UUID = "a07c424a-b61e-4591-a494-0968039c3b10"
private const val TARGET_DEVICE_NAME = "ESP32_SPO2_Sensor"
private const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"

// --- Konfigurasi ML ---
private const val MODEL_FILE_NAME = "afib_model.tflite"
private const val SCALER_FILE_NAME = "scaler.json"
private const val ML_WINDOW_SIZE = 10

@SuppressLint("MissingPermission") // Izin dicek saat memanggil fungsi
class BleMonitoringService : Service() {

    // --- Variabel UI & Status ---
    private var currentStatus = "Terputus"
    private var currentBpm = "0"
    private var currentSpo2 = "0.0"

    // --- Variabel Bluetooth ---
    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
    }
    private val bluetoothLeScanner by lazy {
        bluetoothAdapter?.bluetoothLeScanner
    }
    private var bluetoothGatt: BluetoothGatt? = null
    private var isScanning = false
    private val scanHandler = Handler(Looper.getMainLooper())
    private val SCAN_PERIOD: Long = 10000

    // --- Variabel untuk ML ---
    private lateinit var tflite: Interpreter
    private lateinit var scalerMean: FloatArray
    private lateinit var scalerScale: FloatArray
    private val ibiWindow = mutableListOf<Float>()

    // --- Variabel Antrian Subscribe ---
    private val subscriptionQueue: Queue<BluetoothGattCharacteristic> = LinkedList()
    private var isSubscribing = false

    // --- Variabel Firebase ---
    private val db = Firebase.firestore
    private var patientId: String = "UNKNOWN_PATIENT" // Default
    private var lastAlertTime: Long = 0
    private var lastLogTime: Long = 0 // Timer untuk log statistik
    private val logInterval: Long = 300000 // 5 menit

    // --- Komponen Service ---
    private val NOTIFICATION_CHANNEL_ID = "BleMonitoringChannel"
    private val NOTIFICATION_ID = 1

    // --- Callback Scan ---
    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val deviceName = device.name ?: "Unknown"
            if (deviceName == TARGET_DEVICE_NAME) {
                Log.i(TAG, "Target device ditemukan! Menghubungkan...")
                stopScan()
                connectToDevice(device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(TAG, "Scan gagal dengan error: $errorCode")
            updateStatus("Status: Scan gagal")
            isScanning = false
        }
    }

    // --- Callback GATT ---
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    Log.i(TAG, "BERHASIL tersambung")
                    updateStatus("Status: Tersambung! Mencari data...")
                    subscriptionQueue.clear()
                    isSubscribing = false
                    bluetoothGatt?.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    Log.w(TAG, "Koneksi TERPUTUS")
                    updateStatus("Status: Terputus")
                    broadcastBpm("0")
                    broadcastSpo2("0.0")
                    ibiWindow.clear()
                    gatt.close()
                    bluetoothGatt = null
                    startBleScan()
                }
            } else {
                Log.e(TAG, "Error koneksi, status: $status")
                updateStatus("Status: Error koneksi")
                gatt.close()
                bluetoothGatt = null
                startBleScan()
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.i(TAG, "Services ditemukan. Mempersiapkan antrian subscribe...")
                updateStatus("Status: Mengantri notifikasi data...")
                val service = gatt.getService(UUID.fromString(SERVICE_UUID))
                val bpmChar = service?.getCharacteristic(UUID.fromString(BPM_CHARACTERISTIC_UUID))
                val spo2Char = service?.getCharacteristic(UUID.fromString(SPO2_CHARACTERISTIC_UUID))
                val ibiChar = service?.getCharacteristic(UUID.fromString(IBI_CHARACTERISTIC_UUID))

                if (bpmChar != null) subscriptionQueue.add(bpmChar)
                if (spo2Char != null) subscriptionQueue.add(spo2Char)
                if (ibiChar != null) subscriptionQueue.add(ibiChar)
                subscribeNextInQueue()
            } else {
                Log.e(TAG, "Service discovery gagal")
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.d(TAG, "Descriptor ${descriptor.characteristic.uuid} berhasil di-subscribe.")
            } else {
                Log.e(TAG, "Gagal subscribe untuk ${descriptor.characteristic.uuid}")
            }
            isSubscribing = false
            subscribeNextInQueue()
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            val dataString = value.toString(Charsets.UTF_8)
            when (characteristic.uuid) {
                UUID.fromString(BPM_CHARACTERISTIC_UUID) -> {
                    Log.d(TAG, "Data BPM Diterima: $dataString")
                    currentBpm = dataString
                    broadcastBpm(dataString)
                    // Cek untuk kirim log statistik
                    checkAndSendVitalsLog()
                }
                UUID.fromString(SPO2_CHARACTERISTIC_UUID) -> {
                    Log.d(TAG, "Data SpO2 Diterima: $dataString")
                    currentSpo2 = dataString
                    broadcastSpo2(dataString)
                }
                UUID.fromString(IBI_CHARACTERISTIC_UUID) -> {
                    Log.d(TAG, "Data IBI Diterima: $dataString")
                    try {
                        val newIbi = dataString.toFloat()
                        if (newIbi == 0f) {
                            ibiWindow.clear()
                            updateStatus("Status: Letakkan Jari Anda")
                        } else {
                            ibiWindow.add(newIbi)
                            if (ibiWindow.size < ML_WINDOW_SIZE) {
                                updateStatus("Status: Mengumpulkan data (${ibiWindow.size}/$ML_WINDOW_SIZE)")
                            } else {
                                runMlInference()
                                ibiWindow.removeAt(0)
                            }
                        }
                    } catch (e: NumberFormatException) {
                        Log.e(TAG, "Gagal parse IBI: $dataString")
                    }
                }
            }
        }
    }

    // --- Fungsi Lifecycle Service ---
    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service onCreate")
        try {
            initMachineLearning()
        } catch (e: Exception) {
            Log.e(TAG, "Gagal memuat model ML!", e)
        }
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "Service onStartCommand")

        patientId = intent?.getStringExtra("PATIENT_UID") ?: "UNKNOWN_PATIENT"

        if (patientId == "UNKNOWN_PATIENT") {
            Log.e(TAG, "Service dihentikan. PATIENT_UID tidak terkirim.")
            stopSelf()
            return START_NOT_STICKY
        }

        Log.i(TAG, "Service dimulai untuk pasien: $patientId")
        val notification = createNotification(currentStatus)
        startForeground(NOTIFICATION_ID, notification)
        checkPermissionsAndStartScan()
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "Service onDestroy")
        stopForeground(true)
        stopScan()
        bluetoothGatt?.disconnect()
        bluetoothGatt?.close()
        bluetoothGatt = null
        if (::tflite.isInitialized) {
            tflite.close()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // --- Fungsi Notifikasi ---
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "BLE Monitoring Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(serviceChannel)
        }
    }

    private fun createNotification(text: String): Notification {
        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle("Sipentung Monitor Aktif")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .build()
    }

    private fun updateNotification(text: String) {
        val notification = createNotification(text)
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification)
    }

    // --- Fungsi Broadcast (Mengirim data ke MainActivity) ---
    private fun updateStatus(statusText: String) {
        currentStatus = statusText
        Log.d(TAG, "Broadcasting Status: $statusText")

        val intent = Intent(ACTION_STATUS_UPDATE)
        intent.putExtra(EXTRA_STATUS_TEXT, statusText)

        if (statusText.contains("AFIB DETECTED")) {
            intent.putExtra(EXTRA_STATUS_COLOR, Color.RED)
        } else if (statusText.contains("NORMAL")) {
            intent.putExtra(EXTRA_STATUS_COLOR, Color.GREEN)
        } else if (statusText.contains("Letakkan Jari")) {
            intent.putExtra(EXTRA_STATUS_COLOR, Color.GRAY)
        } else {
            intent.putExtra(EXTRA_STATUS_COLOR, Color.TRANSPARENT)
        }
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
        updateNotification(statusText)
    }

    private fun broadcastBpm(bpm: String) {
        val intent = Intent(ACTION_BPM_UPDATE)
        intent.putExtra(EXTRA_DATA, bpm)
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
    }

    private fun broadcastSpo2(spo2: String) {
        val intent = Intent(ACTION_SPO2_UPDATE)
        intent.putExtra(EXTRA_DATA, spo2)
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
    }

    // --- SEMUA FUNGSI HELPER ---

    private fun subscribeNextInQueue() {
        if (isSubscribing) return
        val characteristic = subscriptionQueue.poll()
        if (characteristic != null) {
            isSubscribing = true
            bluetoothGatt?.let { gatt ->
                subscribeToNotifications(gatt, characteristic)
            } ?: Log.e(TAG, "Gatt null saat mencoba subscribeNextInQueue")
        } else {
            Log.i(TAG, "--- Semua notifikasi BERHASIL diaktifkan! ---")
            updateStatus("Status: Terhubung & Memonitor...")
        }
    }

    private fun subscribeToNotifications(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        gatt.setCharacteristicNotification(characteristic, true)
        val descriptor = characteristic.getDescriptor(UUID.fromString(CCCD_UUID))
        descriptor?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(it, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                it.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(it)
            }
            Log.d(TAG, "Mengirim permintaan subscribe untuk ${characteristic.uuid}")
        }
    }

    private fun checkPermissionsAndStartScan() {
        val requiredPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val allGranted = requiredPermissions.all {
            ActivityCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        if (!allGranted) {
            Log.e(TAG, "Service dihentikan karena izin tidak ada.")
            updateStatus("Status: Izin Bluetooth ditolak")
            stopSelf()
            return
        }

        if (bluetoothAdapter == null) {
            Log.e(TAG, "Bluetooth tidak tersedia")
            updateStatus("Status: Bluetooth tidak tersedia")
            stopSelf()
            return
        }

        if (bluetoothAdapter?.isEnabled == false) {
            Log.w(TAG, "Bluetooth mati. Menunggu...")
            updateStatus("Status: Harap aktifkan Bluetooth")
            return
        }

        startBleScan()
    }

    private fun startBleScan() {
        if (isScanning) return
        if (bluetoothGatt != null) return

        val scanner = bluetoothLeScanner
        if (scanner == null) {
            Log.e(TAG, "BLE Scanner tidak tersedia")
            return
        }

        isScanning = true
        updateStatus("Status: Scanning...")

        val filters: List<ScanFilter>? = null
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanner.startScan(filters, settings, scanCallback)

        scanHandler.postDelayed({
            if (isScanning) {
                stopScan()
                updateStatus("Status: Device tidak ditemukan")
                startBleScan() // Coba scan lagi
            }
        }, SCAN_PERIOD)
    }

    private fun stopScan() {
        if (!isScanning) return
        isScanning = false
        bluetoothLeScanner?.stopScan(scanCallback)
        scanHandler.removeCallbacksAndMessages(null)
    }

    private fun connectToDevice(device: BluetoothDevice) {
        ibiWindow.clear()
        updateStatus("Status: Menghubungkan ke ${device.name}")
        bluetoothGatt = device.connectGatt(this, false, gattCallback)
    }

    private fun initMachineLearning() {
        Log.d(TAG, "Memuat model TFLite...")
        val modelFileDescriptor = assets.openFd(MODEL_FILE_NAME)
        val fileInputStream = FileInputStream(modelFileDescriptor.fileDescriptor)
        val fileChannel = fileInputStream.channel
        val startOffset = modelFileDescriptor.startOffset
        val declaredLength = modelFileDescriptor.declaredLength
        val tfliteModelBuffer = fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)
        tflite = Interpreter(tfliteModelBuffer)
        Log.d(TAG, "Model TFLite berhasil dimuat.")

        Log.d(TAG, "Memuat scaler JSON...")
        val scalerJsonString = assets.open(SCALER_FILE_NAME).bufferedReader().use { it.readText() }
        val jsonObject = JSONObject(scalerJsonString)

        val meanArray = jsonObject.getJSONArray("mean")
        val scaleArray = jsonObject.getJSONArray("scale")

        scalerMean = FloatArray(meanArray.length()) { i -> meanArray.getDouble(i).toFloat() }
        scalerScale = FloatArray(scaleArray.length()) { i -> scaleArray.getDouble(i).toFloat() }

        Log.d(TAG, "Scaler Mean: ${scalerMean.joinToString()}")
        Log.d(TAG, "Scaler Scale: ${scalerScale.joinToString()}")
        Log.d(TAG, "Inisialisasi ML Selesai.")
    }

    private fun runMlInference() {
        if (!::tflite.isInitialized || ibiWindow.size != ML_WINDOW_SIZE) {
            Log.e(TAG, "ML tidak siap atau window tidak penuh.")
            return
        }

        val features = calculateFeatures(ibiWindow)
        val scaledFeatures = FloatArray(features.size)
        for (i in features.indices) {
            scaledFeatures[i] = (features[i] - scalerMean[i]) / scalerScale[i]
        }

        val inputBuffer = ByteBuffer.allocateDirect(1 * 4 * 4)
        inputBuffer.order(ByteOrder.nativeOrder())
        scaledFeatures.forEach { inputBuffer.putFloat(it) }

        val outputBuffer = ByteBuffer.allocateDirect(1 * 1 * 4)
        outputBuffer.order(ByteOrder.nativeOrder())

        try {
            tflite.run(inputBuffer, outputBuffer)
        } catch (e: Exception) {
            Log.e(TAG, "Error saat tflite.run()", e)
            return
        }

        outputBuffer.rewind()
        val probability = outputBuffer.getFloat()
        val prediction = if (probability > 0.5f) 1 else 0
        updateUiBasedOnPrediction(prediction, probability)
    }

    private fun calculateFeatures(window: List<Float>): FloatArray {
        val meanRr = window.average().toFloat()
        var sumSqDiff = 0.0f
        window.forEach { sumSqDiff += (it - meanRr) * (it - meanRr) }
        val stdRr = sqrt(sumSqDiff / window.size)

        val diffs = FloatArray(window.size - 1)
        for (i in 0 until window.size - 1) {
            diffs[i] = window[i + 1] - window[i]
        }

        var sumSqDiffRmssd = 0.0f
        diffs.forEach { sumSqDiffRmssd += it * it }
        val rmssd = sqrt(sumSqDiffRmssd / diffs.size)

        var pnn50Count = 0
        diffs.forEach { if (abs(it) > 50.0f) pnn50Count++ }
        val pnn50 = pnn50Count.toFloat() / diffs.size

        return floatArrayOf(meanRr, stdRr, rmssd, pnn50)
    }

    private fun updateUiBasedOnPrediction(prediction: Int, probability: Float) {
        val probPercent = probability * 100.0f
        if (prediction == 1) {
            val statusText = "STATUS: AFIB DETECTED! (%.1f%%)".format(probPercent)
            updateStatus(statusText)

            val currentTime = System.currentTimeMillis()
            if (currentTime - lastAlertTime > 300000) { // 5 menit
                lastAlertTime = currentTime
                sendAlertToFirebase(statusText)
            }
        } else {
            val statusText = "STATUS: NORMAL (%.1f%%)".format(100.0f - probPercent)
            updateStatus(statusText)
        }
    }

    private fun sendAlertToFirebase(alertMessage: String) {
        if (patientId == "UNKNOWN_PATIENT") {
            Log.e(TAG, "Gagal kirim ke Firebase: patientId adalah UNKNOWN")
            return
        }

        Log.i(TAG, "Mengirim peringatan ke Firebase untuk $patientId...")

        val alertData = mutableMapOf<String, Any>()
        alertData["message"] = alertMessage
        alertData["bpm"] = currentBpm.toIntOrNull() ?: 0
        alertData["spo2"] = currentSpo2.toFloatOrNull() ?: 0.0
        alertData["timestamp"] = System.currentTimeMillis()

        db.collection("patients").document(patientId)
            .collection("alerts")
            .add(alertData)
            .addOnSuccessListener {
                Log.i(TAG, "Peringatan berhasil dikirim ke Firebase!")
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Gagal mengirim peringatan ke Firebase", e)
            }
    }

    private fun checkAndSendVitalsLog() {
        val currentTime = System.currentTimeMillis()
        // Cek apakah sudah 5 menit sejak log terakhir
        if (currentTime - lastLogTime > logInterval) {
            lastLogTime = currentTime
            sendVitalsToFirebaseLog()
        }
    }

    private fun sendVitalsToFirebaseLog() {
        val bpm = currentBpm.toIntOrNull() ?: 0
        val spo2 = currentSpo2.toFloatOrNull() ?: 0.0f

        if (patientId == "UNKNOWN_PATIENT" || bpm == 0 || spo2 == 0.0f) {
            Log.w(TAG, "Skipping vitals log, data tidak valid (jari diangkat?).")
            return
        }

        Log.i(TAG, "Mengirim data vital (BPM: $bpm, SpO2: $spo2) ke log Firebase...")

        val vitalsData = mutableMapOf<String, Any>(
            "bpm" to bpm,
            "spo2" to spo2,
            "timestamp" to System.currentTimeMillis()
        )

        db.collection("patients").document(patientId)
            .collection("vitals_log")
            .add(vitalsData)
            .addOnSuccessListener {
                Log.i(TAG, "Data vital berhasil dicatat ke Firebase.")
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Gagal mencatat data vital ke Firebase", e)
            }
    }

    // Objek pendamping untuk menyimpan konstanta
    companion object {
        const val TAG = "BleMonitoringService"

        const val ACTION_STATUS_UPDATE = "com.zagho.sipentung.STATUS_UPDATE"
        const val ACTION_BPM_UPDATE = "com.zagho.sipentung.BPM_UPDATE"
        const val ACTION_SPO2_UPDATE = "com.zagho.sipentung.SPO2_UPDATE"

        const val EXTRA_STATUS_TEXT = "extra_status_text"
        const val EXTRA_STATUS_COLOR = "extra_status_color"
        const val EXTRA_DATA = "extra_data"
    }
}