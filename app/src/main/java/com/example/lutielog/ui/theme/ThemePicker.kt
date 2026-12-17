package com.example.lutielog.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val featuredFinishes = listOf("handset.black", "handset.silver", "handset.burgundy", "handset.glacier")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemePicker(controller: ThemeController, onDismiss: () -> Unit) {
    val selected by controller.activeTheme.collectAsState()
    val followSystem by controller.followSystem.collectAsState()
    val systemDark = isSystemInDarkTheme()
    val catalog = remember(controller) { controller.availableThemes.associateBy { it.id } }
    val featured = featuredFinishes.mapNotNull(catalog::get)
    val others = controller.availableThemes.filter { it.id !in featuredFinishes }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 16.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("外观主题", Modifier.weight(1f), style = MaterialTheme.typography.displayMedium)
                TextButton(onClick = onDismiss) { Text("完成", fontWeight = FontWeight.SemiBold) }
            }
            Spacer(Modifier.height(16.dp))
            Column(Modifier.selectableGroup()) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val count = if (maxWidth < 260.dp || LocalDensity.current.fontScale > 1.5f) 1 else 2
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        featured.chunked(count).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pair.forEach { theme ->
                                    val palette = if (theme.useDarkColors(systemDark, followSystem)) theme.darkColors else theme.lightColors
                                    FinishTile(theme, palette, selected.id == theme.id,
                                        onClick = { controller.selectTheme(theme.id) }, modifier = Modifier.weight(1f))
                                }
                                if (pair.size < count) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                if (others.isNotEmpty()) {
                    Text("其他配色", Modifier.padding(top = 22.dp, bottom = 6.dp),
                        style = MaterialTheme.typography.headlineSmall)
                    others.sortedBy { it.id == ClassicTheme.id }.forEach { theme ->
                        val checked = selected.id == theme.id
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(checked, role = Role.RadioButton, onClick = { controller.selectTheme(theme.id) })
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Spacer(Modifier.size(18.dp).background(theme.swatch, CircleShape)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                            Text(theme.displayName, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            if (checked) Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            if (selected.preferredDark != null) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(followSystem, role = Role.Switch, onValueChange = controller::setFollowSystem),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("跟随系统深浅", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = followSystem, onCheckedChange = null)
                }
            }
        }
    }
}

@Composable
private fun FinishTile(theme: WorkoutTheme, colors: ColorScheme, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.clip(shape).background(colors.background)
        .border(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
        .selectable(selected, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf(colors.surface, theme.swatch, colors.primary).forEach { color ->
                    Spacer(Modifier.size(14.dp).background(color, CircleShape).border(1.dp, colors.outlineVariant, CircleShape))
                }
            }
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                if (selected) {
                    Box(Modifier.matchParentSize().background(colors.primary, CircleShape))
                    Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = colors.onPrimary)
                }
            }
        }
        Text(theme.displayName, color = colors.onBackground, style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold)
    }
}
