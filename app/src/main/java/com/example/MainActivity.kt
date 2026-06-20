package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.BorderStroke
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.theme.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.sin

class MainActivity : ComponentActivity() {
    private lateinit var torchController: TorchController
    private lateinit var viewModel: TorchViewModel

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || 
                             status == BatteryManager.BATTERY_STATUS_FULL
            val percentage = if (level >= 0 && scale > 0) (level * 100 / scale) else 100
            viewModel.updateBatteryState(percentage, isCharging)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        torchController = TorchController(applicationContext)
        viewModel = TorchViewModel(torchController)

        // Listen for hardware torch changes to sync UI state
        torchController.registerCallback(object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                super.onTorchModeChanged(cameraId, enabled)
                if (cameraId == torchController.getCameraId()) {
                    viewModel.updateHardwareTorchState(enabled)
                }
            }
        })

        // Register battery receiver
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        setContent {
            MyApplicationTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                
                // Track screen-flashlight activation to adjust system screen brightness
                LaunchedEffect(uiState.screenLightOn) {
                    val attrs = window.attributes
                    attrs.screenBrightness = if (uiState.screenLightOn) 1.0f else -1.0f
                    window.attributes = attrs
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets.safeDrawing
                ) { innerPadding ->
                    TorchAppScreen(
                        uiState = uiState,
                        onMainToggle = { viewModel.toggleMainTorch() },
                        onModeSelected = { viewModel.selectMode(it) },
                        onFreqChanged = { viewModel.setStrobeFrequency(it) },
                        onMorseTextChanged = { viewModel.setMorseText(it) },
                        onMorsePresetClicked = { viewModel.useMorsePreset(it) },
                        onTransmitMorse = { viewModel.startMorseTransmission() },
                        onStopMorse = { viewModel.stopMorseTransmission() },
                        onScreenColorSelected = { viewModel.setScreenColor(it) },
                        onToggleScreenLight = { viewModel.toggleScreenLight() },
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(batteryReceiver)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        viewModel.onCleanup()
    }
}

// Global Morse Alphabet dictionary representing dots and dashes
val MorseAlphabet = mapOf(
    'A' to ".-",    'B' to "-...",  'C' to "-.-.",  'D' to "-..",   'E' to ".",
    'F' to "..-.",  'G' to "--.",   'H' to "....",  'I' to "..",    'J' to ".---",
    'K' to "-.-",   'L' to ".-..",  'M' to "--",    'N' to "-.",    'O' to "---",
    'P' to ".--.",  'Q' to "--.-",  'R' to ".-.",   'S' to "...",   'T' to "-",
    'U' to "..-",   'V' to "...-",  'W' to ".--",   'X' to "-..-",  'Y' to "-.--",
    'Z' to "--..",
    '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-", '5' to ".....",
    '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.", '0' to "-----"
)

// Active modes of the tactical torch
enum class TorchMode(val displayName: String) {
    CONTINUOUS("Normal"),
    STROBE("Strobe / SOS"),
    MORSE("Morse Code"),
    SCREEN("Screen Glow")
}

// State container for our ViewModel
data class TorchUiState(
    val mainTorchOn: Boolean = false,
    val selectedMode: TorchMode = TorchMode.CONTINUOUS,
    val strobeFrequency: Float = 5.0f,
    val morseText: String = "HELP",
    val isTransmittingMorse: Boolean = false,
    val morseCurrentIndex: Int = -1,
    val morseDisplayProgression: String = "",
    val batteryPercentage: Int = 100,
    val isCharging: Boolean = false,
    val screenColorIndex: Int = 0,
    val screenLightOn: Boolean = false,
    val hasHardwareFlash: Boolean = true
)

class TorchViewModel(private val torchController: TorchController) : ViewModel() {
    private val _uiState = MutableStateFlow(TorchUiState(hasHardwareFlash = torchController.hasHardwareFlash()))
    val uiState: StateFlow<TorchUiState> = _uiState.asStateFlow()

    private var strobeJob: Job? = null
    private var morseJob: Job? = null

    // Support screen light colors matching Material 3 colors
    val screenColors = listOf(
        Color.White,
        Color(0xFFFFF176), // Warm Yellow
        Color(0xFF4EE2C0), // Ambient Teal
        Color(0xFFF44336), // Distress Red
        Color(0xFFFF9800)  // SOS Orange
    )

    fun updateBatteryState(percentage: Int, isCharging: Boolean) {
        _uiState.value = _uiState.value.copy(
            batteryPercentage = percentage,
            isCharging = isCharging
        )
    }

    fun updateHardwareTorchState(enabled: Boolean) {
        // If system changes the torch status (e.g., from quick settings) we reflect it
        // but only update standard toggle if not in special modes like strobe/morse
        val currentState = _uiState.value
        if (currentState.selectedMode == TorchMode.CONTINUOUS) {
            _uiState.value = currentState.copy(mainTorchOn = enabled)
        }
    }

    fun toggleMainTorch() {
        val nextState = !_uiState.value.mainTorchOn
        _uiState.value = _uiState.value.copy(mainTorchOn = nextState)
        
        // Ensure any special flashing jobs are stopped
        stopStrobe()
        stopMorseTransmission()

        if (_uiState.value.selectedMode == TorchMode.CONTINUOUS) {
            torchController.setTorchActive(nextState)
        } else if (_uiState.value.selectedMode == TorchMode.STROBE && nextState) {
            startStrobe()
        }
    }

    fun selectMode(mode: TorchMode) {
        stopStrobe()
        stopMorseTransmission()
        
        // Turn off physical torch temporarily when switching modes
        torchController.setTorchActive(false)

        _uiState.value = _uiState.value.copy(
            selectedMode = mode,
            mainTorchOn = false,
            screenLightOn = false
        )
    }

    fun setStrobeFrequency(freq: Float) {
        _uiState.value = _uiState.value.copy(strobeFrequency = freq)
    }

    fun setMorseText(text: String) {
        _uiState.value = _uiState.value.copy(morseText = text.take(24)) // Limit length for clarity
    }

    fun useMorsePreset(preset: String) {
        _uiState.value = _uiState.value.copy(morseText = preset)
    }

    fun setScreenColor(index: Int) {
        _uiState.value = _uiState.value.copy(screenColorIndex = index)
    }

    fun toggleScreenLight() {
        val next = !_uiState.value.screenLightOn
        _uiState.value = _uiState.value.copy(
            screenLightOn = next,
            mainTorchOn = false
        )
        // Ensure physical torch is off when screen flashlight is active
        torchController.setTorchActive(false)
        stopStrobe()
        stopMorseTransmission()
    }

    private fun startStrobe() {
        strobeJob?.cancel()
        strobeJob = viewModelScope.launch {
            try {
                while (true) {
                    val freq = _uiState.value.strobeFrequency
                    val halfPeriodMs = (1000f / (freq * 2.0f)).toLong().coerceAtLeast(10L)
                    
                    torchController.setTorchActive(true)
                    delay(halfPeriodMs)
                    torchController.setTorchActive(false)
                    delay(halfPeriodMs)
                }
            } finally {
                torchController.setTorchActive(false)
            }
        }
    }

    private fun stopStrobe() {
        strobeJob?.cancel()
        strobeJob = null
    }

    fun startMorseTransmission() {
        stopStrobe()
        morseJob?.cancel()
        
        _uiState.value = _uiState.value.copy(mainTorchOn = true)
        val text = _uiState.value.morseText

        morseJob = viewModelScope.launch {
            val message = text.uppercase().trim()
            _uiState.value = _uiState.value.copy(
                isTransmittingMorse = true,
                morseCurrentIndex = 0,
                morseDisplayProgression = ""
            )

            val basePeriod = 200L // 200ms per dot
            try {
                for (i in message.indices) {
                    val char = message[i]
                    _uiState.value = _uiState.value.copy(morseCurrentIndex = i)

                    if (char == ' ') {
                        // Word separator is 7 units. (Letter separator is 3, so we add 4 more)
                        _uiState.value = _uiState.value.copy(
                            morseDisplayProgression = _uiState.value.morseDisplayProgression + "   "
                        )
                        delay(4 * basePeriod)
                        continue
                    }

                    val code = MorseAlphabet[char]
                    if (code == null) {
                        delay(basePeriod)
                        continue
                    }

                    // Append letters dynamically to display path in real time
                    _uiState.value = _uiState.value.copy(
                        morseDisplayProgression = _uiState.value.morseDisplayProgression + " $char[$code]"
                    )

                    for (j in code.indices) {
                        val symbol = code[j]
                        val duration = if (symbol == '.') basePeriod else 3 * basePeriod

                        torchController.setTorchActive(true)
                        delay(duration)
                        torchController.setTorchActive(false)

                        // Space between symbols of same letter: 1 unit
                        if (j < code.length - 1) {
                            delay(basePeriod)
                        }
                    }

                    // Space between letters of same word: 3 units
                    if (i < message.length - 1 && message[i + 1] != ' ') {
                        delay(3 * basePeriod)
                    }
                }
            } finally {
                _uiState.value = _uiState.value.copy(
                    isTransmittingMorse = false,
                    mainTorchOn = false,
                    morseCurrentIndex = -1
                )
                torchController.setTorchActive(false)
            }
        }
    }

    fun stopMorseTransmission() {
        morseJob?.cancel()
        morseJob = null
        _uiState.value = _uiState.value.copy(
            isTransmittingMorse = false,
            mainTorchOn = false,
            morseCurrentIndex = -1
        )
        torchController.setTorchActive(false)
    }

    fun onCleanup() {
        stopStrobe()
        stopMorseTransmission()
        torchController.setTorchActive(false)
    }
}

// Unified class controlling Camera Manager safely
class TorchController(private val context: Context) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private var cameraId: String? = null
    private var hasFlash = false

    init {
        try {
            cameraManager?.let { mgr ->
                for (id in mgr.cameraIdList) {
                    val characteristics = mgr.getCameraCharacteristics(id)
                    val flashAvailable = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) ?: false
                    if (flashAvailable) {
                        cameraId = id
                        hasFlash = true
                        break
                    }
                }
                // Fallback to primary camera if characteristics check fails
                if (cameraId == null && mgr.cameraIdList.isNotEmpty()) {
                    cameraId = mgr.cameraIdList[0]
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun getCameraId(): String? = cameraId
    fun hasHardwareFlash(): Boolean = hasFlash

    fun setTorchActive(active: Boolean) {
        val id = cameraId ?: return
        try {
            cameraManager?.setTorchMode(id, active)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun registerCallback(callback: CameraManager.TorchCallback) {
        val mainExecutor = context.mainExecutor
        try {
            cameraManager?.registerTorchCallback(mainExecutor, callback)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}

@OptIn(ExperimentalAnimationApi::class)
@Composable
fun TorchAppScreen(
    uiState: TorchUiState,
    onMainToggle: () -> Unit,
    onModeSelected: (TorchMode) -> Unit,
    onFreqChanged: (Float) -> Unit,
    onMorseTextChanged: (String) -> Unit,
    onMorsePresetClicked: (String) -> Unit,
    onTransmitMorse: () -> Unit,
    onStopMorse: () -> Unit,
    onScreenColorSelected: (Int) -> Unit,
    onToggleScreenLight: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Main Core Content Layout
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Header Stats bar
            HeaderStatsBar(uiState = uiState)

            // Animated Center Torch Glow Switch
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.weight(1.2f)
            ) {
                GlowPulsarToggle(
                    active = uiState.mainTorchOn,
                    onClick = onMainToggle,
                    activeColor = when (uiState.selectedMode) {
                        TorchMode.CONTINUOUS -> MaterialTheme.colorScheme.primary
                        TorchMode.STROBE -> MaterialTheme.colorScheme.secondary
                        TorchMode.MORSE -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.testTag("main_power_switch")
                )

                Spacer(modifier = Modifier.height(20.dp))

                // Mode and Status detail display
                Text(
                    text = if (uiState.mainTorchOn) {
                        when (uiState.selectedMode) {
                            TorchMode.CONTINUOUS -> "CONTINUOUS LIGHT ACTIVE"
                            TorchMode.STROBE -> "STROBE FLASH ACTIVE"
                            TorchMode.MORSE -> "TRANSMITTING BEAM"
                            else -> "LIGHT ACTIVE"
                        }
                    } else "POWER TERMINATED",
                    color = if (uiState.mainTorchOn) {
                        when (uiState.selectedMode) {
                            TorchMode.CONTINUOUS -> MaterialTheme.colorScheme.primary
                            TorchMode.STROBE -> MaterialTheme.colorScheme.secondary
                            TorchMode.MORSE -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.primary
                        }
                    } else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.4f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    textAlign = TextAlign.Center
                )
            }

            // Mode Selector Pill Tabs
            ModePillSelector(
                modes = TorchMode.values(),
                selectedMode = uiState.selectedMode,
                onModeSelected = onModeSelected,
                modifier = Modifier.padding(vertical = 12.dp)
            )

            // Special Interactive Panels for selected mode
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .animateContentSize(
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessLow
                        )
                    ),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp)
                ) {
                    when (uiState.selectedMode) {
                        TorchMode.CONTINUOUS -> ContinuousPanel(uiState = uiState)
                        TorchMode.STROBE -> StrobePanel(
                            uiState = uiState,
                            onFreqChanged = onFreqChanged,
                            onMainToggle = onMainToggle
                        )
                        TorchMode.MORSE -> MorsePanel(
                            uiState = uiState,
                            onMorseTextChanged = onMorseTextChanged,
                            onMorsePresetClicked = onMorsePresetClicked,
                            onTransmit = onTransmitMorse,
                            onStop = onStopMorse
                        )
                        TorchMode.SCREEN -> ScreenLightPanel(
                            uiState = uiState,
                            onColorSelected = onScreenColorSelected,
                            onToggleScreenLight = onToggleScreenLight
                        )
                    }
                }
            }
        }

        // Full Screen Glowing Overlay for Screen Light mode
        AnimatedVisibility(
            visible = uiState.selectedMode == TorchMode.SCREEN && uiState.screenLightOn,
            enter = fadeIn(animationSpec = tween(400)) + scaleIn(initialScale = 0.9f),
            exit = fadeOut(animationSpec = tween(300)) + scaleOut(targetScale = 0.9f)
        ) {
            val selectedColor = if (uiState.screenColorIndex < 5) {
                when (uiState.screenColorIndex) {
                    0 -> Color.White
                    1 -> Color(0xFFFFF59D) // Warm Soft Yellow
                    2 -> Color(0xFF80DEEA) // Ambient Teal Light
                    3 -> Color(0xFFEF5350) // Signal Red Soft
                    else -> Color(0xFFFFB74D) // SOS Orange Light
                }
            } else Color.White

            FullScreenGlowOverlay(
                color = selectedColor,
                onDismiss = onToggleScreenLight,
                modifier = Modifier.testTag("full_screen_glow_cover")
            )
        }
    }
}

@Composable
fun HeaderStatsBar(uiState: TorchUiState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // App Identity with subtle glow icon
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.FlashlightOn,
                contentDescription = "Torch Logo",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(24.dp)
                    .drawBehind {
                        drawCircle(
                            color = GlowYellow.copy(alpha = 0.3f),
                            radius = size.width,
                            style = Stroke(width = 1.dp.toPx())
                        )
                    }
            )
            Text(
                text = "TORCH",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 18.sp,
                letterSpacing = 1.5.sp,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        // Dynamic Battery Status with Plug & Caution symbols
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .background(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(12.dp)
                )
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = when {
                    uiState.isCharging -> Icons.Default.BatteryChargingFull
                    uiState.batteryPercentage <= 15 -> Icons.Default.BatteryAlert
                    else -> Icons.Default.BatteryFull
                },
                contentDescription = "Battery Status",
                tint = when {
                    uiState.isCharging -> Color(0xFF4CAF50)
                    uiState.batteryPercentage <= 15 -> Color(0xFFE53935)
                    else -> MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "${uiState.batteryPercentage}%",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
    }
}

@Composable
fun GlowPulsarToggle(
    active: Boolean,
    onClick: () -> Unit,
    activeColor: Color,
    modifier: Modifier = Modifier
) {
    // Elegant pulsing animation of the surrounding gradient rings
    val infiniteTransition = rememberInfiniteTransition()
    val pulseScale1 by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (active) 1.5f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = LinearOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        )
    )

    val pulseAlpha1 by infiniteTransition.animateFloat(
        initialValue = if (active) 0.6f else 0f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = LinearOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        )
    )

    val pulseScale2 by infiniteTransition.animateFloat(
        initialValue = 1F,
        targetValue = if (active) 2F else 1F,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        )
    )

    val pulseAlpha2 by infiniteTransition.animateFloat(
        initialValue = if (active) 0.3f else 0f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        )
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(240.dp)
    ) {
        // Pulsing Ring 2 (Outer)
        Box(
            modifier = Modifier
                .size(140.dp)
                .graphicsLayer {
                    scaleX = pulseScale2
                    scaleY = pulseScale2
                    alpha = pulseAlpha2
                }
                .background(activeColor, shape = CircleShape)
        )

        // Pulsing Ring 1 (Inner)
        Box(
            modifier = Modifier
                .size(140.dp)
                .graphicsLayer {
                    scaleX = pulseScale1
                    scaleY = pulseScale1
                    alpha = pulseAlpha1
                }
                .background(activeColor, shape = CircleShape)
        )

        // Main core button
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(140.dp)
                .shadow(
                    elevation = if (active) 24.dp else 4.dp,
                    shape = CircleShape,
                    ambientColor = activeColor,
                    spotColor = activeColor
                )
                .background(
                    brush = Brush.radialGradient(
                        colors = if (active) {
                            listOf(activeColor, activeColor.copy(alpha = 0.5f), DarkSurface)
                        } else {
                            listOf(DarkSurface, DarkSurface.copy(alpha = 0.8f), DarkBg)
                        }
                    ),
                    shape = CircleShape
                )
                .border(
                    width = 2.dp,
                    brush = Brush.linearGradient(
                        colors = if (active) {
                            listOf(activeColor, activeColor.copy(alpha = 0.3f))
                        } else {
                            listOf(Color.White.copy(alpha = 0.15f), Color.Transparent)
                        }
                    ),
                    shape = CircleShape
                )
                .clip(CircleShape)
                .clickable { onClick() }
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PowerSettingsNew,
                    contentDescription = "Toggle Power",
                    tint = if (active) DarkBg else activeColor,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (active) "ON" else "OFF",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                    color = if (active) DarkBg else activeColor.copy(alpha = 0.8f),
                    letterSpacing = 1.sp
                )
            }
        }
    }
}

