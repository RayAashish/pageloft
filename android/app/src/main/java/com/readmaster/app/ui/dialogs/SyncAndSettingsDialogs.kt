package com.readmaster.app.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.readmaster.app.data.sync.GoogleAccountProfile
import com.readmaster.app.ui.theme.AppThemeMode
import com.readmaster.app.ui.theme.LocalPageLoftPalette
import com.readmaster.app.ui.theme.PageLoftBookLogo
import com.readmaster.app.ui.theme.PageLoftLogoVariant
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun AccountSyncDialog(
    profile: GoogleAccountProfile?,
    isSyncing: Boolean,
    syncStatusText: String,
    lastSyncTimeMs: Long,
    autoSyncEnabled: Boolean,
    autoDownloadPdfs: Boolean,
    wifiOnlyPdfs: Boolean,
    onSignInClick: () -> Unit,
    onSyncNowClick: () -> Unit,
    onToggleAutoSync: (Boolean) -> Unit,
    onToggleAutoDownloadPdfs: (Boolean) -> Unit,
    onToggleWifiOnlyPdfs: (Boolean) -> Unit,
    onSignOutClick: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalPageLoftPalette.current
    val timeLabel = remember(lastSyncTimeMs) {
        if (lastSyncTimeMs <= 0L) "Never synced"
        else SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(lastSyncTimeMs))
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.cardSurface,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (profile != null) Color(0xFF059669).copy(alpha = 0.15f)
                                    else palette.subtleSurface
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (profile != null) Icons.Default.CloudDone else Icons.Default.CloudOff,
                                contentDescription = null,
                                tint = if (profile != null) Color(0xFF10B981) else palette.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = if (profile != null) "Google Drive Sync" else "Local Mode (No Login)",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                            Text(
                                text = profile?.email ?: "Reading offline without an account",
                                fontSize = 11.5.sp,
                                color = palette.textMuted
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = palette.textMuted)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (profile == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.subtleSurface)
                            .border(1.dp, palette.border, RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Text(
                            text = "You are currently in Local Mode. All PDFs, folders, notes, and vocabulary stay privately on this device.\n\nSign in with Google anytime to back up and sync everything automatically across your phone and tablets via your private Google Drive app storage — local books are preserved and merged.",
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = palette.textSecondary
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = onSignInClick,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Text("Sign in with Google to Sync", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(42.dp)
                    ) {
                        Text("Continue Without Login", fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.subtleSurface)
                            .border(1.dp, palette.border, RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Column {
                            Text(
                                text = profile.displayName,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                            Text(
                                text = "Last synced: $timeLabel",
                                fontSize = 12.sp,
                                color = palette.textMuted
                            )
                            if (syncStatusText.isNotBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = syncStatusText,
                                    fontSize = 12.sp,
                                    color = palette.accent,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            if (isSyncing) {
                                Spacer(modifier = Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                                    color = palette.accent,
                                    trackColor = palette.progressTrack
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Sync Across Devices", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                            Text("Sync reading progress, folders & .ink notes", fontSize = 11.sp, color = palette.textMuted)
                        }
                        Switch(checked = autoSyncEnabled, onCheckedChange = onToggleAutoSync)
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Download PDF Files", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                            Text("Off = show cloud books with tap-to-download", fontSize = 11.sp, color = palette.textMuted)
                        }
                        Switch(checked = autoDownloadPdfs, onCheckedChange = onToggleAutoDownloadPdfs)
                    }

                    if (autoDownloadPdfs) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Download PDFs Only on Wi-Fi", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                                Text("Save mobile data for large textbooks", fontSize = 11.sp, color = palette.textMuted)
                            }
                            Switch(checked = wifiOnlyPdfs, onCheckedChange = onToggleWifiOnlyPdfs)
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = onSyncNowClick,
                        enabled = !isSyncing,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (isSyncing) "Syncing with Drive..." else "Sync Now", color = Color.White, fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onSignOutClick,
                        enabled = !isSyncing,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(42.dp)
                    ) {
                        Text("Switch to Local-Only (Sign Out)", fontWeight = FontWeight.SemiBold, color = Color(0xFFEF4444))
                    }
                }
            }
        }
    }
}

