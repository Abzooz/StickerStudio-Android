package com.abzooz.stickerstudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview

/**
 * Native application entry point.
 * All screens will be hosted inside the shared AppBackground.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            StickerStudioApp()
        }
    }
}

@Composable
private fun StickerStudioApp() {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = AppBackgroundColor
        ) {
            AppBackground {
                // Screen content will be inserted here as each approved UI is migrated.
            }
        }
    }
}

/**
 * Shared background for every app screen.
 * Keep screen content inside this composable so the visual background
 * stays consistent while navigating between screens.
 */
@Composable
fun AppBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(color = AppBackgroundColor)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0x665B3BCB),
                        Color(0x335B3BCB),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.12f, size.height * 0.18f),
                    radius = size.minDimension * 0.72f
                ),
                radius = size.minDimension * 0.72f,
                center = Offset(size.width * 0.12f, size.height * 0.18f)
            )

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0x55402FAE),
                        Color(0x22402FAE),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.92f, size.height * 0.78f),
                    radius = size.minDimension * 0.68f
                ),
                radius = size.minDimension * 0.68f,
                center = Offset(size.width * 0.92f, size.height * 0.78f)
            )

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0x33306FCB),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.78f, size.height * 0.12f),
                    radius = size.minDimension * 0.48f
                ),
                radius = size.minDimension * 0.48f,
                center = Offset(size.width * 0.78f, size.height * 0.12f)
            )
        }

        content()
    }
}

private val AppBackgroundColor = Color(0xFF0E1226)

@Preview(showBackground = true)
@Composable
private fun StickerStudioPreview() {
    StickerStudioApp()
}
