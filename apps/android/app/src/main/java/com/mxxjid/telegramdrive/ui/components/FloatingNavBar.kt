package com.mxxjid.telegramdrive.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle

@Immutable
enum class DriveTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    Drive("drive", "Drive", Icons.Rounded.Folder),
    Media("media", "Media", Icons.Rounded.PhotoLibrary),
    Transfers("transfers", "Transfers", Icons.Rounded.SwapVert),
    Vault("vault", "Vault", Icons.Rounded.Lock),
}

/**
 * Flagship floating capsule navigation bar with vivid solid icons, sliding active pill indicator,
 * spring icon scaling, native haptic ticks, and live transfer counter badge.
 */
@Composable
fun FloatingNavBar(
    selectedTab: DriveTab,
    onTabSelected: (DriveTab) -> Unit,
    modifier: Modifier = Modifier,
    activeTransferCount: Int = 0,
) {
    val colors = DriveTheme.colors
    val tabs = DriveTab.entries
    val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)
    val haptics = LocalAppHaptics.current

    val shadowColor = if (colors.isLight) Color(0xFF0F172A).copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.65f)
    val barBg = colors.surfaceElevated.copy(alpha = 0.96f)
    val barBorder = if (colors.isLight) colors.border else colors.border.copy(alpha = 0.95f)
    val inactiveColor = colors.textPrimary.copy(alpha = if (colors.isLight) 0.68f else 0.72f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .shadow(
                    elevation = if (colors.isLight) 14.dp else 18.dp,
                    shape = CircleShape,
                    ambientColor = shadowColor,
                    spotColor = shadowColor,
                )
                .clip(CircleShape)
                .background(barBg)
                .border(width = 1.dp, color = barBorder, shape = CircleShape),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .matchParentSize()
                    .padding(5.dp),
            ) {
                val slotWidth = maxWidth / tabs.size
                val indicatorOffset by animateDpAsState(
                    targetValue = slotWidth * selectedIndex,
                    animationSpec = DriveMotion.TabIndicatorSpring,
                    label = "nav-pill-offset",
                )

                // Sliding active pill indicator.
                Box(
                    modifier = Modifier
                        .offset(x = indicatorOffset)
                        .width(slotWidth)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = if (colors.isLight) 0.14f else 0.18f))
                        .border(
                            width = 1.dp,
                            color = colors.accent.copy(alpha = if (colors.isLight) 0.26f else 0.34f),
                            shape = CircleShape,
                        ),
                )

                Row(modifier = Modifier.matchParentSize()) {
                    tabs.forEach { tab ->
                        val isSelected = tab == selectedTab
                        val interactionSource = remember { MutableInteractionSource() }
                        val contentColor by animateColorAsState(
                            targetValue = if (isSelected) colors.accent else inactiveColor,
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = 450f),
                            label = "nav-item-color",
                        )
                        val iconScale by animateFloatAsState(
                            targetValue = if (isSelected) 1.09f else 1f,
                            animationSpec = DriveMotion.SnappySpring,
                            label = "nav-icon-scale",
                        )

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .pressScale(interactionSource = interactionSource, pressedScale = 0.93f)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                ) {
                                    if (!isSelected) {
                                        haptics.tick()
                                    }
                                    onTabSelected(tab)
                                },
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    tint = contentColor,
                                    modifier = Modifier
                                        .size(24.dp)
                                        .graphicsLayer {
                                            scaleX = iconScale
                                            scaleY = iconScale
                                        },
                                )
                                if (tab == DriveTab.Transfers) {
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = activeTransferCount > 0,
                                        enter = fadeIn() + scaleIn(initialScale = 0.5f),
                                        exit = fadeOut() + scaleOut(targetScale = 0.5f),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 9.dp, y = (-4).dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .height(16.dp)
                                                .clip(CircleShape)
                                                .background(colors.accent)
                                                .border(1.5.dp, colors.surfaceElevated, CircleShape)
                                                .padding(horizontal = 4.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = if (activeTransferCount > 9) "9+" else activeTransferCount.toString(),
                                                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle).copy(
                                                    fontSize = 9.sp,
                                                    lineHeight = 10.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                ),
                                                color = colors.onAccent,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                ),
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
