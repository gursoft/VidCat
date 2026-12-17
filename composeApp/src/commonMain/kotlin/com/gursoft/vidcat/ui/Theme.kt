package com.gursoft.vidcat.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.gursoft.vidcat.model.ClipType

/**
 * Darkroom palette: a cool graphite base keeps footage colors honest; safelight red is reserved
 * for the playhead and Export. Each clip kind owns one lane color.
 */
object Palette {
    val Slate = Color(0xFF1C1F27)
    val Panel = Color(0xFF242833)
    val Raised = Color(0xFF2E3340)
    val Rule = Color(0xFF3C4252)
    val TextHi = Color(0xFFECEEF3)
    val TextLo = Color(0xFF9AA1B2)
    val Safelight = Color(0xFFF26B1D) // VidCat orange, from the logo
    val VideoLane = Color(0xFF7C9CF0)
    val AudioLane = Color(0xFF63C7A0)
    val TextLane = Color(0xFFEBC164)
    val StickerLane = Color(0xFFE58CC9)
    val TickerLane = Color(0xFFFF8A5C)

    fun lane(type: ClipType) = when (type) {
        ClipType.Video, ClipType.Image -> VideoLane
        ClipType.Audio -> AudioLane
        ClipType.Text -> TextLane
        ClipType.Sticker -> StickerLane
        ClipType.Ticker -> TickerLane
    }
}

const val TabularNums = "tnum"

@Composable
fun VidCatTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Safelight, onPrimary = Color.White,
            secondary = Palette.VideoLane, onSecondary = Palette.Slate,
            background = Palette.Slate, onBackground = Palette.TextHi,
            surface = Palette.Panel, onSurface = Palette.TextHi,
            surfaceVariant = Palette.Raised, onSurfaceVariant = Palette.TextLo,
            surfaceContainerLow = Palette.Panel, surfaceContainer = Palette.Panel,
            surfaceContainerHigh = Palette.Raised, surfaceContainerHighest = Palette.Raised,
            outline = Palette.Rule, outlineVariant = Palette.Rule,
        ),
        typography = Typography(
            displaySmall = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.6).sp),
            titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
            titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
            titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
            bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
            labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
            labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
            labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
        ),
        content = content,
    )
}
