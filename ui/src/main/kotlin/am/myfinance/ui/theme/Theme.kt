package am.myfinance.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF0E1B2C)
private val Emerald = Color(0xFF0F9D7A)
private val Teal = Color(0xFF00696B)
private val Indigo = Color(0xFF3D4DB7)

private val LightColors = lightColorScheme(
    primary = Teal, onPrimary = Color.White, primaryContainer = Color(0xFFB2EFEC), onPrimaryContainer = Color(0xFF002021),
    secondary = Indigo, onSecondary = Color.White, secondaryContainer = Color(0xFFDEE0FF), onSecondaryContainer = Color(0xFF000F5C),
    tertiary = Color(0xFF8B5000), tertiaryContainer = Color(0xFFFFDCBE),
    background = Color(0xFFECF0F3), onBackground = Ink, surface = Color(0xFFFFFFFF), onSurface = Ink,
    surfaceVariant = Color(0xFFE6ECEF), onSurfaceVariant = Color(0xFF44505A),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF4F6F8), surfaceContainer = Color(0xFFE9EEF2),
    surfaceContainerHigh = Color(0xFFE2E8ED), surfaceContainerHighest = Color(0xFFDAE1E7),
    outline = Color(0xFF74808A), outlineVariant = Color(0xFFD3DBE1), error = Color(0xFFBA1A1A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7DD8D3), onPrimary = Color(0xFF003738), primaryContainer = Color(0xFF004F51), onPrimaryContainer = Color(0xFFB2EFEC),
    secondary = Color(0xFFBAC3FF), onSecondary = Color(0xFF0A1F8A), secondaryContainer = Color(0xFF26349F), onSecondaryContainer = Color(0xFFDEE0FF),
    tertiary = Color(0xFFFFB870), tertiaryContainer = Color(0xFF693C00),
    background = Color(0xFF090E12), onBackground = Color(0xFFE1E6EA), surface = Color(0xFF141C23), onSurface = Color(0xFFE1E6EA),
    surfaceVariant = Color(0xFF26313A), onSurfaceVariant = Color(0xFFC0C9D0),
    surfaceContainerLowest = Color(0xFF141C23), surfaceContainerLow = Color(0xFF1A232B), surfaceContainer = Color(0xFF1F2931),
    surfaceContainerHigh = Color(0xFF26313A), surfaceContainerHighest = Color(0xFF2E3A44),
    outline = Color(0xFF8A949C), outlineVariant = Color(0xFF26313A), error = Color(0xFFFFB4AB),
)

/** Semantic financial colors, adjusted for light/dark. */
@Immutable
data class FinanceColors(val expense: Color, val income: Color, val neutral: Color, val warning: Color, val danger: Color, val positiveContainer: Color, val chart: List<Color>)

val LocalFinanceColors = staticCompositionLocalOf {
    FinanceColors(Color(0xFFC62828), Emerald, Color.Gray, Color(0xFFE08A00), Color(0xFFC62828), Color(0xFFD5F5EA), emptyList())
}

private val chartPalette = listOf(
    Color(0xFF00897B), Color(0xFF3D5AFE), Color(0xFFFF8F00), Color(0xFFD81B60), Color(0xFF7CB342), Color(0xFF8E24AA),
    Color(0xFF039BE5), Color(0xFFF4511E), Color(0xFF6D4C41), Color(0xFF546E7A),
)

private val AppTypography = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Tabular figures keep amounts aligned in lists. */
val MoneyStyle = TextStyle(fontFamily = FontFamily.Default, fontFeatureSettings = "tnum")

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp), extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun MyFinanceTheme(darkTheme: Boolean = isSystemInDarkTheme(), dynamicColor: Boolean = false, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme: ColorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        darkTheme -> DarkColors
        else -> LightColors
    }
    val finance = if (darkTheme) {
        FinanceColors(Color(0xFFFF8A80), Color(0xFF69F0AE), Color(0xFF9AA5AE), Color(0xFFFFC163), Color(0xFFFF6E6E), Color(0xFF0E3B30), chartPalette)
    } else {
        FinanceColors(Color(0xFFC62828), Color(0xFF0B8A5E), Color(0xFF6B7780), Color(0xFFD27D00), Color(0xFFC62828), Color(0xFFD5F5EA), chartPalette)
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalFinanceColors provides finance) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes, content = content)
    }
}

object FinanceTheme {
    val colors: FinanceColors @Composable get() = LocalFinanceColors.current
}

/** Brand gradient for hero cards. */
val HeroGradient = listOf(Color(0xFF00696B), Color(0xFF0E5A8A), Color(0xFF2B3F9E))
