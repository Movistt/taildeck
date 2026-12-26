package app.meintailnet

import android.app.UiModeManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Aubergine mit Orange als einzigem Akzent. Orange heisst: an, online oder antippbar. */
private val Dark = darkColorScheme(
    primary = Color(0xFFFF8157), onPrimary = Color(0xFF2B1006),
    primaryContainer = Color(0xFFFF8157), onPrimaryContainer = Color(0xFF2B1006),
    secondaryContainer = Color(0xFF51465F), onSecondaryContainer = Color(0xFFF4F0F8),
    background = Color(0xFF241D30), onBackground = Color(0xFFF4F0F8),
    surface = Color(0xFF241D30), onSurface = Color(0xFFF4F0F8), onSurfaceVariant = Color(0xFFC2B8CE),
    surfaceBright = Color(0xFF443A53), surfaceContainer = Color(0xFF352D42), surfaceContainerLow = Color(0xFF30283C),
    surfaceContainerHigh = Color(0xFF3A3148), surfaceContainerHighest = Color(0xFF51465F), surfaceContainerLowest = Color(0xFF0F0A17),
    outline = Color(0xFF9A8FA8), outlineVariant = Color(0xFF5A4F69),
    error = Color(0xFFFFB0B4), onError = Color(0xFF4A0A12),
)

private val Light = lightColorScheme(
    primary = Color(0xFFBF3F12), onPrimary = Color.White,
    primaryContainer = Color(0xFFBF3F12), onPrimaryContainer = Color.White,
    secondaryContainer = Color(0xFFE6DCEF), onSecondaryContainer = Color(0xFF2A2235),
    background = Color(0xFFF1EAF6), onBackground = Color(0xFF2A2235),
    surface = Color(0xFFF1EAF6), onSurface = Color(0xFF2A2235), onSurfaceVariant = Color(0xFF63586F),
    surfaceBright = Color(0xFFFFFFFF), surfaceContainer = Color(0xFFFBF8FD), surfaceContainerLow = Color(0xFFFBF8FD),
    surfaceContainerHigh = Color(0xFFFFFFFF), surfaceContainerHighest = Color(0xFFE6DCEF), surfaceContainerLowest = Color(0xFFE2D8EB),
    outline = Color(0xFF7F738C), outlineVariant = Color(0xFFD5CADF),
    error = Color(0xFFA81E30), onError = Color.White,
)

@OptIn(ExperimentalTextApi::class)
private val Chivo = FontFamily(
    listOf(300, 400, 500).map {
        Font(R.font.chivo, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    }
)

private fun type(size: Int, line: Int, weight: Int = 300) =
    TextStyle(fontFamily = Chivo, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, fontFeatureSettings = "tnum")

private val Type = Typography(
    displayLarge = type(60, 64), headlineSmall = type(26, 32), titleLarge = type(22, 28), titleMedium = type(18, 24, 400),
    titleSmall = type(14, 20, 400), bodyLarge = type(17, 24), bodyMedium = type(15, 21), bodySmall = type(13, 18, 400),
    labelLarge = type(15, 20, 500), labelMedium = type(13, 18, 400), labelSmall = type(12, 16, 500),
)

val PanelShape = RoundedCornerShape(28.dp)

@Composable
fun AppTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) = MaterialTheme(
    if (dark) Dark else Light,
    Shapes(RoundedCornerShape(20.dp), RoundedCornerShape(20.dp), RoundedCornerShape(24.dp), PanelShape, RoundedCornerShape(32.dp)),
    Type, content,
)

/** Weiche Fläche mit leichtem Verlauf, Grundbaustein aller Gruppen und Kacheln. */
@Composable
fun Modifier.panel(shape: Shape = PanelShape): Modifier =
    background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.surfaceBright, MaterialTheme.colorScheme.surfaceContainer)), shape)

/** Gespeicherte Darstellung: Automatisch folgt dem Handy. Dunkel ist Standard. */
object NightMode {
    const val AUTO = UiModeManager.MODE_NIGHT_AUTO
    const val LIGHT = UiModeManager.MODE_NIGHT_NO
    const val DARK = UiModeManager.MODE_NIGHT_YES

    fun apply(ctx: Context, mode: Int) = ctx.getSystemService(UiModeManager::class.java).setApplicationNightMode(mode)
}
