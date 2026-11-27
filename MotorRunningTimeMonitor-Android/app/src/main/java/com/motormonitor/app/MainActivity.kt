package com.motormonitor.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Recover active service if app was swiped or device restarted
        val store = TimerStateStore(this)
        val initial = store.load()
        if (initial.status == TimerStatus.RUNNING || initial.status == TimerStatus.COMPLETED) {
            ContextCompat.startForegroundService(
                this,
                Intent(this, MotorTimerService::class.java)
            )
        }

        setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF4F5F7)) {
                    MotorMonitorScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MotorMonitorScreen() {
    val context = LocalContext.current
    val store = remember { TimerStateStore(context) }

    var state by remember { mutableStateOf(store.load()) }
    var displayRemainingMs by remember { mutableStateOf(state.computeRemainingMs()) }
    var showCustomInputs by remember { mutableStateOf(false) }
    var customHoursText by remember { mutableStateOf("0") }
    var customMinutesText by remember { mutableStateOf("45") }

    // Request POST_NOTIFICATIONS permission on Android 13+ (API 33+)
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        while (true) {
            val latest = store.load()
            state = latest
            displayRemainingMs = latest.computeRemainingMs()
            delay(250L)
        }
    }

    fun sendServiceAction(action: String, durationMs: Long = 0L, label: String = "") {
        val intent = Intent(context, MotorTimerService::class.java).apply {
            this.action = action
            if (durationMs > 0L) putExtra(MotorTimerService.EXTRA_DURATION_MS, durationMs)
            if (label.isNotEmpty()) putExtra(MotorTimerService.EXTRA_LABEL, label)
        }
        if (action == MotorTimerService.ACTION_START || action == MotorTimerService.ACTION_RESUME) {
            ContextCompat.startForegroundService(context, intent)
        } else {
            context.startService(intent)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Motor Running Time Monitor",
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White)
            )
        },
        containerColor = Color(0xFFF4F5F7)
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Countdown Status Card
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Selected duration", fontSize = 12.sp, color = Color(0xFF64748B))
                            Text(state.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Motor status", fontSize = 12.sp, color = Color(0xFF64748B))
                            val statusText = when (state.status) {
                                TimerStatus.RUNNING -> "Running"
                                TimerStatus.PAUSED -> "Paused"
                                TimerStatus.COMPLETED -> "Completed"
                                TimerStatus.STOPPED -> "Stopped"
                            }
                            val statusColor = when (state.status) {
                                TimerStatus.RUNNING -> Color(0xFF047857)
                                TimerStatus.PAUSED -> Color(0xFFB45309)
                                TimerStatus.COMPLETED -> Color(0xFFDC2626)
                                TimerStatus.STOPPED -> Color(0xFF475569)
                            }
                            Text(
                                text = statusText,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = statusColor
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    Text("Remaining Time", fontSize = 13.sp, color = Color(0xFF64748B))
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = formatDigital(displayRemainingMs),
                        fontSize = 52.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF0F172A)
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    // Start, Pause, Resume, Stop Control Deck
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                sendServiceAction(
                                    MotorTimerService.ACTION_START,
                                    state.selectedDurationMs,
                                    state.label
                                )
                            },
                            enabled = state.status == TimerStatus.STOPPED || state.status == TimerStatus.COMPLETED,
                            modifier = Modifier.weight(1f).height(48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669))
                        ) { Text("Start") }

                        Button(
                            onClick = { sendServiceAction(MotorTimerService.ACTION_PAUSE) },
                            enabled = state.status == TimerStatus.RUNNING,
                            modifier = Modifier.weight(1f).height(48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B))
                        ) { Text("Pause", color = Color.Black) }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { sendServiceAction(MotorTimerService.ACTION_RESUME) },
                            enabled = state.status == TimerStatus.PAUSED,
                            modifier = Modifier.weight(1f).height(48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669))
                        ) { Text("Resume") }

                        Button(
                            onClick = { sendServiceAction(MotorTimerService.ACTION_STOP) },
                            enabled = state.status != TimerStatus.STOPPED,
                            modifier = Modifier.weight(1f).height(48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                        ) { Text("Stop") }
                    }
                }
            }

            // Four Home Screen Timer Options
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Timer Options", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = {
                                showCustomInputs = false
                                sendServiceAction(MotorTimerService.ACTION_START, 10 * 60_000L, "10 Minutes")
                            },
                            modifier = Modifier.weight(1f).height(60.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("10 Minutes", fontWeight = FontWeight.SemiBold) }

                        OutlinedButton(
                            onClick = {
                                showCustomInputs = false
                                sendServiceAction(MotorTimerService.ACTION_START, 20 * 60_000L, "20 Minutes")
                            },
                            modifier = Modifier.weight(1f).height(60.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("20 Minutes", fontWeight = FontWeight.SemiBold) }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = {
                                showCustomInputs = false
                                sendServiceAction(MotorTimerService.ACTION_START, 30 * 60_000L, "30 Minutes")
                            },
                            modifier = Modifier.weight(1f).height(60.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("30 Minutes", fontWeight = FontWeight.SemiBold) }

                        OutlinedButton(
                            onClick = { showCustomInputs = true },
                            modifier = Modifier.weight(1f).height(60.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Custom Time", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }

            // Custom Time Panel (Hours & Minutes + Start Button)
            if (showCustomInputs || state.label.contains("Hour") || showCustomInputs.not()) {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Custom Time", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(
                                value = customHoursText,
                                onValueChange = { customHoursText = it.filter { ch -> ch.isDigit() }.take(2) },
                                label = { Text("Hours") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = customMinutesText,
                                onValueChange = { customMinutesText = it.filter { ch -> ch.isDigit() }.take(2) },
                                label = { Text("Minutes") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Button(
                            onClick = {
                                val h = (customHoursText.toIntOrNull() ?: 0).coerceIn(0, 23)
                                val m = (customMinutesText.toIntOrNull() ?: 0).coerceIn(0, 59)
                                val totalMs = (h * 60L + m) * 60_000L
                                if (totalMs > 0L) {
                                    val customLabel = if (h > 0) "${h}h ${m}m" else "${m} Minutes"
                                    sendServiceAction(MotorTimerService.ACTION_START, totalMs, customLabel)
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F172A))
                        ) {
                            Text("Start", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }

    // Completion Message Dialog
    if (state.status == TimerStatus.COMPLETED) {
        AlertDialog(
            onDismissRequest = { },
            title = {
                Text(
                    text = "Motor Running Time Completed",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text("Your ${state.label} motor running countdown has reached zero.")
            },
            confirmButton = {
                Button(
                    onClick = { sendServiceAction(MotorTimerService.ACTION_DISMISS_ALARM) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                ) {
                    Text("Stop Alarm")
                }
            }
        )
    }
}

fun formatDigital(ms: Long): String {
    val totalSec = ((ms.coerceAtLeast(0L) + 999L) / 1000L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) String.format("%02d:%02d:%02d", h, m, s)
    else String.format("%02d:%02d", m, s)
}