@Composable
fun ModePillSelector(
    modes: Array<TorchMode>,
    selectedMode: TorchMode,
    onModeSelected: (TorchMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.4f),
                shape = RoundedCornerShape(16.dp)
            )
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                shape = RoundedCornerShape(16.dp)
            )
            .padding(4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        modes.forEach { mode ->
            val active = mode == selectedMode
            val interactionSource = remember { MutableInteractionSource() }
            
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent
                    )
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null
                    ) { onModeSelected(mode) }
                    .testTag("mode_tab_${mode.name.lowercase()}")
            ) {
                Text(
                    text = mode.displayName,
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) {
                        when (mode) {
                            TorchMode.CONTINUOUS -> MaterialTheme.colorScheme.primary
                            TorchMode.STROBE -> MaterialTheme.colorScheme.secondary
                            TorchMode.MORSE -> MaterialTheme.colorScheme.tertiary
                            TorchMode.SCREEN -> MaterialTheme.colorScheme.secondary
                        }
                    } else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    letterSpacing = 0.2.sp
                )
            }
        }
    }
}

@Composable
fun ContinuousPanel(uiState: TorchUiState) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Lightbulb,
                contentDescription = "Torch Lamp",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "CONTINUOUS FLASHLIGHT",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        Divider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))

        // Device Flash Status Indicator card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(12.dp)
                )
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Hardware Flash availability",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (uiState.hasHardwareFlash) "Hardware Module Connected" else "Flash light hardware missing",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (uiState.hasHardwareFlash) Color(0xFF4CAF50) else Color(0xFFE53935)
                )
            }
            Icon(
                imageVector = if (uiState.hasHardwareFlash) Icons.Rounded.CheckCircleOutline else Icons.Rounded.Warning,
                contentDescription = null,
                tint = if (uiState.hasHardwareFlash) Color(0xFF4CAF50) else Color(0xFFE53935),
                modifier = Modifier.size(20.dp)
            )
        }

        Text(
            text = "Perfect for standard illumination. Tap the core controller in the center to emit a robust, continuous beam using your Android device's main physical back flash.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            textAlign = TextAlign.Start,
            lineHeight = 18.sp,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
fun StrobePanel(
    uiState: TorchUiState,
    onFreqChanged: (Float) -> Unit,
    onMainToggle: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "Tuning Frequency",
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "STROBE TUNER",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            // Quick trigger button
            Surface(
                color = if (uiState.mainTorchOn) MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.background,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f)),
                modifier = Modifier
                    .clickable { onMainToggle() }
                    .testTag("strobe_trigger")
            ) {
                Text(
                    text = if (uiState.mainTorchOn) "ACTIVE" else "STROBE OUT",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        // Live interactive oscillator wave drawing based on selected frequency
        LiveOscillatorWave(
            strobeFrequency = uiState.strobeFrequency,
            isStrobeRunning = uiState.mainTorchOn,
            waveColor = MaterialTheme.colorScheme.secondary
        )

        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Frequency selector",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
                Text(
                    text = "${String.format("%.1f", uiState.strobeFrequency)} Hz (flashes per sec)",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            Slider(
                value = uiState.strobeFrequency,
                onValueChange = onFreqChanged,
                valueRange = 1f..15f,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.secondary,
                    activeTrackColor = MaterialTheme.colorScheme.secondary,
                    inactiveTrackColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("frequency_slider")
            )
        }
    }
}

