package com.example.usb_fm.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.usb_fm.FmViewModel
import com.example.usb_fm.data.Routine

@Composable
fun RoutinesScreen(viewModel: FmViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    var showAddDialog by remember { mutableStateOf(false) }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = "Add Routine")
            }
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).padding(16.dp)) {
            Text("Radio Routines / Alarms", style = MaterialTheme.typography.headlineMedium)
            Spacer(modifier = Modifier.height(16.dp))
            
            LazyColumn {
                items(uiState.routines) { routine ->
                    RoutineItem(
                        routine = routine,
                        onDelete = { viewModel.deleteRoutine(routine.id) },
                        onToggle = { viewModel.saveRoutine(routine.copy(isEnabled = it)) }
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        AddRoutineDialog(
            onDismiss = { showAddDialog = false },
            onSave = { sh, sm, eh, em, f, v ->
                viewModel.saveRoutine(Routine(startHour = sh, startMinute = sm, endHour = eh, endMinute = em, frequency = f, volume = v))
                showAddDialog = false
            }
        )
    }
}

@Composable
fun RoutineItem(routine: Routine, onDelete: () -> Unit, onToggle: (Boolean) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${"%02d".format(routine.startHour)}:${"%02d".format(routine.startMinute)} - " +
                           "${"%02d".format(routine.endHour)}:${"%02d".format(routine.endMinute)}",
                    style = MaterialTheme.typography.titleLarge
                )
                Text("${routine.frequency} MHz, Vol: ${routine.volume}")
            }
            Switch(checked = routine.isEnabled, onCheckedChange = onToggle)
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete")
            }
        }
    }
}

@Composable
fun AddRoutineDialog(onDismiss: () -> Unit, onSave: (Int, Int, Int, Int, Double, Int) -> Unit) {
    var startHour by remember { mutableStateOf("07") }
    var startMinute by remember { mutableStateOf("00") }
    var endHour by remember { mutableStateOf("08") }
    var endMinute by remember { mutableStateOf("00") }
    var freq by remember { mutableStateOf("89.1") }
    var vol by remember { mutableStateOf("10") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add New Routine") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (error != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(8.dp))
                        Text(error!!, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                
                Text("Start Time", style = MaterialTheme.typography.labelLarge)
                Row {
                    TextField(value = startHour, onValueChange = { startHour = it }, label = { Text("HH") }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    TextField(value = startMinute, onValueChange = { startMinute = it }, label = { Text("MM") }, modifier = Modifier.weight(1f))
                }
                
                Spacer(Modifier.height(8.dp))
                Text("End Time", style = MaterialTheme.typography.labelLarge)
                Row {
                    TextField(value = endHour, onValueChange = { endHour = it }, label = { Text("HH") }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    TextField(value = endMinute, onValueChange = { endMinute = it }, label = { Text("MM") }, modifier = Modifier.weight(1f))
                }

                Spacer(Modifier.height(8.dp))
                TextField(value = freq, onValueChange = { freq = it }, label = { Text("Frequency (MHz)") }, modifier = Modifier.fillMaxWidth())
                TextField(value = vol, onValueChange = { vol = it }, label = { Text("Volume (0-15)") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(onClick = {
                val sh = startHour.toIntOrNull()
                val sm = startMinute.toIntOrNull()
                val eh = endHour.toIntOrNull()
                val em = endMinute.toIntOrNull()
                val f = freq.toDoubleOrNull()
                val v = vol.toIntOrNull()

                if (sh == null || sh !in 0..23 || sm == null || sm !in 0..59) {
                    error = "Invalid start time"
                } else if (eh == null || eh !in 0..23 || em == null || em !in 0..59) {
                    error = "Invalid end time"
                } else if (f == null || f !in 87.5..108.0) {
                    error = "Invalid frequency"
                } else if (v == null || v !in 0..15) {
                    error = "Invalid volume"
                } else {
                    onSave(sh, sm, eh, em, f, v)
                }
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
