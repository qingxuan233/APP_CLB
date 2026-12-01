package com.teaching.magnetplayer.ui.player

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** 手势反馈层：长按倍速提示 + 亮度/音量/快进快退徽标（纯参数，无本地状态）。 */
@Composable
internal fun BoxScope.PlayerGestureOverlay(
    isLongPressBoost: Boolean,
    gestureBadge: String?,
    contentModifier: Modifier = Modifier,
) {
    if (isLongPressBoost) {
        Surface(
            color = Color.Black.copy(alpha = 0.72f),
            shape = RoundedCornerShape(999.dp),
            modifier = contentModifier.align(Alignment.TopCenter).padding(top = 56.dp),
        ) {
            Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.FastForward, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("2.0x 倍速快进中", color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    gestureBadge?.let { badge ->
        Surface(
            color = Color.Black.copy(alpha = 0.72f),
            shape = RoundedCornerShape(12.dp),
            modifier = contentModifier.align(Alignment.Center),
        ) {
            Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                val icon = when {
                    badge.startsWith("亮度") -> Icons.Rounded.BrightnessHigh
                    badge.startsWith("音量") -> Icons.AutoMirrored.Rounded.VolumeUp
                    else -> null
                }
                if (icon != null) {
                    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(badge, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            }
        }
    }
}
