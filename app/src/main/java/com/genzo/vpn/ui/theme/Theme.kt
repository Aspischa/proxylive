package com.genzo.vpn.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale

private val Green = Color(0xFF66D98A)
private val Blue = Color(0xFF82AFFF)
private val Red = Color(0xFFFF8A80)
private val DarkBackground = Color(0xFF101410)
private val DarkSurface = Color(0xFF19211B)

private val GenzoDark = darkColorScheme(
    primary = Green,
    onPrimary = Color(0xFF092312),
    primaryContainer = Color(0xFF204D31),
    onPrimaryContainer = Green,
    secondary = Blue,
    onSecondary = Color(0xFF071A33),
    secondaryContainer = Color(0xFF243E63),
    onSecondaryContainer = Blue,
    error = Red,
    onError = Color(0xFF3B0907),
    background = DarkBackground,
    onBackground = Color(0xFFE6F2E9),
    surface = DarkSurface,
    onSurface = Color(0xFFE6F2E9),
    surfaceVariant = Color(0xFF253029),
    onSurfaceVariant = Color(0xFFB7C8BC),
    outline = Color(0xFF718277),
)

private val GenzoLight = lightColorScheme(
    primary = Color(0xFF167A3A),
    secondary = Color(0xFF245FA8),
    error = Color(0xFFB3261E),
)

@Composable
fun GenzoTheme(
    darkMode: Boolean = true,
    backgroundImage: ImageBitmap? = null,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkMode) GenzoDark else GenzoLight,
        typography = Typography(),
    ) {
        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            if (backgroundImage != null) {
                Image(
                    bitmap = backgroundImage,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                // Keep text and controls readable over a user-selected image.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f)),
                )
            }
            content()
        }
    }
}
