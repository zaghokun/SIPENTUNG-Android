#include <Wire.h>
#include "MAX30105.h"
#include "heartRate.h" 
#include <BLEDevice.h>
#include <BLEUtils.h>
#include <BLEServer.h>
#include <BLE2902.h>

MAX30105 particleSensor;

// --- (Konfigurasi Sensor, Variabel Global... semua sama) ---
const long IR_THRESHOLD = 50000;
const int BPM_MIN = 40;
const int BPM_MAX = 200;
const int BUFFER_SIZE = 400; 
long irBuffer[BUFFER_SIZE];
long redBuffer[BUFFER_SIZE];
int bufferIndex = 0;
bool bufferFull = false;
long irDC = 0, redDC = 0, irAC = 0, redAC = 0;
float ratioRMS = 0;
bool calibrated = false;
float irBaseline = 0;
const float BASELINE_ALPHA = 0.98; 
unsigned long lastBeat = 0;
float beatsPerMinute = 0;
int beatAvg = 0;
const byte AVG_SIZE = 4;
byte rates[AVG_SIZE];
byte rateSpot = 0;
float spO2 = 0;
float spO2Avg = 0;
const byte SPO2_AVG_SIZE = 8;
float spO2Values[SPO2_AVG_SIZE];
byte spO2Spot = 0;
float SPO2_COEFF_A = 110.0;
float SPO2_COEFF_B = 25.0;

// --- BARU: Timer untuk Heartbeat Ping ---
unsigned long lastPing = 0;

// --- (Konfigurasi BLE & Callbacks... semua sama) ---
#define SERVICE_UUID              "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
#define BPM_CHARACTERISTIC_UUID   "beb5483e-36e1-4688-b7f5-ea07361b26a8"
#define SPO2_CHARACTERISTIC_UUID  "f78EaF0a-f02a-454e-b46a-7140b0b8c388"
#define IBI_CHARACTERISTIC_UUID   "a07c424a-b61e-4591-a494-0968039c3b10"
BLECharacteristic *pBpmCharacteristic;
BLECharacteristic *pSpo2Characteristic;
BLECharacteristic *pIbiCharacteristic; 
bool deviceConnected = false;

class MyServerCallbacks: public BLEServerCallbacks {
  void onConnect(BLEServer* pServer) {
    deviceConnected = true;
    Serial.println("✅ HP Terhubung!");
  }
  void onDisconnect(BLEServer* pServer) {
    deviceConnected = false;
    Serial.println("❌ HP Terputus, memulai ulang advertising...");
    pServer->getAdvertising()->start(); 
  }
};
void setupBLE() {
  Serial.println("Menginisiasi BLE Server...");
  BLEDevice::init("ESP32_SPO2_Sensor"); 
  BLEServer *pServer = BLEDevice::createServer();
  pServer->setCallbacks(new MyServerCallbacks()); 
  BLEService *pService = pServer->createService(SERVICE_UUID);
  pBpmCharacteristic = pService->createCharacteristic(BPM_CHARACTERISTIC_UUID, BLECharacteristic::PROPERTY_NOTIFY);
  pBpmCharacteristic->addDescriptor(new BLE2902());
  pSpo2Characteristic = pService->createCharacteristic(SPO2_CHARACTERISTIC_UUID, BLECharacteristic::PROPERTY_NOTIFY);
  pSpo2Characteristic->addDescriptor(new BLE2902());
  pIbiCharacteristic = pService->createCharacteristic(IBI_CHARACTERISTIC_UUID, BLECharacteristic::PROPERTY_NOTIFY);
  pIbiCharacteristic->addDescriptor(new BLE2902());
  pService->start();
  BLEAdvertising *pAdvertising = pServer->getAdvertising();
  pAdvertising->addServiceUUID(SERVICE_UUID);
  pAdvertising->start();
  Serial.println("✅ BLE Siap. Tunggu koneksi dari HP...");
}

// --- (Fungsi setup()... sama) ---
void setup() {
  Serial.begin(115200);
  Serial.println("\n=== Heart Rate & SpO2 Monitor - (v3: Heartbeat Ping) ===");
  if (!particleSensor.begin(Wire, I2C_SPEED_FAST)) { /*...*/ while (1); }
  Serial.println("✅ Sensor OK!\n");
  byte ledBrightness = 0x3F; byte sampleAverage = 1; byte ledMode = 2;
  byte sampleRate = 100; int pulseWidth = 411; int adcRange = 16384;
  particleSensor.setup(ledBrightness, sampleAverage, ledMode, 
                       sampleRate, pulseWidth, adcRange);
  particleSensor.setPulseAmplitudeRed(0x3F);
  particleSensor.setPulseAmplitudeIR(0x3F);
  particleSensor.setPulseAmplitudeGreen(0);
  for (byte i = 0; i < AVG_SIZE; i++) rates[i] = 0;
  for (byte i = 0; i < SPO2_AVG_SIZE; i++) spO2Values[i] = 0;
  setupBLE();
  Serial.println("📋 Letakkan jari...");
}


