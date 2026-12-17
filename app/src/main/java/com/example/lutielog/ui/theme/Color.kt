package com.example.lutielog.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

// iOS 系统颜色（浅色模式）
val IOSSystemBlue = Color(0xFF007AFF)
val IOSSystemGreen = Color(0xFF34C759)
val IOSSystemRed = Color(0xFFFF3B30)
val IOSSystemOrange = Color(0xFFFF9500)
val IOSSystemGray = Color(0xFF8E8E93)
val IOSSystemGray2 = Color(0xFFAEAEB2)
val IOSSystemGray3 = Color(0xFFC7C7CC)
val IOSSystemGray4 = Color(0xFFD1D1D6)
val IOSSystemGray5 = Color(0xFFE5E5EA)
val IOSSystemGray6 = Color(0xFFF2F2F7)

// 背景色
val IOSBackground = Color(0xFFF2F2F7)
val IOSSecondaryBackground = Color(0xFFFFFFFF)
val IOSTertiaryBackground = Color(0xFFF2F2F7)
val IOSGroupedBackground = Color(0xFFF2F2F7)
val IOSSecondaryGroupedBackground = Color(0xFFFFFFFF)

// 标签色
val IOSLabel = Color(0xFF000000)
val IOSSecondaryLabel = Color(0xFF3C3C43).copy(alpha = 0.6f)
val IOSTertiaryLabel = Color(0xFF3C3C43).copy(alpha = 0.3f)

// 分隔线
val IOSSeparator = Color(0xFFC6C6C8).copy(alpha = 0.6f)
val IOSOpaqueSeparator = Color(0xFFC6C6C8)

// 深色模式
val IOSBackgroundDark = Color(0xFF000000)
val IOSSecondaryBackgroundDark = Color(0xFF1C1C1E)
val IOSLabelDark = Color(0xFFFFFFFF)
val IOSSecondaryLabelDark = Color(0xFFEBEBF5).copy(alpha = 0.6f)
val IOSSeparatorDark = Color(0xFF38383A).copy(alpha = 0.6f)

internal data class TrainingStatusColors(val completed: Color, val warmup: Color, val drop: Color)
private val lightStatus = TrainingStatusColors(Color(0xFF17603C), Color(0xFF794307), Color(0xFF714397))
private val darkStatus = TrainingStatusColors(Color(0xFF86D5A7), Color(0xFFFFCA92), Color(0xFFDAB0F3))

internal val trainingStatusColors: TrainingStatusColors
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < .179f) darkStatus else lightStatus
