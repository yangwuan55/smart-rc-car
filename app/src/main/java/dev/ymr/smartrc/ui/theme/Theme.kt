package dev.ymr.smartrc.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Palette: a near-black carbon background, a mint accent for "go", amber for
 * warnings and red for the brake.
 */
private val Mint = Color(0xFF4ADE80)
private val MintDark = Color(0xFF166534)
private val Amber = Color(0xFFFBBF24)
private val Coral = Color(0xFFF87171)
private val Carbon = Color(0xFF0E1116)
private val CarbonRaised = Color(0xFF171C23)
private val CarbonLine = Color(0xFF2A323C)
private val Paper = Color(0xFFF4F6F8)

private val DarkColors = darkColorScheme(
    primary = Mint,
    onPrimary = Color(0xFF04160B),
    primaryContainer = MintDark,
    onPrimaryContainer = Color(0xFFDCFCE7),
    secondary = Amber,
    onSecondary = Color(0xFF1F1300),
    tertiary = Coral,
    background = Carbon,
    onBackground = Paper,
    surface = Carbon,
    onSurface = Paper,
    surfaceVariant = CarbonRaised,
    onSurfaceVariant = Color(0xFFA7B2BE),
    outline = CarbonLine,
    error = Coral,
    onError = Color(0xFF2A0708),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF15803D),
    onPrimary = Color.White,
    secondary = Color(0xFFB45309),
    tertiary = Color(0xFFB91C1C),
    background = Paper,
    onBackground = Color(0xFF0E1116),
    surface = Color.White,
    onSurface = Color(0xFF0E1116),
    surfaceVariant = Color(0xFFE7EBEF),
    onSurfaceVariant = Color(0xFF44505C),
    outline = Color(0xFFC3CBD4),
)

private val AppTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.5.sp,
    ),
)

@Composable
fun SmartRcTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
