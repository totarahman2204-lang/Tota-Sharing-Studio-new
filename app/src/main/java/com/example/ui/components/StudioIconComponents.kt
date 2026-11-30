package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
  val containerColor by
    animateColorAsState(
      targetValue =
        when {
          !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
          active -> accentColor.copy(alpha = 0.13f)
          else -> MaterialTheme.colorScheme.surface
        },
      animationSpec = tween(220),
      label = "tileBg",
    )
  val badgeColor by
    animateColorAsState(
      targetValue =
        when {
          !enabled -> MaterialTheme.colorScheme.surfaceVariant
          active -> accentColor.copy(alpha = 0.2f)
          else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)
        },
      animationSpec = tween(220),
      label = "tileBadge",
    )
  val tintColor =
    when {
      !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
      active -> accentColor
      else -> MaterialTheme.colorScheme.onSurface
    }

  Surface(
    onClick = onClick,
    enabled = enabled,
    shape = RoundedCornerShape(22.dp),
    color = containerColor,
    tonalElevation = if (active) 0.dp else 1.dp,
    border =
      if (active) BorderStroke(1.2.dp, accentColor.copy(alpha = 0.55f))
      else BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
    modifier =
      modifier
        .minimumInteractiveComponentSize()
        .let { if (tag != null) it.testTag(tag) else it },
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 15.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Box(
        modifier = Modifier.size(40.dp).clip(CircleShape).background(badgeColor),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = icon,
          contentDescription = caption,
          tint = tintColor,
          modifier = Modifier.size(20.dp),
        )
      }
      Spacer(modifier = Modifier.height(8.dp))
      Text(
        text = caption,
        fontSize = 12.sp,
        lineHeight = 15.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        color = if (active) accentColor else MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
fun StudioStatusPill(
  icon: ImageVector,
  label: String,
  active: Boolean,
  accentColor: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  tag: String? = null,
) {
  val bg by
    animateColorAsState(
      targetValue =
        if (active) accentColor.copy(alpha = 0.14f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
      animationSpec = tween(220),
      label = "pillBg",
    )

  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(99.dp),
    color = bg,
    border =
      if (active) BorderStroke(1.dp, accentColor.copy(alpha = 0.5f))
      else null,
    modifier =
      modifier
        .minimumInteractiveComponentSize()
        .let { if (tag != null) it.testTag(tag) else it },
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = if (active) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(17.dp),
      )
      Text(
        text = label,
        fontSize = 12.5.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        color = if (active) accentColor else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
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
        .height(6.dp)
        .clip(RoundedCornerShape(99.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant)
  ) {
    Box(
      modifier =
        Modifier.fillMaxWidth(level.coerceIn(0f, 1f))
          .height(6.dp)
          .clip(RoundedCornerShape(99.dp))
          .background(color)
    )
  }
}
