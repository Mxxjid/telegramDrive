package com.mxxjid.telegramdrive.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PermMedia
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mxxjid.telegramdrive.ui.theme.ElectricCyan
import com.mxxjid.telegramdrive.ui.theme.HairlineBorder
import com.mxxjid.telegramdrive.ui.theme.InteractiveSurface
import com.mxxjid.telegramdrive.ui.theme.TextMuted

@Immutable
enum class DriveTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    Drive("drive", "Drive", Icons.Rounded.Folder, Icons.Outlined.Folder),
    Media("media", "Media", Icons.Rounded.PermMedia, Icons.Outlined.PermMedia),
    Transfers("transfers", "Transfers", Icons.Rounded.SwapVert, Icons.Outlined.SwapVert),
    Vault("vault", "Vault", Icons.Rounded.Lock, Icons.Outlined.Lock),
}

/**
 * Frosted-glass floating pill navigation bar (the sole main-screen glass element per DESIGN.md).
 */
@Composable
fun FloatingNavBar(
    selectedTab: DriveTab,
    onTabSelected: (DriveTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = DriveTab.entries
    val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)
    val haptics = LocalHapticFeedback.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(66.dp)
                .clip(CircleShape)
                .border(width = 1.dp, color = HairlineBorder, shape = CircleShape),
        ) {
            // Apply blur only on the backdrop layer so foreground icons and labels stay razor sharp.
            val backdropModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier
                    .matchParentSize()
                    .blur(20.dp)
            } else {
                Modifier.matchParentSize()
            }
            Box(
                modifier = backdropModifier.background(
                    Brush.verticalGradient(
                        colors = listOf(
                            InteractiveSurface.copy(alpha = 0.88f),
                            InteractiveSurface.copy(alpha = 0.78f),
                        ),
                    ),
                ),
            )

            BoxWithConstraints(
                modifier = Modifier
                    .matchParentSize()
                    .padding(6.dp),
            ) {
                val slotWidth = maxWidth / tabs.size
                val indicatorOffset by animateDpAsState(
                    targetValue = slotWidth * selectedIndex,
                    animationSpec = spring(
                        dampingRatio = 0.8f,
                        stiffness = 400f,
                    ),
                    label = "nav-pill-offset",
                )

                // Sliding active indicator capsule.
                Box(
                    modifier = Modifier
                        .offset(x = indicatorOffset)
                        .width(slotWidth)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(ElectricCyan.copy(alpha = 0.14f))
                        .border(
                            width = 1.dp,
                            color = ElectricCyan.copy(alpha = 0.28f),
                            shape = CircleShape,
                        ),
                )

                Row(modifier = Modifier.matchParentSize()) {
                    tabs.forEach { tab ->
                        val isSelected = tab == selectedTab
                        val contentColor by animateColorAsState(
                            targetValue = if (isSelected) ElectricCyan else TextMuted,
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = 450f),
                            label = "nav-item-color",
                        )

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    if (!isSelected) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    onTabSelected(tab)
                                },
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label,
                                tint = contentColor,
                                modifier = Modifier.size(21.dp),
                            )
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = contentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