@Composable
fun LiveOscillatorWave(
    strobeFrequency: Float,
    isStrobeRunning: Boolean,
    waveColor: Color
) {
    val infiniteTransition = rememberInfiniteTransition()
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        )
    )

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(55.dp)
            .background(
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.3f),
                shape = RoundedCornerShape(10.dp)
            )
            .border(
                1.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                shape = RoundedCornerShape(10.dp)
            )
    ) {
        val width = size.width
        val height = size.height
        val midY = height / 2f
        val path = Path()

        val peaks = strobeFrequency * 1.5f
        val amp = height * 0.35f * (if (isStrobeRunning) 1.0f else 0.15f)

        for (x in 0..width.toInt() step 3) {
            val ratio = x / width
            val angle = ratio * 2f * Math.PI.toFloat() * peaks - phase
            val y = midY + sin(angle.toDouble()).toFloat() * amp
            if (x == 0) {
                path.moveTo(0f, y)
            } else {
                path.lineTo(x.toFloat(), y)
            }
        }

        drawPath(
            path = path,
            color = waveColor.copy(alpha = if (isStrobeRunning) 1f else 0.4f),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

@Composable
fun MorsePanel(
    uiState: TorchUiState,
    onMorseTextChanged: (String) -> Unit,
    onMorsePresetClicked: (String) -> Unit,
    onTransmit: () -> Unit,
    onStop: () -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Sms,
                    contentDescription = "Morse Message icon",
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "MORSE TRANSMITTER",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            // Real-time transmitting active beacon light
            if (uiState.isTransmittingMorse) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(MaterialTheme.colorScheme.tertiary, shape = CircleShape)
                    )
                    Text(
                        text = "BEAMING",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.tertiary,
                        letterSpacing = 1.sp
                    )
                }
            }
        }

        // Message Input Field
        OutlinedTextField(
            value = uiState.morseText,
            onValueChange = onMorseTextChanged,
            label = { Text("Signal Message") },
            placeholder = { Text("e.g. SOS") },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.tertiary,
                unfocusedBorderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f),
                focusedLabelColor = MaterialTheme.colorScheme.tertiary
            ),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                imeAction = ImeAction.Send
            ),
            keyboardActions = KeyboardActions(
                onSend = {
                    keyboardController?.hide()
                    onTransmit()
                }
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("morse_input_field"),
            enabled = !uiState.isTransmittingMorse
        )

        // Presets chips row
        Text(
            text = "Presets:",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("SOS", "HELP", "FIND ME", "OK").forEach { preset ->
                Surface(
                    color = if (uiState.morseText == preset) {
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f)
                    } else {
                        MaterialTheme.colorScheme.background
                    },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (uiState.morseText == preset) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
                        }
                    ),
                    modifier = Modifier
                        .clickable(enabled = !uiState.isTransmittingMorse) {
                            onMorsePresetClicked(preset)
                        }
                ) {
                    Text(
                        text = preset,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (uiState.morseText == preset) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Live text progression output
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(8.dp)
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = if (uiState.isTransmittingMorse) {
                    uiState.morseDisplayProgression
                } else "Transmission line idle.",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (uiState.isTransmittingMorse) {
                    MaterialTheme.colorScheme.tertiary
                } else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
            )
        }

        // Transmit Play/Stop Button
        Button(
            onClick = {
                keyboardController?.hide()
                if (uiState.isTransmittingMorse) onStop() else onTransmit()
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = if (uiState.isTransmittingMorse) {
                    MaterialTheme.colorScheme.error
                } else MaterialTheme.colorScheme.tertiary,
                contentColor = if (uiState.isTransmittingMorse) {
                    Color.White
                } else DarkBg
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .testTag("morse_transmission_button")
        ) {
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (uiState.isTransmittingMorse) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (uiState.isTransmittingMorse) "HALT SIGNAL" else "TRANSMIT BEAM",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 11.sp,
                    letterSpacing = 1.sp
                )
            }
        }
    }
}

