package com.flexingg.wearosgarmin.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val debugLogs: List<String> = emptyList(),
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
    onOpenExerciseMappings: () -> Unit,
    onToggleAutoSync: (Boolean) -> Unit,
    onToggleSyncWalksWithoutGps: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onCopyDebugLogs: () -> Unit,
    onClearDebugLogs: () -> Unit,
    onRefresh: () -> Unit,
    onUploadWorkout: (WorkoutSummary) -> Unit,
    onShareWorkout: (WorkoutSummary) -> Unit,
) {
    var filter by remember { mutableStateOf(SportFilter.ALL) }
    var showSetupExpanded by remember { mutableStateOf(false) }
    var showDebugDialog by remember { mutableStateOf(false) }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val setupComplete = state.templates.isReady && state.hasPermissions && state.garminSignedIn

    val walkCount = remember(state.workouts) { state.workouts.count { it.sport.key == "walking" } }
    val strengthCount = remember(state.workouts) { state.workouts.count { it.sport.key == "strength" } }
    val filteredWorkouts = remember(state.workouts, filter) {
        when (filter) {
            SportFilter.ALL -> state.workouts
            SportFilter.WALK -> state.workouts.filter { it.sport.key == "walking" }
            SportFilter.STRENGTH -> state.workouts.filter { it.sport.key == "strength" }
        }
    }

    if (showDebugDialog) {
        AlertDialog(
            onDismissRequest = { showDebugDialog = false },
            title = { Text("Debug Log (${state.debugLogs.size})") },
            text = {
                val logText = if (state.debugLogs.isEmpty()) {
                    "No log entries yet. Try uploading a workout to see exact FIT build details and Garmin Connect responses."
                } else {
                    state.debugLogs.asReversed().joinToString("\n\n")
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = logText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { onCopyDebugLogs() }) {
                    Text("Copy")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { onClearDebugLogs() }) {
                        Text("Clear")
                    }
                    TextButton(onClick = { showDebugDialog = false }) {
                        Text("Close")
                    }
                }
            },
        )
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            LargeTopAppBar(
                title = {
                    Column {
                        Text(
                            text = "WearOS → Garmin",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showDebugDialog = true }) {
                        Icon(Icons.Default.BugReport, contentDescription = "Debug Log")
                    }
                    if (setupComplete) {
                        FilledTonalIconButton(onClick = { showSetupExpanded = !showSetupExpanded }) {
                            Icon(Icons.Default.Tune, contentDescription = "Setup & Integrations")
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    IconButton(onClick = onRefresh, enabled = !state.isLoading) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "setup_wrapper") {
                AnimatedVisibility(
                    visible = !setupComplete || showSetupExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    SetupCard(
                        state = state,
                        onPickTemplates = onPickTemplates,
                        onRequestPermissions = onRequestPermissions,
                        onSignInGarmin = onSignInGarmin,
                        onSignOutGarmin = onSignOutGarmin,
                        onSaveLiftosaurKey = onSaveLiftosaurKey,
                        onOpenExerciseMappings = onOpenExerciseMappings,
                    )
                }
            }

            if (setupComplete) {
                item(key = "autosync") {
                    AutoSyncHeroCard(
                        state = state,
                        onToggle = onToggleAutoSync,
                        onToggleWalksWithoutGps = onToggleSyncWalksWithoutGps,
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
                            val count = when (f) {
                                SportFilter.ALL -> state.workouts.size
                                SportFilter.WALK -> walkCount
                                SportFilter.STRENGTH -> strengthCount
                            }
                            FilterChip(
                                selected = filter == f,
                                onClick = { filter = f },
                                shape = CircleShape,
                                label = { Text("${f.label} ($count)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                ),
                            )
                        }
                    }
                }
            }

            if (state.isLoading) {
                item(key = "loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else if (state.hasPermissions && filteredWorkouts.isEmpty()) {
                item(key = "empty") {
                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "No recent workouts yet",
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                "Sync your Pixel Watch / Fitbit app with Health Connect and tap refresh. Garmin-originated activities are hidden automatically.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(filteredWorkouts, key = { it.id }) { workout ->
                    WorkoutExpressiveCard(
                        workout = workout,
                        templatesReady = state.templates.isReady,
                        garminSignedIn = state.garminSignedIn,
                        liftosaurConfigured = state.liftosaurApiKey.isNotBlank(),
                        isBusy = state.busyWorkoutId == workout.id,
                        busyLabel = state.busyLabel,
                        onUpload = { onUploadWorkout(workout) },
                        onShare = { onShareWorkout(workout) },
                        onOpenExerciseMappings = onOpenExerciseMappings,
                    )
                }
            }

            item(key = "bottom_spacer") {
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun AutoSyncHeroCard(
    state: MainUiState,
    onToggle: (Boolean) -> Unit,
    onToggleWalksWithoutGps: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
) {
    val active = state.autoSync.enabled
    val containerColor = if (active) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (active) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    val lastRunStr = remember(state.autoSync.lastRunMs) {
        if (state.autoSync.lastRunMs <= 0L) {
            "Not run yet"
        } else {
            val dt = Instant.ofEpochMilli(state.autoSync.lastRunMs).atZone(ZoneId.systemDefault())
            dt.format(DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.getDefault()))
        }
    }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = containerColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Sync,
                            contentDescription = null,
                            tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Background Auto-Sync",
                        style = MaterialTheme.typography.titleMedium,
                        color = contentColor,
                    )
                    Text(
                        text = if (active) {
                            "Hourly • overlap-safe • 15m settle delay"
                        } else {
                            "Off — enable to sync new workouts automatically"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.8f),
                    )
                }
                Switch(
                    checked = active,
                    onCheckedChange = onToggle,
                )
            }

            if (active) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Sync walks in background (no GPS)",
                                style = MaterialTheme.typography.labelLarge,
                                color = contentColor,
                            )
                            Text(
                                text = if (state.autoSync.syncWalksWithoutGps) {
                                    "Hands-free HR, distance, pace & steps (Android blocks background GPS)"
                                } else {
                                    "Notifies after walks — tap notification to auto-upload with GPS map"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = contentColor.copy(alpha = 0.8f),
                            )
                        }
                        Switch(
                            checked = state.autoSync.syncWalksWithoutGps,
                            onCheckedChange = onToggleWalksWithoutGps,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Last: $lastRunStr · ${state.autoSync.lastResult}",
                        style = MaterialTheme.typography.labelMedium,
                        color = contentColor.copy(alpha = 0.85f),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = onSyncNow,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Text("Sync now")
                    }
                }
                if (!state.hasBackgroundPermission) {
                    Text(
                        text = "Tip: Allow 'Read data in background' in Health Connect settings so Auto-Sync can read workouts while the app is closed.",
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.85f),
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
    onOpenExerciseMappings: () -> Unit,
) {
    var keyDraft by remember(state.liftosaurApiKey) { mutableStateOf(state.liftosaurApiKey) }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                "Setup & Integrations",
                style = MaterialTheme.typography.titleLarge,
            )

            // Step 1: Watch Templates
            SetupStepRow(
                stepNumber = 1,
                done = state.templates.isReady,
                title = "Garmin Watch Templates",
                subtitle = if (state.templates.isReady) {
                    val walkOk = state.templates.walk != null
                    val strOk = state.templates.strength != null
                    val prod = state.templates.walk?.productId ?: state.templates.strength?.productId
                    val fw = state.templates.walk?.firmware ?: state.templates.strength?.firmware
                    "Walk: ${if (walkOk) "Ready" else "Missing"} · Strength: ${if (strOk) "Ready" else "Missing"}" +
                        (if (prod != null) " (product $prod, fw ${fw ?: "?"})" else "")
                } else {
                    "Pick a Walk + Strength \"Export Original\" .zip or .fit from Garmin Connect."
                },
            ) {
                FilledTonalButton(onClick = onPickTemplates, shape = CircleShape) {
                    Text(if (state.templates.isReady) "Update Templates" else "Select Template .zip / .fit")
                }
            }

            // Step 2: Health Connect
            SetupStepRow(
                stepNumber = 2,
                done = state.hasPermissions,
                title = "Health Connect",
                subtitle = when (state.hcAvailability) {
                    HcAvailability.UNAVAILABLE -> "Health Connect is not available on this device."
                    HcAvailability.UPDATE_REQUIRED -> "Update Health Connect in Google Play."
                    HcAvailability.AVAILABLE -> if (state.hasPermissions) {
                        "Connected" + if (state.hasBackgroundPermission) " · background read enabled" else ""
                    } else {
                        "Grant access to Exercise, Heart Rate, Steps, Distance, and Calories."
                    }
                },
            ) {
                if (state.hcAvailability == HcAvailability.AVAILABLE && !state.hasPermissions) {
                    Button(onClick = onRequestPermissions, shape = CircleShape) {
                        Text("Grant Permissions")
                    }
                }
            }

            // Step 3: Garmin Connect
            SetupStepRow(
                stepNumber = 3,
                done = state.garminSignedIn,
                title = "Garmin Connect",
                subtitle = if (state.garminSignedIn) {
                    "Signed in · tokens auto-refresh (~30 days)"
                } else {
                    "Sign in once for 1-tap background uploads (supports MFA)."
                },
            ) {
                if (state.garminSignedIn) {
                    TextButton(onClick = onSignOutGarmin) {
                        Text("Sign out")
                    }
                } else {
                    Button(onClick = onSignInGarmin, shape = CircleShape) {
                        Text("Sign in to Garmin")
                    }
                }
            }

            // Step 4: Liftosaur
            SetupStepRow(
                stepNumber = 4,
                done = state.liftosaurApiKey.isNotBlank(),
                title = "Liftosaur (Sets, Weights & Auto-Naming)",
                subtitle = if (state.liftosaurApiKey.isNotBlank()) {
                    "Connected · Strength workouts pair exercises, reps, weights & day name."
                } else {
                    "Paste your Liftosaur API key (lftsk_...) to enrich Strength lifts."
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        label = { Text("Liftosaur API Key") },
                        placeholder = { Text("lftsk_...") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = { onSaveLiftosaurKey(keyDraft.trim()) },
                            enabled = !state.testingLiftosaur,
                            shape = CircleShape,
                        ) {
                            Text(if (state.testingLiftosaur) "Testing..." else "Save & Test")
                        }
                        FilledTonalButton(
                            onClick = onOpenExerciseMappings,
                            shape = CircleShape,
                        ) {
                            Text("Mappings")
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
}

@Composable
private fun SetupStepRow(
    stepNumber: Int,
    done: Boolean,
    title: String,
    subtitle: String,
    action: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(
            shape = CircleShape,
            color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.size(30.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (done) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                } else {
                    Text(
                        text = stepNumber.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            action()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkoutExpressiveCard(
    workout: WorkoutSummary,
    templatesReady: Boolean,
    garminSignedIn: Boolean,
    liftosaurConfigured: Boolean,
    isBusy: Boolean,
    busyLabel: String,
    onUpload: () -> Unit,
    onShare: () -> Unit,
    onOpenExerciseMappings: () -> Unit,
) {
    val durMin = ((workout.endEpochMs - workout.startEpochMs) / 60000L).coerceAtLeast(1)
    val localTime = remember(workout.startEpochMs, workout.utcOffsetSec) {
        val dt = Instant.ofEpochMilli(workout.startEpochMs)
            .atOffset(ZoneOffset.ofTotalSeconds(workout.utcOffsetSec))
        dt.format(DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a", Locale.getDefault()))
    }
    val shortSource = remember(workout.sourcePackage) {
        workout.sourcePackage.substringAfterLast('.').ifBlank { workout.sourcePackage }
    }
    val pairing = workout.liftosaurPairing
    val displayTitle = pairing?.workoutName
        ?: workout.title?.takeIf { it.isNotBlank() }
        ?: workout.sport.name

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (workout.sport.moving) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.tertiaryContainer
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (workout.sport.moving) {
                                Icons.AutoMirrored.Filled.DirectionsWalk
                            } else {
                                Icons.Default.FitnessCenter
                            },
                            contentDescription = workout.sport.name,
                            tint = if (workout.sport.moving) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            },
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$localTime · $durMin min",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (workout.alreadyExported) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.Default.CloudDone,
                                contentDescription = "Uploaded",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                "Synced",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }

            // Metadata pills
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MetaPill(label = shortSource)
                if (workout.sport.moving) {
                    MetaPill(
                        label = when {
                            workout.hasRouteData -> "GPS Ready"
                            workout.needsRouteConsent -> "GPS · 1-tap consent"
                            else -> "No GPS"
                        },
                        highlighted = workout.hasRouteData || workout.needsRouteConsent,
                    )
                }
            }

            // Liftosaur Pairing Box on Strength workouts
            if (!workout.sport.moving && liftosaurConfigured) {
                if (pairing != null) {
                    Surface(
                        onClick = onOpenExerciseMappings,
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(top = 2.dp).size(18.dp),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Liftosaur paired · ${pairing.setCount} sets · ${pairing.exerciseNames.size} exercises",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                if (pairing.exerciseNames.isNotEmpty()) {
                                    val preview = pairing.exerciseNames.take(4).joinToString(" · ") +
                                        if (pairing.exerciseNames.size > 4) " +${pairing.exerciseNames.size - 4} more" else ""
                                    Text(
                                        text = preview,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Default.Link,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "No matching Liftosaur log found for this time window",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Action row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onUpload,
                    enabled = templatesReady && !isBusy,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).height(46.dp),
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(10.dp))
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
                FilledTonalIconButton(
                    onClick = onShare,
                    enabled = templatesReady && !isBusy,
                    modifier = Modifier.size(46.dp),
                ) {
                    Icon(Icons.Default.Share, contentDescription = "Share FIT file")
                }
            }
        }
    }
}

@Composable
private fun MetaPill(label: String, highlighted: Boolean = false) {
    Surface(
        shape = CircleShape,
        color = if (highlighted) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlighted) {
                MaterialTheme.colorScheme.onTertiaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