@Composable
fun AppearanceAndLogoDialog(
    currentThemeMode: AppThemeMode,
    activeLogoVariant: PageLoftLogoVariant,
    autoRotateDaily: Boolean,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onToggleAutoRotateDaily: (Boolean) -> Unit,
    onSelectLogoVariant: (PageLoftLogoVariant) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalPageLoftPalette.current

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.cardSurface,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Reading Theme & Daily Logo",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = palette.textMuted)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text("APP & PAGE THEME", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = palette.textMuted)
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val modes = listOf(
                        Triple(AppThemeMode.LIGHT, Icons.Default.LightMode, Color(0xFFF8FAFC)),
                        Triple(AppThemeMode.DARK, Icons.Default.DarkMode, Color(0xFF0F172A)),
                        Triple(AppThemeMode.READING, Icons.Default.MenuBook, Color(0xFFF4ECDC))
                    )
                    modes.forEach { (mode, icon, previewBg) ->
                        val active = currentThemeMode == mode
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) palette.accentContainer else palette.subtleSurface)
                                .border(1.5.dp, if (active) palette.accent else palette.border, RoundedCornerShape(12.dp))
                                .clickable { onSelectThemeMode(mode) }
                                .padding(vertical = 10.dp, horizontal = 6.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(previewBg)
                                    .border(1.dp, palette.border, CircleShape)
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = mode.label,
                                    tint = if (mode == AppThemeMode.DARK) Color(0xFFF8FAFC) else Color(0xFF1E293B),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = mode.label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (active) palette.onAccentContainer else palette.textPrimary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = palette.border)
                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Daily Dynamic App Logo", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                        Text("Rotates launcher & header emblem automatically each day", fontSize = 11.sp, color = palette.textMuted)
                    }
                    Switch(checked = autoRotateDaily, onCheckedChange = onToggleAutoRotateDaily)
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PageLoftLogoVariant.entries.forEach { variant ->
                        val selected = activeLogoVariant == variant
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) palette.accentContainer else palette.subtleSurface)
                                .border(1.5.dp, if (selected) palette.accent else palette.border, RoundedCornerShape(12.dp))
                                .clickable { onSelectLogoVariant(variant) }
                                .padding(vertical = 8.dp, horizontal = 4.dp)
                        ) {
                            Box(contentAlignment = Alignment.TopEnd) {
                                PageLoftBookLogo(
                                    variant = variant,
                                    size = 44.dp,
                                    cornerRadius = 11.dp
                                )
                                if (selected) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(palette.accent),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(11.dp))
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = variant.label.substringAfter(' '),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary,
                                textAlign = TextAlign.Center,
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Done", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecentLimitDialog(
    currentLimit: Int,
    onSelectLimit: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalPageLoftPalette.current
    var sliderVal by remember(currentLimit) { mutableFloatStateOf(currentLimit.coerceIn(1, 50).toFloat()) }
    val rounded = sliderVal.roundToInt().coerceIn(1, 50)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.cardSurface,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Recent Books Count",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = palette.textMuted)
                    }
                }

                Text(
                    text = "Choose how many recently read documents appear in the Recent section (1 to 50):",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )

                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    OutlinedButton(
                        onClick = { sliderVal = (rounded - 1).coerceAtLeast(1).toFloat() },
                        shape = CircleShape,
                        modifier = Modifier.size(40.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                    ) {
                        Text("-", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                    }
                    Text(
                        text = "$rounded Books",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.accent,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                    OutlinedButton(
                        onClick = { sliderVal = (rounded + 1).coerceAtMost(50).toFloat() },
                        shape = CircleShape,
                        modifier = Modifier.size(40.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                    ) {
                        Text("+", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                    }
                }

                Slider(
                    value = sliderVal,
                    onValueChange = { sliderVal = it },
                    valueRange = 1f..50f,
                    steps = 48,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(6.dp))
                Text("QUICK PRESETS", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = palette.textMuted)
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    listOf(5, 7, 10, 15, 25, 50).forEach { preset ->
                        val active = rounded == preset
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) palette.accent else palette.subtleSurface)
                                .border(1.dp, if (active) palette.accent else palette.border, RoundedCornerShape(10.dp))
                                .clickable { sliderVal = preset.toFloat() }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (preset == 7) "7 (Default)" else "$preset",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (active) Color.White else palette.textPrimary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = {
                        onSelectLimit(rounded)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Text("Show Last $rounded Books", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