@Composable
fun ScreenLightPanel(
    uiState: TorchUiState,
    onColorSelected: (Int) -> Unit,
    onToggleScreenLight: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Light,
                contentDescription = "Screen Light",
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "SCREEN FLASHLIGHT",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        Divider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))

        Text(
            text = "Select a glow tone to light up your screen. Tap 'ACTIVATE GLOW' to illuminate the full panel.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            lineHeight = 16.sp
        )

        // Palette selector row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val colorsList = listOf(
                Color.White,
                Color(0xFFFFF176), // Warm Gold
                Color(0xFF4EE2C0), // Ambient Teal
                Color(0xFFF44336), // Distress Red
                Color(0xFFFF9800)  // SOS Orange
            )

            colorsList.forEachIndexed { index, color ->
                val selected = index == uiState.screenColorIndex
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(color)
                        .border(
                            width = if (selected) 3.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.secondary else Color.White.copy(
                                alpha = 0.3f
                            ),
                            shape = CircleShape
                        )
                        .clickable { onColorSelected(index) }
                        .testTag("color_sphere_$index")
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Toggle Screen overlay button
        Button(
            onClick = onToggleScreenLight,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = DarkBg
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .testTag("screen_glow_button")
        ) {
            Text(
                text = "ACTIVATE GLOW",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 11.sp,
                letterSpacing = 1.sp
            )
        }
    }
}

@Composable
fun FullScreenGlowOverlay(
    color: Color,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    // A fullscreen box displaying the dynamic screen light color
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(color)
            .clickable(
                onClick = onDismiss,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ),
        contentAlignment = Alignment.Center
    ) {
        val contrastTextColor = if (color == Color.White || color == Color(0xFFFFF59D)) Color.Black else Color.White

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(32.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Lightbulb,
                contentDescription = null,
                tint = contrastTextColor.copy(alpha = 0.8f),
                modifier = Modifier.size(54.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "SCREEN LIGHT ACTIVE",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.sp,
                color = contrastTextColor,
                letterSpacing = 1.5.sp,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Tap anywhere on screen to return",
                fontSize = 12.sp,
                color = contrastTextColor.copy(alpha = 0.6f),
                textAlign = TextAlign.Center
            )
        }
    }
}
