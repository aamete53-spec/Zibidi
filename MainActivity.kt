package com.jarvis.assistant

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val wakeEngine = WakeWordEngine(this)

        setContent {
            MaterialTheme {
                JarvisScreen(wakeEngine)
            }
        }
    }

    @Composable
    private fun JarvisScreen(wakeEngine: WakeWordEngine) {
        val prefs = remember { getSharedPreferences("jarvis_prefs", MODE_PRIVATE) }
        var apiKey by remember { mutableStateOf(prefs.getString("api_key", "") ?: "") }
        var threshold by remember { mutableStateOf(prefs.getFloat("threshold", 1.85f)) }
        var sampleCount by remember { mutableStateOf(wakeEngine.templateCount()) }
        var serviceActive by remember { mutableStateOf(JarvisForegroundService.isRunning) }
        var recording by remember { mutableStateOf(false) }
        val logs = remember { mutableStateListOf<String>() }
        val scope = rememberCoroutineScope()

        DisposableEffect(Unit) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val msg = intent?.getStringExtra(JarvisForegroundService.EXTRA_MSG) ?: return
                    logs.add(0, msg)
                }
            }
            ContextCompat.registerReceiver(
                this@MainActivity,
                receiver,
                IntentFilter(JarvisForegroundService.ACTION_LOG),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            onDispose { unregisterReceiver(receiver) }
        }

        val permLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Jarvis Kişisel Asistan", style = MaterialTheme.typography.headlineSmall)

            OutlinedTextField(
                value = apiKey,
                onValueChange = {
                    apiKey = it
                    prefs.edit().putString("api_key", it.trim()).apply()
                },
                label = { Text("Gemini API Anahtarı") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val perms = mutableListOf(
                        Manifest.permission.RECORD_AUDIO,
                        Manifest.permission.READ_CONTACTS,
                        Manifest.permission.READ_CALENDAR,
                        Manifest.permission.CALL_PHONE
                    )
                    if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
                    permLauncher.launch(perms.toTypedArray())
                }) {
                    Text("İzinleri Ver")
                }

                OutlinedButton(onClick = {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }) {
                    Text("Bildirim İzni")
                }

                OutlinedButton(onClick = {
                    val pm = getSystemService(POWER_SERVICE) as PowerManager
                    if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                        startActivity(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                                .setData(Uri.parse("package:$packageName"))
                        )
                    }
                }) {
                    Text("Pil İzni")
                }
            }

            Divider()

            Text("Özel Sesli Uyandırma (Kayıtlı örnek: $sampleCount / 3)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !recording,
                    onClick = {
                        recording = true
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                wakeEngine.recordSampleAndSave()
                            }
                            sampleCount = wakeEngine.templateCount()
                            logs.add(0, if (ok) "Ses örneği kaydedildi ($sampleCount)." else "Ses çok kısa veya sessiz.")
                            recording = false
                        }
                    }
                ) {
                    Text(if (recording) "Konuş (1.6 sn)..." else "Sesini Kaydet")
                }

                OutlinedButton(onClick = {
                    wakeEngine.clearTemplates()
                    sampleCount = 0
                    logs.add(0, "Ses kayıtları temizlendi.")
                }) {
                    Text("Sıfırla")
                }
            }

            Text("Algılama Hassasiyeti: ${String.format("%.2f", threshold)}")
            Slider(
                value = threshold,
                onValueChange = {
                    threshold = it
                    prefs.edit().putFloat("threshold", it).apply()
                },
                valueRange = 1.2f..2.6f
            )

            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val intent = Intent(this@MainActivity, JarvisForegroundService::class.java)
                    if (serviceActive) {
                        stopService(intent)
                        serviceActive = false
                    } else {
                        ContextCompat.startForegroundService(this@MainActivity, intent)
                        serviceActive = true
                    }
                }
            ) {
                Text(if (serviceActive) "Jarvis Servisini Durdur" else "Jarvis'i Başlat (Arka Plan)")
            }

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(logs) { item ->
                    Text(item, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
                }
            }
        }
    }
}
