package io.github.imrkhn03.cathode.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object CathodeColors {
    val TubeBlack = Color(0xFF0A0C10)
    val Glass = Color(0xFF171C25)
    val GlassRaised = Color(0xFF212835)
    val Ivory = Color(0xFFF2EFE8)
    val IvoryDim = Color(0x99F2EFE8)
    val IvoryFaint = Color(0x14F2EFE8)
    val Phosphor = Color(0xFF5CF2C7)
    val DeepPhosphor = Color(0xFF0B6E5B)
    val Amber = Color(0xFFFFB454)
    val Red = Color(0xFFFF6B6B)
    val Scrim = Color(0xCC0A0C10)
}

object CathodeType {
    private val base = TextStyle(fontFamily = FontFamily.SansSerif, color = CathodeColors.Ivory)
    val Wordmark = base.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp, letterSpacing = 7.sp)
    val Hero = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-0.5).sp)
    val Display = base.copy(fontWeight = FontWeight.Normal, fontSize = 44.sp, letterSpacing = 0.5.sp)
    val Clock = base.copy(fontWeight = FontWeight.Light, fontSize = 96.sp, letterSpacing = (-2).sp)
    val Code = base.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontSize = 64.sp, letterSpacing = 14.sp)
    val Title = base.copy(fontWeight = FontWeight.Medium, fontSize = 20.sp)
    val Body = base.copy(fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp)
    val Strong = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 21.sp)
    val Caption = base.copy(fontWeight = FontWeight.Normal, fontSize = 12.sp, letterSpacing = 0.3.sp)
    val Overline = base.copy(fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 2.sp)
}
