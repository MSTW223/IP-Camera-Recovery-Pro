package com.ipcamerarecovery.pro.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ipcamerarecovery.pro.R
import com.ipcamerarecovery.pro.diagnostics.CctvCalculators
import com.ipcamerarecovery.pro.ui.components.SpecItemRow
import com.ipcamerarecovery.pro.ui.theme.*

@Composable
fun LensCard(isArabic: Boolean = false) {
    // Lens FOV State
    var focalLengthMm by remember { mutableStateOf(4.0f) }
    val lensFov = remember(focalLengthMm) {
        CctvCalculators.calculateLensFov(focalLengthMm.toDouble())
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
    ) {
        // Lens & DORI Calculator Card
        Text(
            text = if (isArabic) "حاسبة زاوية العدسة ومسافات DORI" else "Lens Focal Length & DORI Calculator",
            color = TextSecondary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(CctvSurface)
                .border(1.dp, CctvBorder, RoundedCornerShape(10.dp))
                .padding(14.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(if (isArabic) "البعد البؤري للعدسة" else "Lens Focal Length", color = TextSecondary, fontSize = 12.sp)
                    Text("${String.format(java.util.Locale.US, "%.1f", focalLengthMm)} mm", color = CctvAccent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                }
                Slider(
                    value = focalLengthMm,
                    onValueChange = { focalLengthMm = it },
                    valueRange = 2.8f..16.0f,
                    colors = SliderDefaults.colors(thumbColor = CctvPrimary, activeTrackColor = CctvAccent)
                )

                Divider(color = CctvBorder, modifier = Modifier.padding(vertical = 10.dp))

                SpecItemRow(if (isArabic) "زاوية الرؤية الأفقية" else "Horizontal FOV", "${lensFov.horizontalFovDegrees}°", isMono = true)
                SpecItemRow(if (isArabic) "زاوية الرؤية الرأسية" else "Vertical FOV", "${lensFov.verticalFovDegrees}°", isMono = true)
                SpecItemRow(if (isArabic) "مسافة الكشف (Detect 25px/m)" else "Detect (25 px/m)", "${lensFov.detectDistanceMeters} m", isMono = true)
                SpecItemRow(if (isArabic) "مسافة المراقبة (Observe 62.5px/m)" else "Observe (62.5 px/m)", "${lensFov.observeDistanceMeters} m", isMono = true)
                SpecItemRow(if (isArabic) "مسافة التعرف (Recognize 125px/m)" else "Recognize (125 px/m)", "${lensFov.recognizeDistanceMeters} m", isMono = true)
                SpecItemRow(if (isArabic) "مسافة التحديد الدقيق (Identify 250px/m)" else "Identify (250 px/m)", "${lensFov.identifyDistanceMeters} m", isMono = true)
            }
        }
    }
}
