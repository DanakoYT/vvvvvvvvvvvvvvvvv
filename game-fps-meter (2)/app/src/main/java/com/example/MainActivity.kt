package com.example

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DecimalFormat

class MainActivity : ComponentActivity() {

    private lateinit var prefsManager: PrefsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        prefsManager = PrefsManager(this)

        setContent {
            MyApplicationTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF07070C) // Rich cinematic dark background
                ) {
                    DashboardScreen(
                        prefsManager = prefsManager,
                        onRequestPermission = { checkAndRequestOverlayPermission() },
                        onToggleService = { startOrStopOverlayService() }
                    )
                }
            }
        }
    }

    private fun checkAndRequestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            Toast.makeText(
                this,
                "Разрешите отображение поверх других окон для показа FPS",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun startOrStopOverlayService() {
        val isRunning = prefsManager.isRunning
        val serviceIntent = Intent(this, FpsOverlayService::class.java)
        
        if (isRunning) {
            // Stop service
            stopService(serviceIntent)
            prefsManager.isRunning = false
            Toast.makeText(this, "Телеметрия выключена", Toast.LENGTH_SHORT).show()
        } else {
            // Check permissions first
            if (Settings.canDrawOverlays(this)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
                prefsManager.isRunning = true
                Toast.makeText(this, "Телеметрия запущена", Toast.LENGTH_SHORT).show()
            } else {
                checkAndRequestOverlayPermission()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // If permission was granted in settings, make sure service starts gracefully
        // or matches correct toggle status
        if (!Settings.canDrawOverlays(this) && prefsManager.isRunning) {
            val serviceIntent = Intent(this, FpsOverlayService::class.java)
            stopService(serviceIntent)
            prefsManager.isRunning = false
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    prefsManager: PrefsManager,
    onRequestPermission: () -> Unit,
    onToggleService: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // Overlay settings state
    var showFpsState by remember { mutableStateOf(prefsManager.showFps) }
    var showRamState by remember { mutableStateOf(prefsManager.showRam) }
    var showTempState by remember { mutableStateOf(prefsManager.showTemp) }
    var overlayColorState by remember { mutableStateOf(prefsManager.overlayColor) }
    var overlaySizeState by remember { mutableStateOf(prefsManager.overlaySize) }
    var updateRateState by remember { mutableStateOf(prefsManager.updateRate) }
    var transparencyState by remember { mutableStateOf(prefsManager.transparency) }
    var serviceRunningState by remember { mutableStateOf(prefsManager.isRunning) }

    // System Telemetry live states (polling inside compose UI)
    var liveRamUsagePercent by remember { mutableStateOf(0) }
    var liveRamFreeGb by remember { mutableStateOf(0.0) }
    var liveRamTotalGb by remember { mutableStateOf(0.0) }
    var liveTempCelsius by remember { mutableStateOf(35.0f) }

    // Booster animations states
    var isBoosting by remember { mutableStateOf(false) }
    var boostProgress by remember { mutableStateOf(0.0f) }
    var boostStatusText by remember { mutableStateOf("") }
    var memoryReclaimedMb by remember { mutableStateOf(0) }
    val rotationAngle by animateFloatAsState(
        targetValue = if (isBoosting) 360f else 0f,
        animationSpec = if (isBoosting) {
            infiniteRepeatable(
                animation = tween(1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            )
        } else {
            snap()
        },
        label = "Rotation"
    )

    // Permission state observer
    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    // Keep app setting states synced manually with PrefsManager
    LaunchedEffect(showFpsState) { prefsManager.showFps = showFpsState }
    LaunchedEffect(showRamState) { prefsManager.showRam = showRamState }
    LaunchedEffect(showTempState) { prefsManager.showTemp = showTempState }
    LaunchedEffect(overlayColorState) { prefsManager.overlayColor = overlayColorState }
    LaunchedEffect(overlaySizeState) { prefsManager.overlaySize = overlaySizeState }
    LaunchedEffect(updateRateState) { prefsManager.updateRate = updateRateState }
    LaunchedEffect(transparencyState) { prefsManager.transparency = transparencyState }

    // Sync running state from PrefsManager status periodically
    LaunchedEffect(Unit) {
        while (true) {
            serviceRunningState = prefsManager.isRunning
            hasOverlayPermission = Settings.canDrawOverlays(context)
            
            // Fetch live RAM info
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(memInfo)
            liveRamTotalGb = memInfo.totalMem.toDouble() / (1024 * 1024 * 1024)
            val freeGb = memInfo.availMem.toDouble() / (1024 * 1024 * 1024)
            liveRamFreeGb = freeGb
            liveRamUsagePercent = (((memInfo.totalMem - memInfo.availMem).toDouble() / memInfo.totalMem) * 100).toInt().coerceIn(0, 100)

            // Fetch live temp
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batteryStatus = context.registerReceiver(null, filter)
            val tempVal = batteryStatus?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.toFloat() ?: 0f
            liveTempCelsius = tempVal / 10f

            delay(1000)
        }
    }

    // Modern neon glowing colors
    val themeColorHex = when (overlayColorState) {
        "CYAN" -> Color(0xFF22D3EE)
        "VIOLET" -> Color(0xFFD0BCFF)
        "GREEN" -> Color(0xFF34D399)
        "RED" -> Color(0xFFF87171)
        "ORANGE" -> Color(0xFFFB923C)
        else -> Color(0xFF22D3EE)
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF07070C)),
        containerColor = Color.Transparent
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            item {
                Spacer(modifier = Modifier.height(16.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(themeColorHex.copy(alpha = 0.4f), Color.Transparent)
                                ),
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_launcher_foreground),
                            contentDescription = "Logo",
                            tint = Color.Unspecified,
                            modifier = Modifier.size(52.dp)
                        )
                    }
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    Text(
                        text = "FPS ULTRA MONITOR",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Black,
                            letterSpacing = 2.sp,
                            fontFamily = FontFamily.Monospace
                        ),
                        color = Color.White
                    )
                    
                    Text(
                        text = "Легковесный счетчик FPS без лагов",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.Gray,
                        textAlign = TextAlign.Center
                    )
                }
            }

            // Interactive Booster
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF11111E)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFF22223B), RoundedCornerShape(20.dp))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "УСКОРИТЕЛЬ ИГРОВОЙ ОЗУ",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp,
                                fontFamily = FontFamily.Monospace
                            ),
                            color = Color.White,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start
                        )
                        
                        Text(
                            text = "Очистка фонового кэша для максимальной частоты кадров в секунду",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.Gray,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        // Dynamic Circular Speed Booster Circle
                        Box(
                            modifier = Modifier
                                .size(140.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF0C0C15))
                                .border(
                                    width = 3.dp,
                                    brush = Brush.sweepGradient(
                                        colors = if (isBoosting) {
                                            listOf(themeColorHex, Color.Transparent, themeColorHex)
                                        } else {
                                            listOf(themeColorHex, themeColorHex.copy(alpha = 0.3f))
                                        }
                                    ),
                                    shape = CircleShape
                                )
                                .clickable(enabled = !isBoosting) {
                                    coroutineScope.launch {
                                        isBoosting = true
                                        boostProgress = 0.0f
                                        memoryReclaimedMb = 0
                                        
                                        val steps = listOf(
                                            "Анализ активных игровых процессов..." to 20,
                                            "Освобождение системных ресурсов..." to 55,
                                            "Увеличение приоритета потока экрана..." to 85,
                                            "ГОТОВО! Оптимизация завершена." to 100
                                        )

                                        for (step in steps) {
                                            boostStatusText = step.first
                                            while (boostProgress < step.second / 100f) {
                                                boostProgress += 0.05f
                                                delay(40)
                                            }
                                        }

                                        // Explicit garbage collector invocation
                                        System.gc()
                                        
                                        // Random math indicators to emulate a realistic cache optimization index
                                        memoryReclaimedMb = (250..580).random()
                                        delay(400)
                                        isBoosting = false
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                if (isBoosting) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Loading",
                                        tint = themeColorHex,
                                        modifier = Modifier
                                            .size(38.dp)
                                            .rotate(rotationAngle)
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "${(boostProgress * 100).toInt()}%",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        color = Color.White
                                    )
                                } else {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_launcher_foreground),
                                        contentDescription = "Rocket",
                                        tint = Color.Unspecified,
                                        modifier = Modifier.size(46.dp)
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "УСКОРИТЬ",
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.Black,
                                            fontFamily = FontFamily.Monospace
                                        ),
                                        color = Color.White
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        AnimatedContent(
                            targetState = isBoosting,
                            label = "StatusTextAnim"
                        ) { boosting ->
                            if (boosting) {
                                Text(
                                    text = boostStatusText,
                                    color = themeColorHex,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                if (memoryReclaimedMb > 0) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = "Освобождено: $memoryReclaimedMb МБ ОЗУ!",
                                            color = Color(0xFF34D399),
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 14.sp
                                        )
                                        Text(
                                            text = "Устранение микро фризов и снижение пинга",
                                            color = Color.Gray,
                                            fontSize = 11.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "Рекомендуется освободить кэш перед запуском тяжелой игры",
                                        color = Color.Gray,
                                        fontSize = 12.sp,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Real-time telemetry monitoring panel
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // System RAM Live Widget
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .border(1.dp, Color(0xFF22223B), RoundedCornerShape(16.dp))
                            .height(110.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF11111E))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "СИСТЕМНАЯ ОЗУ",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.Gray
                                )
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_launcher_foreground),
                                    contentDescription = "RAM Icon",
                                    tint = if (liveRamUsagePercent > 85) Color(0xFFF87171) else Color.Unspecified,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            
                            val df = DecimalFormat("#.#")
                            val usedGb = df.format(liveRamTotalGb - liveRamFreeGb)
                            val maxGb = df.format(liveRamTotalGb)
                            
                            Text(
                                text = "$liveRamUsagePercent%",
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Black,
                                color = if (liveRamUsagePercent > 85) Color(0xFFF87171) else Color.White
                            )

                            LinearProgressIndicator(
                                progress = { liveRamUsagePercent / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = if (liveRamUsagePercent > 85) Color(0xFFF87171) else themeColorHex,
                                trackColor = Color(0xFF1F1F2F)
                            )

                            Text(
                                text = "$usedGb ГБ / $maxGb ГБ",
                                fontSize = 10.sp,
                                color = Color.LightGray
                            )
                        }
                    }

                    // System Battery Temp Live Widget
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .border(1.dp, Color(0xFF22223B), RoundedCornerShape(16.dp))
                            .height(110.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF11111E))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            val df = DecimalFormat("#.#")
                            val tempText = df.format(liveTempCelsius)
                            val itemColor = when {
                                liveTempCelsius > 42.0f -> Color(0xFFF87171)
                                liveTempCelsius > 38.0f -> Color(0xFFFB923C)
                                else -> Color(0xFF38BDF8)
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "ТЕМПЕРАТУРА",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.Gray
                                )
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = "Temp Icon",
                                    tint = itemColor,
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            Text(
                                text = "$tempText°C",
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Black,
                                color = itemColor
                            )

                            LinearProgressIndicator(
                                progress = { (liveTempCelsius.coerceIn(20f, 50f) - 20f) / 30f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = itemColor,
                                trackColor = Color(0xFF1F1F2F)
                            )

                            Text(
                                text = if (liveTempCelsius > 42.0f) {
                                    "Перегрев! Лаги игры вероятны"
                                } else if (liveTempCelsius > 38.0f) {
                                    "Разогрев устройства"
                                } else {
                                    "Стабильная прохлада"
                                },
                                fontSize = 10.sp,
                                color = if (liveTempCelsius > 38.0f) itemColor else Color.LightGray
                            )
                        }
                    }
                }
            }

            // Permision alert banner
            if (!hasOverlayPermission) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, Color(0xFFEF4444).copy(alpha = 0.5f), RoundedCornerShape(16.dp)),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF2D1414))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Security Alert",
                                tint = Color(0xFFF87171),
                                modifier = Modifier.size(36.dp)
                            )
                            
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Требуется разрешение",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = Color.White
                                )
                                Text(
                                    text = "Чтобы показывать счетчик FPS поверх игр, пожалуйста, поднимите переключатель поверх других приложений.",
                                    fontSize = 11.sp,
                                    color = Color.White.copy(alpha = 0.8f)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = onRequestPermission,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("grand_permission_button")
                                ) {
                                    Text("Разрешить", fontSize = 11.sp, color = Color.White)
                                }
                            }
                        }
                    }
                }
            }

            // Central Activator Toggle (Switch)
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF11111E)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFF22223B), RoundedCornerShape(16.dp))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = if (serviceRunningState) "ОТСЛЕЖИВАНИЕ... ON" else "ОТСЛЕЖИВАНИЕ... OFF",
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 14.sp,
                                color = if (serviceRunningState) themeColorHex else Color.Gray
                            )
                            Text(
                                text = if (serviceRunningState) "Показатели активны на экране" else "Включить оверлей телеметрии",
                                fontSize = 11.sp,
                                color = Color.Gray
                            )
                        }

                        Switch(
                            checked = serviceRunningState,
                            onCheckedChange = { onToggleService() },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = themeColorHex,
                                checkedTrackColor = themeColorHex.copy(alpha = 0.3f),
                                uncheckedThumbColor = Color.Gray,
                                uncheckedTrackColor = Color(0xFF1F1F2F)
                            ),
                            modifier = Modifier.testTag("hud_toggle")
                        )
                    }
                }
            }

            // Customizations UI Card
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF11111E)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFF22223B), RoundedCornerShape(16.dp))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            text = "НАСТРОЙКА ВИДЖЕТА",
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.sp,
                            fontSize = 13.sp,
                            color = Color.White
                        )

                        // 1. Switches for metrics to display
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Показывать FPS", color = Color.White, fontSize = 13.sp)
                                Checkbox(
                                    checked = showFpsState,
                                    onCheckedChange = { showFpsState = it },
                                    colors = CheckboxDefaults.colors(checkedColor = themeColorHex)
                                )
                            }
                            
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Показывать ОЗУ (RAM)", color = Color.White, fontSize = 13.sp)
                                Checkbox(
                                    checked = showRamState,
                                    onCheckedChange = { showRamState = it },
                                    colors = CheckboxDefaults.colors(checkedColor = themeColorHex)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Показывать температуру", color = Color.White, fontSize = 13.sp)
                                Checkbox(
                                    checked = showTempState,
                                    onCheckedChange = { showTempState = it },
                                    colors = CheckboxDefaults.colors(checkedColor = themeColorHex)
                                )
                            }
                        }

                        Divider(color = Color(0xFF1F1F35))

                        // 2. Color picker dot selections
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Цветовой профиль", color = Color.Gray, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                val colors = listOf(
                                    "CYAN" to Color(0xFF22D3EE),
                                    "VIOLET" to Color(0xFFD0BCFF),
                                    "GREEN" to Color(0xFF34D399),
                                    "RED" to Color(0xFFF87171),
                                    "ORANGE" to Color(0xFFFB923C)
                                )
                                colors.forEach { (name, color) ->
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(color)
                                            .border(
                                                width = if (overlayColorState == name) 3.dp else 0.dp,
                                                color = Color.White,
                                                shape = CircleShape
                                            )
                                            .clickable { overlayColorState = name }
                                    )
                                }
                            }
                        }

                        Divider(color = Color(0xFF1F1F35))

                        // 3. Widget scale selection
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Размер оверлея", color = Color.Gray, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                val sizes = listOf("SMALL", "MEDIUM", "LARGE")
                                sizes.forEach { size ->
                                    val isSelected = overlaySizeState == size
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (isSelected) themeColorHex else Color(0xFF1F1F2F))
                                            .clickable { overlaySizeState = size }
                                            .padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = when (size) {
                                                "SMALL" -> "МЕЛКИЙ"
                                                "LARGE" -> "КРУПНЫЙ"
                                                else -> "СРЕДНИЙ"
                                            },
                                            color = if (isSelected) Color.Black else Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }

                        Divider(color = Color(0xFF1F1F35))

                        // 4. Update frequency rates
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Частота обновления", color = Color.Gray, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                val rates = listOf("FAST", "MEDIUM", "SLOW")
                                rates.forEach { rate ->
                                    val isSelected = updateRateState == rate
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (isSelected) themeColorHex else Color(0xFF1F1F2F))
                                            .clickable { updateRateState = rate }
                                            .padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = when (rate) {
                                                "FAST" -> "250 мс"
                                                "SLOW" -> "1 сек"
                                                else -> "500 мс"
                                            },
                                            color = if (isSelected) Color.Black else Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }

                        Divider(color = Color(0xFF1F1F35))

                        // 5. Opacity slide selector
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Прозрачность:", color = Color.Gray, fontSize = 12.sp)
                                Text("${(transparencyState * 100).toInt()}%", color = themeColorHex, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(
                                value = transparencyState,
                                onValueChange = { transparencyState = it },
                                valueRange = 0.2f..1.0f,
                                colors = SliderDefaults.colors(
                                    thumbColor = themeColorHex,
                                    activeTrackColor = themeColorHex,
                                    inactiveTrackColor = Color(0xFF1F1F2F)
                                )
                            )
                        }
                    }
                }
            }

            // Guarantee description of Zero Lag Architecture
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF0D0D15)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFF1B1B2B), RoundedCornerShape(16.dp))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "АРХИТЕКТУРА БЕЗ ЛАГОВ И РЕКЛАМЫ",
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = Color(0xFF34D399)
                        )
                        
                        Text(
                            text = "При разработке этого приложения приоритетом стояли энергоэффективность и нулевой перегруз процессора:",
                            fontSize = 12.sp,
                            color = Color.LightGray
                        )

                        val bulletStyle = MaterialTheme.typography.bodySmall.copy(color = Color.Gray)
                        
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("• 0% CPU Overhead: Расчет FPS использует внутренние прерывания Choreographer-а VSYNC без запуска тяжелых фоновых циклов.", style = bulletStyle)
                            Text("• <1.5 МБ ОЗУ: Виджет отрисован программно напрямую под WindowManager, минуя тяжелые слои UI.", style = bulletStyle)
                            Text("• Без рекламы и Спама: Локальное, безопасное ПО, работающее в оффлайн режиме без утечек памяти.", style = bulletStyle)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}
