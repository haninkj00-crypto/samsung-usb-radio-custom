package com.example.usb_fm.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.usb_fm.FmViewModel
import com.example.usb_fm.data.Station

@Composable
fun RadioScreen(viewModel: FmViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    var showSettings by remember { mutableStateOf(false) }

    if (showSettings) {
        SettingsDialog(
            strictOdd = uiState.strictOddTuning,
            spacing = uiState.channelSpacing,
            onDismiss = { showSettings = false },
            onSave = { odd, space ->
                viewModel.updateSettings(odd, space)
                showSettings = false
            }
        )
    }

    RadioScreenContent(
        uiState = uiState,
        onConnect = { viewModel.checkConnection() },
        onPowerToggle = { viewModel.togglePower(it) },
        onNumberClick = { viewModel.onNumberClick(it) },
        onClear = { viewModel.clearInput() },
        onVolumeChange = { viewModel.setVolume(it) },
        onMuteToggle = { if (uiState.isMuted) viewModel.unmute() else viewModel.mute() },
        onTuneDelta = { viewModel.tuneDelta(it) },
        onSeek = { viewModel.seek(it) },
        onSettingsClick = { showSettings = true },
        onToggleFavorite = { viewModel.toggleFavorite() },
        onToggleSpeaker = { viewModel.toggleSpeaker(it) },
        onToggleRecording = { viewModel.toggleRecording() },
        onClose = { viewModel.terminateApp() },
        onTuneTo = { viewModel.setFrequency(it) }
    )
}

@Composable
fun RadioScreenContent(
    uiState: com.example.usb_fm.FmUiState,
    onConnect: () -> Unit,
    onPowerToggle: (Boolean) -> Unit,
    onNumberClick: (Int) -> Unit,
    onClear: () -> Unit,
    onVolumeChange: (Int) -> Unit,
    onMuteToggle: () -> Unit,
    onTuneDelta: (Double) -> Unit,
    onSeek: (Boolean) -> Unit,
    onSettingsClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleSpeaker: (Boolean) -> Unit,
    onToggleRecording: () -> Unit,
    onClose: () -> Unit,
    onTuneTo: (Double) -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompact = maxHeight < 680.dp
        val sectionGap = if (isCompact) 6.dp else 10.dp
        val freqFontSize = if (isCompact) 42.sp else 50.sp
        val keypadBtnHeight = if (isCompact) 36.dp else 42.dp
        val keypadMaxWidth = (maxWidth - 48.dp).coerceIn(200.dp, 280.dp)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = uiState.statusMessage,
                    color = if (uiState.isConnected) Color(0xFF2E7D32) else Color.Red,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onSettingsClick, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                    Button(
                        onClick = onConnect,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("Connect", fontSize = 12.sp)
                    }
                    Switch(
                        checked = uiState.isPoweredOn,
                        onCheckedChange = onPowerToggle,
                        enabled = uiState.isConnected,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                    IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                        Text("✕", fontSize = 18.sp, color = Color.Red)
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = uiState.stationName,
                    fontSize = if (isCompact) 19.sp else 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(
                    onClick = onToggleFavorite,
                    enabled = uiState.isPoweredOn,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = if (uiState.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Favorite",
                        tint = if (uiState.isFavorite) Color.Red else Color.Gray
                    )
                }
            }
            Text(
                text = uiState.programInfo,
                fontSize = 12.sp,
                color = Color.Gray
            )

            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "%.1f".format(uiState.currentFrequency),
                    fontSize = freqFontSize,
                    fontWeight = FontWeight.Black,
                    lineHeight = freqFontSize
                )
                Text(
                    text = " MHz",
                    fontSize = 16.sp,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }

            if (uiState.inputBuffer.isNotEmpty()) {
                Text(
                    text = "Typing: ${uiState.inputBuffer}...",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 13.sp
                )
            }

            Spacer(modifier = Modifier.height(sectionGap))

            NumberKeypad(
                onNumberClick = onNumberClick,
                onClear = onClear,
                enabled = uiState.isPoweredOn,
                buttonHeight = keypadBtnHeight,
                maxWidth = keypadMaxWidth
            )

            Spacer(modifier = Modifier.height(sectionGap))

            if (uiState.suggestions.isNotEmpty()) {
                Text(
                    text = "Suggested Stations",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp)
                )
                val rows = uiState.suggestions.chunked(3)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rows.forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            rowItems.forEach { station ->
                                SuggestionChip(
                                    station = station,
                                    onClick = { onTuneTo(station.frequency) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(3 - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                Text("No suggestions available", color = Color.Gray, fontSize = 12.sp)
            }

            Spacer(modifier = Modifier.height(sectionGap))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
            ) {
                Text("Vol", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Slider(
                    value = uiState.volume.toFloat(),
                    onValueChange = { onVolumeChange(it.toInt()) },
                    valueRange = 0f..15f,
                    steps = 14,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp)
                        .height(28.dp),
                    enabled = uiState.isPoweredOn
                )
                Text(
                    text = uiState.volume.toString(),
                    fontSize = 13.sp,
                    modifier = Modifier.widthIn(min = 20.dp)
                )
                IconButton(
                    onClick = onMuteToggle,
                    enabled = uiState.isPoweredOn,
                    modifier = Modifier.size(34.dp)
                ) {
                    Text(if (uiState.isMuted) "🔇" else "🔊", fontSize = 18.sp)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onToggleSpeaker(!uiState.isSpeakerOn) },
                    enabled = uiState.isPoweredOn,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                ) {
                    Icon(
                        imageVector = if (uiState.isSpeakerOn) Icons.Default.Speaker else Icons.Outlined.Speaker,
                        contentDescription = "Speaker Toggle",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (uiState.isSpeakerOn) "Speaker ON" else "Speaker OFF",
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }

                Button(
                    onClick = onToggleRecording,
                    enabled = uiState.isPoweredOn,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp),
                    colors = if (uiState.isRecording) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.buttonColors()
                    }
                ) {
                    Icon(
                        imageVector = if (uiState.isRecording) Icons.Default.Mic else Icons.Outlined.Mic,
                        contentDescription = "Record",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (uiState.isRecording) "Stop Rec" else "Record",
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { onTuneDelta(-0.1) },
                    enabled = uiState.isPoweredOn,
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                ) { Text("-0.1", fontSize = 12.sp) }

                Button(
                    onClick = { onSeek(false) },
                    enabled = uiState.isPoweredOn,
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier
                        .weight(1.2f)
                        .height(38.dp)
                ) { Text("<< Seek", fontSize = 12.sp) }

                Button(
                    onClick = { onSeek(true) },
                    enabled = uiState.isPoweredOn,
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier
                        .weight(1.2f)
                        .height(38.dp)
                ) { Text("Seek >>", fontSize = 12.sp) }

                Button(
                    onClick = { onTuneDelta(0.1) },
                    enabled = uiState.isPoweredOn,
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                ) { Text("+0.1", fontSize = 12.sp) }
            }
        }
    }
}

