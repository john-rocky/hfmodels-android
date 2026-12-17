package io.github.johnrocky.modelshelf

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val paper = Color(0xFFFAF8F4)
private val ink = Color(0xFF1B1B18)
private val night = Color(0xFF121311)
private val pale = Color(0xFFECEBE4)
private val green = Color(0xFF0B6E4F)
private val mint = Color(0xFF7FD6B2)

val CardShape = RoundedCornerShape(20.dp)
val ControlShape = RoundedCornerShape(12.dp)
val ContentWidth = 648.dp

@Composable
fun ShelfTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) darkColorScheme(
        primary = mint, onPrimary = night, background = night, onBackground = pale,
        surface = night, onSurface = pale, surfaceVariant = Color(0xFF21241F),
        surfaceContainer = Color(0xFF1B1E19), surfaceContainerHigh = Color(0xFF252923),
        primaryContainer = Color(0xFF1C392E), onPrimaryContainer = Color(0xFFC6F4DF),
        onSurfaceVariant = Color(0xFFB7B9AD), outline = Color(0xFF8B8C81),
        outlineVariant = Color(0xFF41443C), error = Color(0xFFFFB4A8),
    ) else lightColorScheme(
        primary = green, onPrimary = Color.White, background = paper, onBackground = ink,
        surface = paper, onSurface = ink, surfaceVariant = Color(0xFFF0EEE7),
        surfaceContainer = Color(0xFFF3F0E9), surfaceContainerHigh = Color(0xFFEAE7DE),
        primaryContainer = Color(0xFFE1EFE6), onPrimaryContainer = Color(0xFF124C39),
        onSurfaceVariant = Color(0xFF53564D), outline = Color(0xFF777B70),
        outlineVariant = Color(0xFFD8D8CC), error = Color(0xFF9F3027),
    )
    MaterialTheme(
        colorScheme = colors,
        shapes = Shapes(small = ControlShape, medium = ControlShape, large = CardShape, extraLarge = CardShape),
        typography = Typography(
            displaySmall = TextStyle(fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-1.3).sp, fontWeight = FontWeight.Medium),
            headlineMedium = TextStyle(fontSize = 29.sp, lineHeight = 35.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.Medium),
            titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
            titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium),
            bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 25.sp),
            bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
            bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
            labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
        ),
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.onBackground, content = content)
    }
}
