package com.zep245.gitdesk

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.jetbrains.skia.Image

// GitHub-style colors
val GhDark = darkColorScheme(
    primary = Color(0xFF2F81F7), onPrimary = Color.White,
    secondary = Color(0xFF238636), onSecondary = Color.White,
    background = Color(0xFF0D1117), onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF0D1117), onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF161B22), onSurfaceVariant = Color(0xFF8D96A0),
    surfaceContainerLowest = Color(0xFF0D1117), surfaceContainerLow = Color(0xFF161B22),
    surfaceContainer = Color(0xFF161B22), surfaceContainerHigh = Color(0xFF1C2128),
    surfaceContainerHighest = Color(0xFF21262D),
    outline = Color(0xFF30363D), outlineVariant = Color(0xFF30363D),
    error = Color(0xFFF85149), onError = Color.White,
)
val GhLight = lightColorScheme(
    primary = Color(0xFF0969DA), onPrimary = Color.White,
    secondary = Color(0xFF1F883D), onSecondary = Color.White,
    background = Color.White, onBackground = Color(0xFF1F2328),
    surface = Color.White, onSurface = Color(0xFF1F2328),
    surfaceVariant = Color(0xFFF6F8FA), onSurfaceVariant = Color(0xFF59636E),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F8FA),
    surfaceContainer = Color(0xFFF6F8FA), surfaceContainerHigh = Color(0xFFEFF2F5),
    surfaceContainerHighest = Color(0xFFEAEEF2),
    outline = Color(0xFFD0D7DE), outlineVariant = Color(0xFFD0D7DE),
    error = Color(0xFFCF222E), onError = Color.White,
)

private fun loadIcon(): BitmapPainter? = try {
    Thread.currentThread().contextClassLoader.getResourceAsStream("gitdesk.png")?.use {
        BitmapPainter(Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap())
    }
} catch (e: Exception) {
    null
}

fun main() = application {
    val prefs = remember { Prefs() }
    var dark by remember { mutableStateOf(prefs.dark) }
    val icon = remember { loadIcon() }
    Window(
        onCloseRequest = ::exitApplication,
        title = "GitDesk",
        icon = icon,
        state = rememberWindowState(width = 1200.dp, height = 800.dp),
    ) {
        MaterialTheme(colorScheme = if (dark) GhDark else GhLight) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                var signedIn by remember { mutableStateOf(prefs.token != null) }
                if (!signedIn) {
                    LoginScreen(prefs) { signedIn = true }
                } else {
                    MainScreen(
                        prefs,
                        dark = dark,
                        onToggleTheme = { dark = !dark; prefs.dark = dark },
                        onSignOut = { prefs.signOut(); signedIn = false },
                    )
                }
            }
        }
    }
}
