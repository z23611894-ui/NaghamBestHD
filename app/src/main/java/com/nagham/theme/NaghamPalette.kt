package com.nagham.theme

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared live palette for the music and video screens. */
object NaghamPalette {
    private const val PREFS = "nagham_preferences"
    private const val KEY = "ui_color_theme"

    var mode by mutableStateOf("dark")
        private set

    fun load(context: Context) {
        val stored = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "dark")
            .orEmpty()
        val safe = stored.takeIf { it in setOf("light", "purple", "silver", "dark") } ?: "dark"
        if (mode != safe) mode = safe
    }

    fun select(context: Context, value: String) {
        val safe = value.takeIf { it in setOf("light", "purple", "silver", "dark") } ?: "dark"
        mode = safe
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, safe).apply()
    }

    private fun themed(dark: Color, purple: Color, silver: Color, light: Color): Color = when (mode) {
        "light" -> light
        "purple" -> purple
        "silver" -> silver
        else -> dark
    }

    val background: Color get() = themed(Color(0xFF030407), Color(0xFF080611), Color(0xFF0A0D12), Color(0xFFF7F8FB))
    val surface: Color get() = themed(Color(0xFF0A0D15), Color(0xFF141126), Color(0xFF171C24), Color(0xFFFFFFFF))
    val card: Color get() = themed(Color(0xFF0B0F18), Color(0xFF211B39), Color(0xFF252C36), Color(0xFFF0F2F6))
    val accent: Color get() = themed(Color(0xFFF5DEB3), Color(0xFFB69CFF), Color(0xFFDCE3EB), Color(0xFF61449A))
    val accentAlt: Color get() = themed(Color(0xFFD4AF37), Color(0xFFF178C8), Color(0xFF91A3B4), Color(0xFF9A6EC7))
    val accentStrong: Color get() = themed(Color(0xFFD4AF37), Color(0xFF9B7DEB), Color(0xFFC0C5CE), Color(0xFF6545A1))
    val accentMuted: Color get() = themed(Color(0xFF997324), Color(0xFF7C64BD), Color(0xFF657386), Color(0xFFAAB3C0))
    val text: Color get() = themed(Color(0xFFF1F5F9), Color(0xFFF5F1FF), Color(0xFFF4F6F8), Color(0xFF1B1B23))
    val muted: Color get() = themed(Color(0xFFB6C0CF), Color(0xFFC9C1D8), Color(0xFFB7C0CB), Color(0xFF535D6C))
    val button: Color get() = themed(Color(0xFF141A28), Color(0xFF1B1530), Color(0xFF1B232E), Color(0xFFE6E8F0))
    val buttonActive: Color get() = themed(Color(0xFF26324D), Color(0xFF372957), Color(0xFF303B4A), Color(0xFFD9D2EF))
    val border: Color get() = themed(Color(0xFF283247), Color(0xFF3A3152), Color(0xFF45515F), Color(0xFFCBD0DB))
    val danger: Color get() = themed(Color(0xFFFB7185), Color(0xFFFF8297), Color(0xFFFF8297), Color(0xFFBA2848))
}

@Composable
fun NaghamThemePicker() {
    val context = LocalContext.current
    val choices = listOf(
        "light" to "فاتح",
        "purple" to "بنفسجي",
        "silver" to "فضي",
        "dark" to "داكن"
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        choices.forEach { (key, label) ->
            val selected = NaghamPalette.mode == key
            Surface(
                onClick = { NaghamPalette.select(context, key) },
                modifier = Modifier.weight(1f),
                color = if (selected) NaghamPalette.buttonActive else NaghamPalette.button,
                contentColor = NaghamPalette.text,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, if (selected) NaghamPalette.accent else NaghamPalette.border)
            ) {
                Text(
                    text = label,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 9.dp),
                    color = if (selected) NaghamPalette.accent else NaghamPalette.text,
                    fontSize = 10.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}
