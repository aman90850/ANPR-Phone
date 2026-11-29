package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.VehicleMapperClass
import com.example.ui.theme.CarbonBlack
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.TacticalBorder
import com.example.ui.theme.TacticalSlate
import com.example.ui.theme.TacticalSurface
import com.example.ui.theme.TelemetryMonoStyle
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary

/**
 * Ergonomic one-handed thumb-zone horizontal selector for instant confirm / 1-tap override
 * of Vehicle Mapper Class (Class 4..12 + custom classes).
 */
@Composable
fun ClassPillsBar(
    classes: List<VehicleMapperClass>,
    activeClassCode: String,
    onSelectClass: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(TacticalSlate)
            .border(width = 1.dp, color = TacticalBorder)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        classes.forEach { cls ->
            val selected = cls.code == activeClassCode
            val bg = if (selected) SignalAmber else TacticalSurface
            val fg = if (selected) CarbonBlack else TextPrimary
            val subFg = if (selected) CarbonBlack.copy(alpha = 0.78f) else TextMuted
            val borderColor = if (selected) SignalAmber else TacticalBorder

            Column(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                    .clickable(role = Role.RadioButton) { onSelectClass(cls.code) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("class_pill_${cls.code.lowercase()}"),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = cls.code,
                    style = TelemetryMonoStyle.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = fg
                    )
                )
                Text(
                    text = cls.shortLabel.replace("Class ", "Cls "),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = subFg
                    )
                )
            }
        }
    }
}