@Composable
fun SettingsDialog(
    strictOdd: Boolean,
    spacing: Double,
    onDismiss: () -> Unit,
    onSave: (Boolean, Double) -> Unit
) {
    var localStrictOdd by remember { mutableStateOf(strictOdd) }
    var localSpacing by remember { mutableDoubleStateOf(spacing) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Radio Settings") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = localStrictOdd, onCheckedChange = { localStrictOdd = it })
                    Text("Strict Odd Tuning (System M/N)")
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Channel Spacing (MHz)")
                Row {
                    RadioButton(selected = localSpacing == 0.1, onClick = { localSpacing = 0.1 })
                    Text("0.1", modifier = Modifier.padding(top = 8.dp))
                    Spacer(modifier = Modifier.width(16.dp))
                    RadioButton(selected = localSpacing == 0.2, onClick = { localSpacing = 0.2 })
                    Text("0.2 (Default)", modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(localStrictOdd, localSpacing) }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun SuggestionChip(
    station: Station,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
        modifier = modifier.height(36.dp)
    ) {
        Text(
            text = "%.1f %s".format(station.frequency, station.name.substringBefore(" (")),
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun NumberKeypad(
    onNumberClick: (Int) -> Unit,
    onClear: () -> Unit,
    enabled: Boolean,
    buttonHeight: Dp,
    maxWidth: Dp
) {
    val rows = listOf(
        listOf(1, 2, 3),
        listOf(4, 5, 6),
        listOf(7, 8, 9),
        listOf(0, -1)
    )

    Column(
        modifier = Modifier.width(maxWidth),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                row.forEach { key ->
                    if (key >= 0) {
                        Button(
                            onClick = { onNumberClick(key) },
                            enabled = enabled,
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(buttonHeight)
                        ) {
                            Text(key.toString(), fontSize = 17.sp)
                        }
                    } else {
                        Button(
                            onClick = onClear,
                            enabled = enabled,
                            contentPadding = PaddingValues(0.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier
                                .weight(2f)
                                .height(buttonHeight)
                        ) {
                            Text("C", fontSize = 17.sp)
                        }
                    }
                }
            }
        }
    }
}
