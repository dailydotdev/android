package dev.daily.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme

// daily.dev's dark theme, with the names the webapp gives its colors.
object Brand {
    val cabbage = Color(0xFFBA56E1)
    val bacon = Color(0xFFF25D82)
    val bun = Color(0xFFFF9157)
    val blueCheese = Color(0xFF29D8E5)
    val cheese = Color(0xFFFFE24C)
    val avocado = Color(0xFF57E087)

    // The one Happening Now wears everywhere.
    val happeningNow = Brush.horizontalGradient(listOf(blueCheese, cheese, avocado))

    // Light enough for the glow behind it to come through.
    val card = Color.White.copy(alpha = 0.14f)
    val secondary = Color.White.copy(alpha = 0.7f)
}

@Composable
fun DailyTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = ColorScheme(
        primary = Color(0xFFE2B6F5),
        primaryDim = Brand.cabbage,
        primaryContainer = Color(0xFF6E1C8A),
        onPrimary = Color(0xFF2B0938),
        onPrimaryContainer = Color.White,
        background = Color.Black,
        onBackground = Color.White,
        onSurface = Color.White,
        onSurfaceVariant = Brand.secondary,
    ),
    content = content,
)

// A page's own light, brightest at its top.
@Composable
fun Glow(color: Color, content: @Composable BoxScope.() -> Unit) = Box(
    Modifier
        .fillMaxSize()
        .background(Color.Black)
        .background(Brush.verticalGradient(listOf(color.copy(alpha = 0.45f), color.copy(alpha = 0.16f)))),
    content = content,
)

@Composable
fun cardColors() = CardDefaults.cardColors(
    containerColor = Brand.card,
    contentColor = Color.White,
    titleColor = Color.White,
)