// --- PERUBAHAN DI FUNGSI LOOP() ---
void loop() {
  long irValue = particleSensor.getIR();
  long redValue = particleSensor.getRed();

  // --- BLOK JIKA JARI DIANGKAT ---
  if (irValue < IR_THRESHOLD) {
    // Reset variabel sekali saja saat jari baru diangkat
    if (calibrated) { 
        Serial.println("⚠️  Jari diangkat, sensor di-reset.");
        beatAvg = 0; spO2Avg = 0; bufferIndex = 0;
        bufferFull = false; irBaseline = 0; irDC = 0; 
        redDC = 0; irAC = 0; redAC = 0; lastBeat = 0;
        calibrated = false;
        for (byte i = 0; i < AVG_SIZE; i++) rates[i] = 0;
        for (byte i = 0; i < SPO2_AVG_SIZE; i++) spO2Values[i] = 0;
    }

    // --- PERBAIKAN: HEARTBEAT PING ---
    // Kirim "ping" (data "0") setiap 2 detik agar koneksi BLE tidak timeout
    if (deviceConnected && (millis() - lastPing > 2000)) {
        lastPing = millis();
        
        // Kirim "0" untuk menandakan jari diangkat
        pIbiCharacteristic->setValue("0");
        pIbiCharacteristic->notify();
        pBpmCharacteristic->setValue("0");
        pBpmCharacteristic->notify();
        pSpo2Characteristic->setValue("0.0");
        pSpo2Characteristic->notify();
        
        Serial.println("-> Ping (Jari Diangkat) dikirim ke HP.");
    }
    // --- AKHIR PERBAIKAN ---

    delay(10); // Cek cepat
    return; // Kembali ke awal loop
  }

  // --- BLOK JIKA JARI TERDETEKSI ---
  
  // Jari terdeteksi, reset timer ping agar tidak mengirim ping "0"
  lastPing = millis(); 
  
  // ... (Sisa kode Anda SAMA PERSIS seperti sebelumnya) ...
  
  // (Dynamic Baseline)
  if (irBaseline == 0) irBaseline = irValue;
  else irBaseline = (BASELINE_ALPHA * irBaseline) + ((1.0 - BASELINE_ALPHA) * irValue);

  // (Deteksi Detak & Kirim IBI)
  if (checkForBeat(irValue)) {
    unsigned long delta = millis() - lastBeat;
    lastBeat = millis();
    beatsPerMinute = 60.0 / (delta / 1000.0);
    
    if (beatsPerMinute >= BPM_MIN && beatsPerMinute <= BPM_MAX) {
      // (Kalkulasi beatAvg)
      rates[rateSpot++] = (byte)beatsPerMinute;
      rateSpot %= AVG_SIZE;
      int sum = 0, count = 0;
      for (byte i = 0; i < AVG_SIZE; i++) { if (rates[i] > 0) { sum += rates[i]; count++; } }
      beatAvg = (count > 0) ? sum / count : 0;
      
      Serial.print("💓 BEAT! BPM (Rata2): "); Serial.print(beatAvg);
      Serial.print(" | IBI (Mentah): "); Serial.println(delta);
      
      if (deviceConnected) {
        String bpmString = String(beatAvg); 
        pBpmCharacteristic->setValue(bpmString);
        pBpmCharacteristic->notify();
        
        String ibiString = String(delta);
        pIbiCharacteristic->setValue(ibiString);
        pIbiCharacteristic->notify();
        Serial.println("  -> Notifikasi IBI & BPM dikirim.");
      }
    }
  }

  // (Kalkulasi SpO2)
  irBuffer[bufferIndex] = irValue;
  redBuffer[bufferIndex] = redValue;
  bufferIndex++;

  if (bufferIndex >= BUFFER_SIZE) {
    bufferIndex = 0; bufferFull = true;
    long minIR = irBuffer[0], maxIR = irBuffer[0], sumIR = 0;
    long minRed = redBuffer[0], maxRed = redBuffer[0], sumRed = 0;
    for (int i = 0; i < BUFFER_SIZE; i++) {
      if (irBuffer[i] < minIR) minIR = irBuffer[i]; if (irBuffer[i] > maxIR) maxIR = irBuffer[i]; sumIR += irBuffer[i];
      if (redBuffer[i] < minRed) minRed = redBuffer[i]; if (redBuffer[i] > maxRed) maxRed = redBuffer[i]; sumRed += redBuffer[i];
    }
    irDC = sumIR / BUFFER_SIZE; redDC = sumRed / BUFFER_SIZE;
    irAC = maxIR - minIR; redAC = maxRed - minRed;
    if (irDC > 0 && redDC > 0 && irAC > 0 && redAC > 0) {
      float ratioRedAC_DC = (float)redAC / (float)redDC; float ratioIrAC_DC = (float)irAC / (float)irDC;
      if (ratioIrAC_DC > 0) {
        ratioRMS = ratioRedAC_DC / ratioIrAC_DC;
        spO2 = SPO2_COEFF_A - (SPO2_COEFF_B * ratioRMS);
        if (spO2 > 100) spO2 = 100; if (spO2 < 70) spO2 = 70;
        spO2Values[spO2Spot++] = spO2; spO2Spot %= SPO2_AVG_SIZE;
        float sum = 0; int count = 0;
        for (byte i = 0; i < SPO2_AVG_SIZE; i++) { if (spO2Values[i] > 0) { sum += spO2Values[i]; count++; } }
        spO2Avg = (count > 0) ? sum / count : 0;
        calibrated = true;
        Serial.print("\n📊 KALIBRASI SpO2! SpO2: "); Serial.println(spO2Avg, 1);
        
        if (deviceConnected) {
          String spo2String = String(spO2Avg, 1); 
          pSpo2Characteristic->setValue(spo2String);
          pSpo2Characteristic->notify();
          Serial.println("  -> Notifikasi SpO2 dikirim.");
        }
      }
    }
    Serial.print("IR  -> DC: "); Serial.print(irDC); Serial.print(" | AC: "); Serial.println(irAC);
    Serial.print("RED -> DC: "); Serial.print(redDC); Serial.print(" | AC: "); Serial.println(redAC);
    Serial.print("Ratio R: "); Serial.println(ratioRMS, 4);
  }
  
  static int displayCounter = 0;
  displayCounter++;
  if (displayCounter >= 100 && bufferFull) { /* ... (sisanya sama) ... */ }
  
  delay(2); 
}