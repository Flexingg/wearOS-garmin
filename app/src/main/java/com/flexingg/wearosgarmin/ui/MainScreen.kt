package com.flexingg.wearosgarmin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.flexingg.wearosgarmin.fit.TemplateStatus
import com.flexingg.wearosgarmin.hc.HcAvailability
import com.flexingg.wearosgarmin.hc.WorkoutSummary
import com.flexingg.wearosgarmin.sync.AutoSyncStatus
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

data class MainUiState(
    val hcAvailability: HcAvailability = HcAvailability.AVAILABLE,
    val hasPermissions: Boolean = false,
    val hasBackgroundPermission: Boolean = false,
    val templates: TemplateStatus = TemplateStatus(null, null),
    val garminSignedIn: Boolean = false,
    val liftosaurApiKey: String = "",
    val autoSync: AutoSyncStatus = AutoSyncStatus(false, 0L, 0L, "Never run"),
    val workouts: List<WorkoutSummary> = emptyList(),
    val isLoading: Boolean = false,
    val busyWorkoutId: String? = null,
    val busyLabel: String = "Uploading...",
    val testingLiftosaur: Boolean = false,
)

enum class SportFilter(val label: String) {
    ALL("All"),
    WALK("Walks"),
    STRENGTH("Strength"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    state: MainUiState,
    snackbarHostState: SnackbarHostState,
    onPickTemplates: () -> Unit,
    onRequestPermissions: () -> Unit,
    onSignInGarmin: () -> Unit,
    onSignOutGarmin: () -> Unit,
    onSaveLiftosaurKey: (String) -> Unit,
    onToggleAutoSync: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onRefresh: () -> Unit,
    onUploadWorkout: (WorkoutSummary) -> Unit,
    onShareWorkout: (WorkoutSummary) -> Unit,
) {
    var filter by remember { mutableStateOf(SportFilter.ALL) }
    var showSetupExpanded by remember { mutableStateOf(false) }

    val setupComplete = state.templates.isReady && state.hasPermissions && state.garminSignedIn
    val filteredWorkouts = remember(state.workouts, filter) {
        when (filter) {
            SportFilter.ALL -> state.workouts
            SportFilter.WALK -> state.workouts.filter { it.sport.key == "walking" }
            SportFilter.STRENGTH -> state.workouts.filter { it.sport.key == "strength" }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("WearOS → Garmin") },
                actions = {
                    if (setupComplete) {
                        IconButton(onClick = { showSetupExpanded = !showSetupExpanded }) {
                            Icon(Icons.Default.Settings, contentDescription = "Setup")
                        }
                    }
                    IconButton(onClick = onRefresh, enabled = !state.isLoading) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!setupComplete || showSetupExpanded) {
                item(key = "setup") {
                    SetupCard(
                        state = state,
                        onPickTemplates = onPickTemplates,
                        onRequestPermissions = onRequestPermissions,
                        onSignInGarmin = onSignInGarmin,
                        onSignOutGarmin = onSignOutGarmin,
                        onSaveLiftosaurKey = onSaveLiftosaurKey,
                    )
                }
            }

            if (setupComplete) {
                item(key = "autosync") {
                    AutoSyncCard(
                        state = state,
                        onToggle = onToggleAutoSync,
                        onSyncNow = onSyncNow,
                    )
                }
            }

            if (state.hasPermissions) {
                item(key = "filters") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SportFilter.entries.forEach { f ->
                            FilterChip(
                                selected = filter == f,
                                onClick = { filter = f },
                                label = { Text(f.label) },
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${filteredWorkouts.size} recent",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (state.isLoading) {
                item(key = "loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else if (state.hasPermissions && filteredWorkouts.isEmpty()) {
                item(key = "empty") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("No recent walks or strength workouts found", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Make sure your Pixel Watch / Fitbit app is syncing workouts to Health Connect. Garmin-originated activities are automatically hidden.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(filteredWorkouts, key = { it.id }) { workout ->
                    WorkoutCard(
                        workout = workout,
                        templatesReady = state.templates.isReady,
                        garminSignedIn = state.garminSignedIn,
                        isBusy = state.busyWorkoutId == workout.id,
                        busyLabel = state.busyLabel,
                        onUpload = { onUploadWorkout(workout) },
                        onShare = { onShareWorkout(workout) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AutoSyncCard(
    state: MainUiState,
    onToggle: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
) {
    val lastRunStr = remember(state.autoSync.lastRunMs) {
        if (state.autoSync.lastRunMs <= 0L) {
            "Not run yet"
        } else {
            val dt = Instant.ofEpochMilli(state.autoSync.lastRunMs).atZone(ZoneId.systemDefault())
            dt.format(DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.getDefault()))
        }
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Background Auto-Sync",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (state.autoSync.enabled) {
                            "Checks hourly • 15m settle delay • overlap-safe"
                        } else {
                            "Off — tap to auto-upload new workouts in background"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.autoSync.enabled,
                    onCheckedChange = onToggle,
                )
            }
            if (state.autoSync.enabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Last: $lastRunStr (${state.autoSync.lastResult})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onSyncNow) {
                        Text("Sync now")
                    }
                }
                if (!state.hasBackgroundPermission) {
                    Text(
                        text = "Tip: Grant 'Read data in background' (and 'Allow all the time' for Exercise routes) in Health Connect settings for hands-free walk sync.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupCard(
    state: MainUiState,
    onPickTemplates: () -> Unit,
    onRequestPermissions: () -> Unit,
    onSignInGarmin: () -> Unit,
    onSignOutGarmin: () -> Unit,
    onSaveLiftosaurKey: (String) -> Unit,
) {
    var keyDraft by remember(state.liftosaurApiKey) { mutableStateOf(state.liftosaurApiKey) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Setup & Integrations", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

            // Step 1: Watch Templates
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val walkOk = state.templates.walk != null
                val strOk = state.templates.strength != null
                val prod = state.templates.walk?.productId ?: state.templates.strength?.productId
                val fw = state.templates.walk?.firmware ?: state.templates.strength?.firmware
                Text("1. Garmin Watch Templates", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = if (state.templates.isReady) {
                        "Walk: ${if (walkOk) "Ready ✓" else "Missing"}  •  Strength: ${if (strOk) "Ready ✓" else "Missing"}" +
                            (if (prod != null) "  (product $prod, fw ${fw ?: "?"})" else "")
                    } else {
                        "Select a Walk + Strength \"Export Original\" .zip (or .fit) from Garmin Connect."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onPickTemplates) {
                    Text(if (state.templates.isReady) "Update Watch Templates" else "Select Watch Template .zip / .fit")
                }
            }

            // Step 2: Health Connect
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("2. Health Connect Access", style = MaterialTheme.typography.labelLarge)
                when (state.hcAvailability) {
                    HcAvailability.UNAVAILABLE -> Text(
                        "Health Connect is not available on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    HcAvailability.UPDATE_REQUIRED -> Text(
                        "Health Connect needs an update from Google Play.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    HcAvailability.AVAILABLE -> {
                        if (state.hasPermissions) {
                            Text(
                                "Permissions granted ✓" +
                                    if (state.hasBackgroundPermission) " (background enabled)" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Text(
                                "Grant read access to Exercise, Heart Rate, Steps, Distance, and Calories.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(onClick = onRequestPermissions) {
                                Text("Grant Health Connect Permissions")
                            }
                        }
                    }
                }
            }

            // Step 3: Garmin Connect Account (DI OAuth2)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("3. Garmin Connect Account", style = MaterialTheme.typography.labelLarge)
                if (state.garminSignedIn) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "Connected ✓ (auto-refreshes ~30 days)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onSignOutGarmin) {
                            Text("Sign out")
                        }
                    }
                } else {
                    Text(
                        "Sign in once for 1-tap background uploads directly to Garmin Connect (supports MFA).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = onSignInGarmin) {
                        Text("Sign in to Garmin Connect")
                    }
                }
            }

            // Step 4: Liftosaur (Optional — Strength sets, weights & auto-naming)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("4. Liftosaur (Strength Sets, Weights & Auto-Naming)", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = if (state.liftosaurApiKey.isNotBlank()) {
                        "Configured ✓ — Strength uploads auto-attach exercises, sets, reps, weights & workout name."
                    } else {
                        "Optional: paste your Liftosaur API key (lftsk_...) to populate Strength exercises, sets, reps, weights, and activity name."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.liftosaurApiKey.isNotBlank()) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    label = { Text("Liftosaur API Key") },
                    placeholder = { Text("lftsk_...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onSaveLiftosaurKey(keyDraft.trim()) },
                        enabled = !state.testingLiftosaur,
                    ) {
                        Text(if (state.testingLiftosaur) "Testing..." else "Save & Test")
                    }
                    if (state.liftosaurApiKey.isNotBlank()) {
                        TextButton(
                            onClick = {
                                keyDraft = ""
                                onSaveLiftosaurKey("")
                            }
                        ) {
                            Text("Clear")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkoutCard(
    workout: WorkoutSummary,
    templatesReady: Boolean,
    garminSignedIn: Boolean,
    isBusy: Boolean,
    busyLabel: String,
    onUpload: () -> Unit,
    onShare: () -> Unit,
) {
    val durMin = ((workout.endEpochMs - workout.startEpochMs) / 60000L).coerceAtLeast(1)
    val localTime = remember(workout.startEpochMs, workout.utcOffsetSec) {
        val dt = Instant.ofEpochMilli(workout.startEpochMs)
            .atOffset(ZoneOffset.ofTotalSeconds(workout.utcOffsetSec))
        dt.format(DateTimeFormatter.ofPattern("EEE, MMM d • h:mm a", Locale.getDefault()))
    }
    val shortSource = remember(workout.sourcePackage) {
        workout.sourcePackage.substringAfterLast('.').ifBlank { workout.sourcePackage }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        imageVector = if (workout.sport.moving) {
                            Icons.AutoMirrored.Filled.DirectionsWalk
                        } else {
                            Icons.Default.FitnessCenter
                        },
                        contentDescription = workout.sport.name,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(8.dp).size(22.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = workout.title?.takeIf { it.isNotBlank() } ?: workout.sport.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (workout.alreadyExported) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = "Uploaded",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Text(
                        text = "$localTime  •  $durMin min  •  $shortSource",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (workout.sport.moving) {
                        Text(
                            text = when {
                                workout.hasRouteData -> "GPS route available"
                                workout.needsRouteConsent -> "GPS route available (1-tap consent on upload)"
                                else -> "No GPS route recorded"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onUpload,
                    enabled = templatesReady && !isBusy,
                    modifier = Modifier.weight(1f),
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(busyLabel)
                    } else {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                !garminSignedIn -> "Sign in & Upload"
                                workout.alreadyExported -> "Re-upload to Garmin"
                                else -> "Upload to Garmin"
                            }
                        )
                    }
                }
                IconButton(
                    onClick = onShare,
                    enabled = templatesReady && !isBusy,
                ) {
                    Icon(Icons.Default.Share, contentDescription = "Share FIT file")
                }
            }
        }
    }
}
