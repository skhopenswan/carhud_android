package com.example.carhud.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carhud.repository.CarRepository

/**
 * 专门渲染汽车 HUD 仪表盘的核心图形面板。
 * 1. 采用自适应 heightIn() 高度约束，使它不论是铺在 Activity 主界面的上半部分，还是显示在系统悬浮窗中，都能完美对齐自适应。
 * 2. 界面风格保持汽车专用高对比极简黑，降低眩光干扰。
 */
@Composable
fun OverlayView(
    modifier: Modifier = Modifier,
    onLockedClick: (() -> Unit)? = null
) {
    // 订阅仓库中可观察的各属性参数
    val carData by CarRepository.carData.collectAsState()
    val isNightMode by CarRepository.isNightMode.collectAsState()
    val transparency by CarRepository.overlayTransparency.collectAsState()
    val fontMultiplier by CarRepository.fontSizeMultiplier.collectAsState()
    val isLocked by CarRepository.isOverlayLocked.collectAsState()

    // 确定当前使用的配色
    val backgroundColor = if (isNightMode) {
        Color(0xFF0D1117).copy(alpha = transparency)
    } else {
        Color(0xFFF0F2F5).copy(alpha = transparency)
    }

    val baseTextColor = if (isNightMode) Color(0xFFE6EDF0) else Color(0xFF1E293B)
    val accentColor = Color(0xFF00E5FF)       // 靓丽跑车系荧光青色
    val labelColor = if (isNightMode) Color(0xFF8B949E) else Color(0xFF64748B)

    // 检测水温温度显示水温警告配色
    val coolantColor = if (carData.coolant >= 100) Color(0xFFFF3333) else baseTextColor
    // 检测电压显示低压警告配色
    val batteryColor = if (carData.battery < 12.0f && carData.battery > 0.1f) Color(0xFFFFB300) else baseTextColor

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp, max = 340.dp) // 放宽最大高度，避免在大字体缩放时底部内容被裁减
            .clip(RoundedCornerShape(12.dp))
            .background(backgroundColor)
            .padding(12.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // ── 第一排：Speed (最瞩目键) | Gear (档位) | RPM (转速) ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                // 车速 Speed
                Column(modifier = Modifier.weight(1.2f)) {
                    Text(text = "SPEED", fontSize = (10 * fontMultiplier).sp, color = labelColor, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = carData.speed.toString(),
                            fontSize = (38 * fontMultiplier).sp,
                            fontWeight = FontWeight.Black,
                            color = accentColor,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.alignByBaseline()
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "km/h", fontSize = (11 * fontMultiplier).sp, color = labelColor, modifier = Modifier.alignByBaseline())
                    }
                }

                // 档位 Gear
                Column(
                    modifier = Modifier.weight(0.8f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(text = "GEAR", fontSize = (10 * fontMultiplier).sp, color = labelColor, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    val gearDisplay = when (val g = carData.gear) {
                        0 -> "N"
                        7 -> "R"
                        8 -> "P"
                        else -> "D$g"
                    }
                    Text(
                        text = gearDisplay,
                        fontSize = (36 * fontMultiplier).sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (carData.gear == 7) Color(0xFFFF4D4D) else accentColor,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center
                    )
                }

                // 引擎转速 RPM
                Column(
                    modifier = Modifier.weight(1.2f),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(text = "ENG RPM", fontSize = (10 * fontMultiplier).sp, color = labelColor, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = carData.rpm.toString(),
                            fontSize = (32 * fontMultiplier).sp,
                            fontWeight = FontWeight.Bold,
                            color = baseTextColor,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.alignByBaseline()
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "rpm", fontSize = (11 * fontMultiplier).sp, color = labelColor, modifier = Modifier.alignByBaseline())
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                thickness = 1.dp,
                color = labelColor.copy(alpha = 0.3f)
            )

            // ── 第二排：Boost (涡轮) | Coolant (水温) | Battery (电压) ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // 涡轮压力 Boost
                Column(modifier = Modifier.weight(1.0f)) {
                    Text(text = "BOOST", fontSize = (9 * fontMultiplier).sp, color = labelColor, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = String.format("%.2f bar", carData.boost),
                        fontSize = (15 * fontMultiplier).sp,
                        fontWeight = FontWeight.Bold,
                        color = baseTextColor,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // 冷却液温度 Coolant
                Column(
                    modifier = Modifier.weight(1.0f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(text = "COOLANT", fontSize = (9 * fontMultiplier).sp, color = labelColor, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "${carData.coolant} ℃",
                        fontSize = (15 * fontMultiplier).sp,
                        fontWeight = FontWeight.Bold,
                        color = coolantColor,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // 电瓶电压 Battery
                Column(
                    modifier = Modifier.weight(1.0f),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(text = "BATTERY", fontSize = (9 * fontMultiplier).sp, color = labelColor, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = String.format("%.2f V", carData.battery),
                        fontSize = (15 * fontMultiplier).sp,
                        fontWeight = FontWeight.Bold,
                        color = batteryColor,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                thickness = 1.dp,
                color = labelColor.copy(alpha = 0.3f)
            )

            // ── 第三排：Throttle (节气门) | Engine Load (负荷) | Fuel (油量) ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 节气门开度 Throttle
                Column(modifier = Modifier.weight(1.0f)) {
                    Text(text = "THROTTLE", fontSize = (9 * fontMultiplier).sp, color = labelColor, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = String.format("%.1f%%", carData.throttle),
                        fontSize = (14 * fontMultiplier).sp,
                        fontWeight = FontWeight.Bold,
                        color = baseTextColor,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // 发动机负荷 Engine Load
                Column(
                    modifier = Modifier.weight(1.0f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(text = "ENG LOAD", fontSize = (9 * fontMultiplier).sp, color = labelColor, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = String.format("%.1f%%", carData.engineLoad),
                        fontSize = (14 * fontMultiplier).sp,
                        fontWeight = FontWeight.Bold,
                        color = baseTextColor,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // 油量 Fuel Level
                Column(
                    modifier = Modifier.weight(1.0f),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(text = "FUEL LEVEL", fontSize = (9 * fontMultiplier).sp, color = labelColor, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = String.format("%.1f%%", carData.fuelLevel),
                        fontSize = (14 * fontMultiplier).sp,
                        fontWeight = FontWeight.Bold,
                        color = baseTextColor,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        // 仅在被传递有点击回调时才显色展示小锁（一般仅用于悬浮状态下的位置加锁）
        if (onLockedClick != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clickable { onLockedClick() }
                    .padding(2.dp)
            ) {
                Text(
                    text = if (isLocked) "🔒" else "🔓",
                    fontSize = 11.sp,
                    color = baseTextColor.copy(alpha = 0.6f)
                )
            }
        }
    }
}
