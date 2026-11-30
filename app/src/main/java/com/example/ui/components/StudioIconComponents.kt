package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.JetBrainsMonoFamily

@Composable
fun StudioIconTile(
  icon: ImageVector,
  caption: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  active: Boolean = false,
  accentColor: Color = MaterialTheme.colorScheme.primary,
  enabled: Boolean = true,
  tag: String? = null,
) {
  val containerColor =
    when {
      !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
      active -> accentColor.copy(alpha = 0.16f)
      else -> MaterialTheme.colorScheme.surface
    }
  val borderColor =
    when {
      !enabled -> MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
      active -> accentColor.copy(alpha = 0.75f)
      else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    }
  val tintColor =
    when {
      !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
      active -> accentColor
      else -> MaterialTheme.colorScheme.onSurface
    }

  Surface(
    onClick = onClick,
    enabled = enabled,
    shape = RoundedCornerShape(16.dp),
    color = containerColor,
    border = BorderStroke(1.dp, borderColor),
    modifier =
      modifier
        .minimumInteractiveComponentSize()
        .let { if (tag != null) it.testTag(tag) else it },
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = caption,
        tint = tintColor,
        modifier = Modifier.size(24.dp),
      )
      Spacer(modifier = Modifier.height(5.dp))
      Text(
        text = caption,
        fontSize = 11.sp,
        lineHeight = 13.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        color =
          if (active) accentColor
          else MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
fun StudioMetricChip(
  icon: ImageVector,
  value: String,
  caption: String,
  accent: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
    modifier = modifier,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = caption,
        tint = accent,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = value,
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = caption,
        fontSize = 10.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
  }
}

@Composable
fun StudioVuMeterBar(
  level: Float,
  color: Color,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .height(5.dp)
        .clip(RoundedCornerShape(99.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant)
  ) {
    Box(
      modifier =
        Modifier.fillMaxWidth(level.coerceIn(0f, 1f))
          .height(5.dp)
          .clip(RoundedCornerShape(99.dp))
          .background(color)
    )
  }
}
