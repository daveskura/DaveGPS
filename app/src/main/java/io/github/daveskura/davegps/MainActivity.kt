package io.github.daveskura.davegps

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.addCallback
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val askLocation =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { Gps.update() }

    // Recording works even if the notification is refused, so the answer does not matter.
    private val askNotification =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { TrailService.start(this) }

    private var askedBefore = false

    private val device = Device(
        askPermission = ::requestLocation,
        openLocationSettings = { open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
        startRecording = {
            if (Gps.hasPermission) {
                if (Build.VERSION.SDK_INT >= 33) askNotification.launch(Manifest.permission.POST_NOTIFICATIONS)
                else TrailService.start(this)
            }
        },
        stopRecording = { TrailService.stop(this) },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.light(clear, clear), SystemBarStyle.light(clear, clear))
        Gps.init(this)
        onBackPressedDispatcher.addCallback(this) {
            if (!device.closePopup()) moveTaskToBack(true)
        }
        setContent { MaterialTheme { Handheld(device) } }
        if (savedInstanceState == null && !Gps.hasPermission) requestLocation()
        // Reopening from the recent apps list repeats the old intent, which has been dealt with.
        val reopened = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !reopened) openLink(intent)
        // Once a second: moves the clock on and notices when the signal has gone.
        lifecycleScope.launch {
            while (true) {
                delay(1000)
                Gps.changed()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    private fun openLink(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) intent.dataString?.let(device::linkOpened)
    }

    override fun onStart() {
        super.onStart()
        Gps.setScreenOn(true)
    }

    override fun onResume() {
        super.onResume()
        Gps.update() // permission may have been changed in Settings
    }

    override fun onStop() {
        Gps.setScreenOn(false)
        super.onStop()
    }

    private fun requestLocation() {
        // After two refusals Android stops showing its question, so go to the settings page instead.
        if (askedBefore && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } else {
            askedBefore = true
            askLocation.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    @Composable
    private fun Handheld(device: Device) {
        val keepOn = Gps.version.let { Gps.keepScreenOn }
        LaunchedEffect(keepOn) {
            val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            if (keepOn) window.addFlags(flag) else window.clearFlags(flag)
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFFF7C928), Color(0xFFE0A80F))))
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.fillMaxHeight().widthIn(max = 520.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("DAVE GPS", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Black, letterSpacing = 4.sp)
                Screen(device, Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp))
                Keys(device)
            }
        }
        device.renaming?.let { RenameDialog(it) { device.renaming = null } }
        if (device.enteringPosition) PositionDialog(device)
    }

    @Composable
    private fun Screen(device: Device, modifier: Modifier) {
        BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
            val density = LocalDensity.current
            val bezel = 8.dp
            // Whole-number magnification keeps every LCD pixel the same size.
            val cell = with(density) {
                minOf(
                    ((maxWidth - bezel * 2).toPx() / Lcd.W).toInt(),
                    ((maxHeight - bezel * 2).toPx() / Lcd.H).toInt(),
                ).coerceAtLeast(1)
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(Ink)
                    .padding(bezel)
            ) {
                Canvas(with(density) { Modifier.size((cell * Lcd.W).toDp(), (cell * Lcd.H).toDp()) }) {
                    Gps.version // redraw whenever the receiver has news
                    val lcd = Lcd()
                    drawScreen(lcd, device)
                    val palette = if (device.light) LIT else UNLIT
                    val colors = IntArray(lcd.pixels.size) { palette[lcd.pixels[it].toInt()] }
                    val image = Bitmap.createBitmap(colors, Lcd.W, Lcd.H, Bitmap.Config.ARGB_8888).asImageBitmap()
                    drawImage(
                        image,
                        dstSize = IntSize(cell * Lcd.W, cell * Lcd.H),
                        filterQuality = FilterQuality.None,
                    )
                    // The faint gaps between the cells of a real LCD.
                    val gap = Color(palette[0]).copy(alpha = 0.35f)
                    if (cell >= 4) {
                        for (x in 1 until Lcd.W) {
                            drawLine(gap, Offset(x * cell.toFloat(), 0f), Offset(x * cell.toFloat(), size.height), 1f)
                        }
                        for (y in 1 until Lcd.H) {
                            drawLine(gap, Offset(0f, y * cell.toFloat()), Offset(size.width, y * cell.toFloat()), 1f)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Keys(device: Device) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in listOf(
                listOf(Key.LIGHT to "LIGHT", Key.UP to "▲", Key.PAGE to "PAGE"),
                listOf(Key.MARK to "MARK", Key.DOWN to "▼", Key.ENTER to "ENTER"),
            )) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for ((key, label) in row) {
                        RubberKey(label, key.name, Modifier.weight(1f)) { device.press(key) }
                    }
                }
            }
        }
    }

    @Composable
    private fun RubberKey(label: String, spoken: String, modifier: Modifier, onPress: () -> Unit) {
        val view = LocalView.current
        val touches = remember { MutableInteractionSource() }
        val pressed by touches.collectIsPressedAsState()
        val shape = RoundedCornerShape(22.dp)
        Box(
            modifier
                .graphicsLayer {
                    val s = if (pressed) 0.95f else 1f
                    scaleX = s
                    scaleY = s
                }
                .clip(shape)
                .background(
                    Brush.verticalGradient(
                        if (pressed) listOf(Color(0xFF1B1D1C), Color(0xFF2A2D2B))
                        else listOf(Color(0xFF4A4E4B), Color(0xFF242725))
                    )
                )
                .border(2.dp, Color(0xFF151716), shape)
                .clickable(touches, null, onClickLabel = spoken, role = Role.Button) {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onPress()
                }
                .padding(vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = Color(0xFFF2F0E4), fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }

    @Composable
    private fun RenameDialog(place: Place, onDone: () -> Unit) {
        val field = rememberTextFieldState()
        val name = field.text.toString()
        AlertDialog(
            onDismissRequest = onDone,
            properties = DialogProperties(dismissOnClickOutside = false), // a stray tap would lose the typing
            title = { Text("Name for ${place.name}") },
            text = {
                OutlinedTextField(
                    field,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    inputTransformation = InputTransformation.maxLength(10),
                    keyboardOptions = PlainKeyboard,
                    supportingText = { Text("Up to 10 letters") },
                )
            },
            confirmButton = {
                TextButton({ Gps.rename(place, name); onDone() }, enabled = Gps.cleanName(name).isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onDone) { Text("Cancel") } },
        )
    }

    @Composable
    private fun PositionDialog(device: Device) {
        val position = rememberTextFieldState()
        val name = rememberTextFieldState()
        val typed = position.text.toString()
        val found = parsePosition(typed)
        val close = { device.enteringPosition = false }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        AlertDialog(
            onDismissRequest = close,
            properties = DialogProperties(dismissOnClickOutside = false), // a stray tap would lose the typing
            title = { Text("Enter a position") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        position,
                        Modifier.focusRequester(focus),
                        label = { Text("Latitude, longitude") },
                        keyboardOptions = PlainKeyboard,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        supportingText = {
                            Text(
                                when {
                                    found != null -> "Read as " +
                                        formatCoord(found.first, true, Gps.coordFormat) + "  " +
                                        formatCoord(found.second, false, Gps.coordFormat)
                                    typed.isBlank() -> "Like 45.4215, -75.6972\nor N 45 25.290 W 75 41.832"
                                    else -> "Not a full position yet. Try 45.4215, -75.6972"
                                }
                            )
                        },
                    )
                    OutlinedTextField(
                        name,
                        label = { Text("Name (optional)") },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        inputTransformation = InputTransformation.maxLength(10),
                        keyboardOptions = PlainKeyboard,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    {
                        found?.let { (lat, lon) -> device.positionEntered(name.text.toString(), lat, lon) }
                        close()
                    },
                    enabled = found != null,
                ) { Text("Save") }
            },
            dismissButton = { TextButton(close) { Text("Cancel") } },
        )
    }

    private companion object {
        // No autocorrect: it rearranges coordinates and "corrects" place names.
        val PlainKeyboard = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
        )
        val Ink = Color(0xFF1E211F)
        val UNLIT = shades(0xFFA9B59A, 0xFF8A967D, 0xFF56604F, 0xFF1F261D)
        val LIT = shades(0xFFC6F05A, 0xFF9CC441, 0xFF557321, 0xFF14210A)

        fun shades(vararg argb: Long) = IntArray(argb.size) { Color(argb[it]).toArgb() }
    }
}
