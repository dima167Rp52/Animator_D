package com.animatord

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.animatord.ui.AnimatorHomeScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val colors = lightColorScheme(
            primary = Color(0xFF4969D8),
            onPrimary = Color.White,
            secondary = Color(0xFF6879A8),
            background = Color(0xFFF5F7FC),
            surface = Color.White,
            surfaceVariant = Color(0xFFE9EDF6),
            onSurface = Color(0xFF1D2433)
        )

        setContent {
            MaterialTheme(colorScheme = colors) {
                AnimatorHomeScreen()
            }
        }
    }
}
