package com.ewbible.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.readingplan.getAllPlans
import com.ewbible.app.ui.theme.ThemeColors

@Composable
fun SettingsPanel(
    fontSize: Float,
    onFontSizeChange: (Float) -> Unit,
    themeId: String,
    onThemeChange: (String) -> Unit,
    // Reading Plan
    readingPlanId: String,
    readingPlanDay: Int,
    readingPlanDone: Set<Int>,
    onSetReadingPlan: (String) -> Unit,
    onMarkReadingDayDone: () -> Unit,
    onOpenReadingPlanDay: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = ThemeColors.current
    var showPlanPicker by remember { mutableStateOf(false) }

    val plans = remember { getAllPlans() }
    val plan = plans.firstOrNull { it.id == readingPlanId } ?: plans.first()
    val today = plan.days.firstOrNull { it.day == readingPlanDay } ?: plan.days.last()
    val progress = if (plan.totalDays > 0) readingPlanDone.size.toFloat() / plan.totalDays else 0f
    val isDoneToday = readingPlanDone.contains(readingPlanDay)
    val isFinished = readingPlanDay > plan.totalDays

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.background)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = colors.text)
            Text("Done", color = colors.accent, fontSize = 16.sp, modifier = Modifier.clickable { onClose() })
        }

        // Font Size
        Text("FONT SIZE", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = colors.textSecondary)
        Slider(value = fontSize, onValueChange = onFontSizeChange, valueRange = 14f..24f, steps = 5)
        Text("Preview: In the beginning God created...", fontSize = fontSize.sp, color = colors.text)

        // App Theme
        Text("APP THEME", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = colors.textSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("light" to "Light", "sepia" to "Sepia", "dark" to "Dark", "midnight" to "Midnight").forEach { (id, label) ->
                val selected = themeId == id
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (selected) colors.accent else colors.surface)
                        .clickable { onThemeChange(id) }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(label, color = if (selected) Color.White else colors.text, fontSize = 13.sp)
                }
            }
        }

        Divider(color = colors.surface)

        // ===== READING PLAN - Always Visible =====
        Text("READING PLAN", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = colors.textSecondary)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Plan picker row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(plan.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.text)
                    Text(plan.subtitle, fontSize = 13.sp, color = colors.textSecondary)
                }
                Text(
                    text = "Change",
                    color = colors.accent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { showPlanPicker = !showPlanPicker }
                )
            }

            // Picker (expanded)
            if (showPlanPicker) {
                plans.forEach { p ->
                    val sel = p.id == readingPlanId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) colors.accent.copy(alpha = 0.15f) else Color.Transparent)
                            .clickable {
                                onSetReadingPlan(p.id)
                                showPlanPicker = false
                            }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RadioButton(selected = sel, onClick = { onSetReadingPlan(p.id); showPlanPicker = false })
                        Column {
                            Text(p.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
                            Text(p.subtitle, fontSize = 12.sp, color = colors.textSecondary)
                        }
                    }
                }
            }

            Divider(color = colors.background)

            if (isFinished) {
                Text("🎉 You finished ${plan.title}!", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = colors.text)
                Text("Pick another plan above to start again.", fontSize = 13.sp, color = colors.textSecondary)
            } else {
                Text(
                    "Day $readingPlanDay of ${plan.totalDays} — ${today.title}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text
                )

                // Progress bar
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.background)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progress.coerceIn(0f, 1f))
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.accent)
                        )
                    }
                    Text(
                        "${readingPlanDone.size} days done • ${(progress * 100).toInt()}%",
                        fontSize = 12.sp,
                        color = colors.textSecondary
                    )
                }

                // Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { onOpenReadingPlanDay(); onClose() },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
                    ) {
                        Text("Open Reading", color = Color.White, fontSize = 14.sp)
                    }
                    OutlinedButton(
                        onClick = onMarkReadingDayDone,
                        modifier = Modifier.weight(1f),
                        enabled = !isDoneToday
                    ) {
                        Text(if (isDoneToday) "Done ✓" else "Mark Done", fontSize = 14.sp)
                    }
                }
                if (isDoneToday) {
                    Text("Done for today. Come back tomorrow for Day ${readingPlanDay + 1}.", fontSize = 12.sp, color = colors.textSecondary)
                }
            }
        }
    }
}