package com.flexingg.wearosgarmin

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.contracts.ExerciseRouteRequestContract
import androidx.health.connect.client.records.ExerciseRoute
import androidx.lifecycle.lifecycleScope
import com.flexingg.wearosgarmin.fit.FitBuilder
import com.flexingg.wearosgarmin.fit.TemplateStore
import com.flexingg.wearosgarmin.garmin.GarminAuthClient
import com.flexingg.wearosgarmin.garmin.GarminUploadResult
import com.flexingg.wearosgarmin.hc.HealthConnectRepo
import com.flexingg.wearosgarmin.hc.LiftosaurPairingInfo
import com.flexingg.wearosgarmin.hc.WorkoutSummary
import com.flexingg.wearosgarmin.liftosaur.LiftosaurClient
import com.flexingg.wearosgarmin.liftosaur.LiftosaurParser
import com.flexingg.wearosgarmin.sync.AutoSyncPrefs
import com.flexingg.wearosgarmin.ui.GarminLoginScreen
import com.flexingg.wearosgarmin.ui.MainScreen
import com.flexingg.wearosgarmin.ui.MainUiState
import com.flexingg.wearosgarmin.ui.WearOsGarminTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_AUTO_UPLOAD_WALKS = "auto_upload_walks"
    }

    private lateinit var hcRepo: HealthConnectRepo
    private lateinit var templateStore: TemplateStore
    private lateinit var garminAuth: GarminAuthClient
    private lateinit var liftosaur: LiftosaurClient
    private lateinit var autoSyncPrefs: AutoSyncPrefs
    private lateinit var debugLog: com.flexingg.wearosgarmin.sync.SyncDebugLog
    private lateinit var mappingStore: com.flexingg.wearosgarmin.fit.ExerciseMappingStore
    private val snackbarHostState = SnackbarHostState()

    private var uiState by mutableStateOf(MainUiState())
    private var showGarminLogin by mutableStateOf(false)
    private var showExerciseMappings by mutableStateOf(false)
    private var knownLiftosaurExercises by mutableStateOf<Set<String>>(emptySet())
    private var resolvedMappings by mutableStateOf<List<com.flexingg.wearosgarmin.fit.ResolvedExercise>>(emptyList())
    private var pendingUploadAfterLogin: WorkoutSummary? = null

    private var routeConsentWorkout: WorkoutSummary? = null
    private var routeConsentShareOnly: Boolean = false
    private var pendingAutoUploadWalks: Boolean = false
    private val pendingWalkQueue = ArrayDeque<WorkoutSummary>()

    private val requestPermissionsLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { _ ->
        refreshAll()
    }

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    private val pickTemplatesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch {
            val (count, err) = withContext(Dispatchers.IO) { templateStore.importFromUris(uris) }
            val status = withContext(Dispatchers.IO) { templateStore.status() }
            uiState = uiState.copy(templates = status)
            val msg = if (count > 0) {
                "Imported $count watch template(s)"
            } else {
                err ?: "No valid Garmin FIT files found in selection"
            }
            snackbarHostState.showSnackbar(msg)
        }
    }

    private val requestRouteLauncher = registerForActivityResult(
        ExerciseRouteRequestContract()
    ) { route: ExerciseRoute? ->
        val workout = routeConsentWorkout ?: return@registerForActivityResult
        val shareOnly = routeConsentShareOnly
        routeConsentWorkout = null
        buildAndDeliver(workout, route, shareOnly)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hcRepo = HealthConnectRepo(this)
        templateStore = TemplateStore(this)
        garminAuth = GarminAuthClient(this)
        liftosaur = LiftosaurClient(this)
        autoSyncPrefs = AutoSyncPrefs(this)
        debugLog = com.flexingg.wearosgarmin.sync.SyncDebugLog(this)
        mappingStore = com.flexingg.wearosgarmin.fit.ExerciseMappingStore(this)
        if (intent?.getBooleanExtra(EXTRA_AUTO_UPLOAD_WALKS, false) == true) {
            pendingAutoUploadWalks = true
            intent.removeExtra(EXTRA_AUTO_UPLOAD_WALKS)
        }

        setContent {
            WearOsGarminTheme {
                Surface {
                    when {
                        showGarminLogin -> {
                            GarminLoginScreen(
                                onTicketCaptured = { ticket -> handleServiceTicket(ticket) },
                                onClose = {
                                    showGarminLogin = false
                                    pendingUploadAfterLogin = null
                                },
                            )
                        }
                        showExerciseMappings -> {
                            com.flexingg.wearosgarmin.ui.ExerciseMappingsScreen(
                                items = resolvedMappings,
                                onSaveMapping = { name, catId ->
                                    mappingStore.setCustomMapping(name, catId)
                                    rebuildResolvedMappings()
                                },
                                onDeleteMapping = { name ->
                                    mappingStore.removeCustomMapping(name)
                                    rebuildResolvedMappings()
                                },
                                onClose = { showExerciseMappings = false },
                            )
                        }
                        else -> {
                            MainScreen(
                                state = uiState,
                                snackbarHostState = snackbarHostState,
                                onPickTemplates = { pickTemplatesLauncher.launch(arrayOf("*/*")) },
                                onRequestPermissions = {
                                    requestPermissionsLauncher.launch(
                                        hcRepo.requiredPermissions + hcRepo.backgroundReadPermission
                                    )
                                },
                                onSignInGarmin = { showGarminLogin = true },
                                onSignOutGarmin = {
                                    garminAuth.signOut()
                                    autoSyncPrefs.setEnabled(false)
                                    uiState = uiState.copy(
                                        garminSignedIn = false,
                                        autoSync = autoSyncPrefs.status(),
                                    )
                                    lifecycleScope.launch {
                                        snackbarHostState.showSnackbar("Signed out of Garmin Connect")
                                    }
                                },
                                onSaveLiftosaurKey = { key -> saveAndTestLiftosaur(key) },
                                onOpenExerciseMappings = {
                                    rebuildResolvedMappings()
                                    showExerciseMappings = true
                                },
                                onToggleAutoSync = { enabled -> toggleAutoSync(enabled) },
                                onToggleSyncWalksWithoutGps = { enabled ->
                                    autoSyncPrefs.setSyncWalksWithoutGps(enabled)
                                    uiState = uiState.copy(autoSync = autoSyncPrefs.status())
                                    lifecycleScope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (enabled) {
                                                "Walks will sync automatically in the background (no GPS map)"
                                            } else {
                                                "Walks will notify you — tap notification to auto-upload with GPS map"
                                            }
                                        )
                                    }
                                },
                                onSyncNow = {
                                    autoSyncPrefs.runOnceNow()
                                    lifecycleScope.launch {
                                        snackbarHostState.showSnackbar("Background sync triggered")
                                    }
                                },
                                onCopyDebugLogs = {
                                    val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    cm.setPrimaryClip(
                                        android.content.ClipData.newPlainText("WearOS-Garmin Logs", debugLog.dumpText())
                                    )
                                    lifecycleScope.launch {
                                        snackbarHostState.showSnackbar("Debug logs copied to clipboard")
                                    }
                                },
                                onClearDebugLogs = {
                                    debugLog.clear()
                                    uiState = uiState.copy(debugLogs = emptyList())
                                },
                                onRefresh = { refreshAll() },
                                onUploadWorkout = { startExport(it, shareOnly = false) },
                                onShareWorkout = { startExport(it, shareOnly = true) },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTO_UPLOAD_WALKS, false)) {
            pendingAutoUploadWalks = true
            intent.removeExtra(EXTRA_AUTO_UPLOAD_WALKS)
        }
    }

    private fun rebuildResolvedMappings() {
        val customKeys = mappingStore.getCustomMappings().keys
        val allNames = LinkedHashSet<String>()
        allNames.addAll(knownLiftosaurExercises)
        allNames.addAll(customKeys)
        resolvedMappings = allNames.map { mappingStore.resolve(it) }
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
    }

    private fun saveAndTestLiftosaur(key: String) {
        liftosaur.setApiKey(key)
        uiState = uiState.copy(liftosaurApiKey = key)
        if (key.isBlank()) {
            lifecycleScope.launch { snackbarHostState.showSnackbar("Liftosaur API key cleared") }
            return
        }
        lifecycleScope.launch {
            uiState = uiState.copy(testingLiftosaur = true)
            val res = withContext(Dispatchers.IO) { liftosaur.fetchRecentHistory(limit = 5) }
            uiState = uiState.copy(testingLiftosaur = false)
            val msg = if (res.isSuccess) {
                val n = res.getOrNull()?.size ?: 0
                refreshAll()
                "Liftosaur connected ✓ ($n recent workouts found)"
            } else {
                "Liftosaur test failed: ${res.exceptionOrNull()?.message ?: "unknown error"}"
            }
            snackbarHostState.showSnackbar(msg)
        }
    }

    private fun toggleAutoSync(enabled: Boolean) {
        lifecycleScope.launch {
            if (enabled) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                val hasBg = try {
                    hcRepo.hasBackgroundReadPermission()
                } catch (_: Exception) {
                    false
                }
                if (!hasBg) {
                    requestPermissionsLauncher.launch(
                        hcRepo.requiredPermissions + hcRepo.backgroundReadPermission
                    )
                }
            }
            autoSyncPrefs.setEnabled(enabled)
            uiState = uiState.copy(autoSync = autoSyncPrefs.status())
            snackbarHostState.showSnackbar(
                if (enabled) {
                    "Auto-Sync enabled for today's & new workouts (hourly, overlap-safe)"
                } else {
                    "Auto-Sync turned off"
                }
            )
        }
    }

    private fun handleServiceTicket(ticket: String) {
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { garminAuth.exchangeServiceTicket(ticket) }
            showGarminLogin = false
            if (res.isSuccess) {
                uiState = uiState.copy(garminSignedIn = true)
                val queued = pendingUploadAfterLogin
                pendingUploadAfterLogin = null
                if (queued != null) {
                    startExport(queued, shareOnly = false)
                } else {
                    snackbarHostState.showSnackbar("Connected to Garmin Connect ✓")
                }
            } else {
                pendingUploadAfterLogin = null
                snackbarHostState.showSnackbar(
                    "Garmin sign-in failed: ${res.exceptionOrNull()?.message ?: "unknown error"}"
                )
            }
        }
    }

    private fun refreshAll() {
        lifecycleScope.launch {
            uiState = uiState.copy(isLoading = true)
            val avail = hcRepo.availability()
            val tplStatus = withContext(Dispatchers.IO) { templateStore.status() }
            val signedIn = garminAuth.isSignedIn()
            val hasPerms = try {
                hcRepo.hasAllPermissions()
            } catch (_: Exception) {
                false
            }
            val hasBg = try {
                hcRepo.hasBackgroundReadPermission()
            } catch (_: Exception) {
                false
            }
            val workouts = if (hasPerms) {
                try {
                    withContext(Dispatchers.IO) {
                        val rawWorkouts = hcRepo.listRecentWorkouts(
                            daysBack = 30,
                            exportedIds = autoSyncPrefs.exportedIds()
                        )
                        val liftosaurRecords = if (liftosaur.isConfigured()) {
                            liftosaur.fetchRecentHistory(limit = 20).getOrNull().orEmpty()
                        } else {
                            emptyList()
                        }
                        if (liftosaurRecords.isNotEmpty()) {
                            val seen = liftosaurRecords.flatMap { r -> r.sets.map { it.exerciseName } }.toSet()
                            knownLiftosaurExercises = seen
                        }
                        if (liftosaurRecords.isEmpty()) {
                            rawWorkouts
                        } else {
                            rawWorkouts.map { w ->
                                if (w.sport.moving) {
                                    w
                                } else {
                                    val match = LiftosaurParser.matchAndBuildSets(
                                        liftosaurRecords,
                                        w.startEpochMs / 1000.0,
                                        w.endEpochMs / 1000.0,
                                    )
                                    if (match != null) {
                                        val exNames = match.sets
                                            .mapNotNull { it.exerciseName }
                                            .distinct()
                                        w.copy(
                                            liftosaurPairing = LiftosaurPairingInfo(
                                                workoutName = match.activityName,
                                                setCount = match.sets.size,
                                                exerciseNames = exNames,
                                            )
                                        )
                                    } else {
                                        w
                                    }
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    snackbarHostState.showSnackbar("Health Connect read failed: ${e.message}")
                    emptyList()
                }
            } else {
                emptyList()
            }
            val syncStatus = autoSyncPrefs.status()
            uiState = uiState.copy(
                hcAvailability = avail,
                hasPermissions = hasPerms,
                hasBackgroundPermission = hasBg,
                templates = tplStatus,
                garminSignedIn = signedIn,
                liftosaurApiKey = liftosaur.getApiKey(),
                autoSync = syncStatus,
                workouts = workouts,
                debugLogs = debugLog.getLines(),
                isLoading = false,
            )

            if (pendingAutoUploadWalks && tplStatus.isReady && signedIn && uiState.busyWorkoutId == null) {
                pendingAutoUploadWalks = false
                val pendingWalks = workouts
                    .filter { w ->
                        w.sport.moving &&
                            !w.alreadyExported &&
                            w.startEpochMs >= syncStatus.enabledSinceMs
                    }
                    .sortedBy { it.startEpochMs }
                if (pendingWalks.isNotEmpty()) {
                    pendingWalkQueue.clear()
                    pendingWalkQueue.addAll(pendingWalks.drop(1))
                    startExport(pendingWalks.first(), shareOnly = false)
                }
            }
        }
    }

    private fun startExport(workout: WorkoutSummary, shareOnly: Boolean) {
        if (!uiState.templates.isReady) {
            lifecycleScope.launch {
                snackbarHostState.showSnackbar("Select at least one Venu 2 watch template first")
            }
            return
        }
        if (!shareOnly && !garminAuth.isSignedIn()) {
            pendingUploadAfterLogin = workout
            showGarminLogin = true
            return
        }
        if (workout.sport.moving && workout.needsRouteConsent) {
            routeConsentWorkout = workout
            routeConsentShareOnly = shareOnly
            requestRouteLauncher.launch(workout.id)
        } else {
            buildAndDeliver(workout, consentedRoute = null, shareOnly = shareOnly)
        }
    }

    private fun buildAndDeliver(
        workout: WorkoutSummary,
        consentedRoute: ExerciseRoute?,
        shareOnly: Boolean,
    ) {
        lifecycleScope.launch {
            uiState = uiState.copy(busyWorkoutId = workout.id, busyLabel = "Building FIT...")
            try {
                val builtBundle = withContext(Dispatchers.IO) {
                    var session = hcRepo.loadSessionData(workout, consentedRoute)
                    var customName: String? = null
                    var liftosaurSetsCount = 0
                    if (!session.sport.moving && liftosaur.isConfigured()) {
                        val match = liftosaur.findMatchForWorkout(session.startSec, session.endSec)
                        if (match != null) {
                            if (match.sets.isNotEmpty()) {
                                session = session.copy(sets = match.sets)
                                liftosaurSetsCount = match.sets.size
                            }
                            customName = match.activityName
                        }
                    }

                    val tStatus = templateStore.status()
                    val primary = if (session.sport.moving) {
                        tStatus.walk ?: tStatus.strength
                    } else {
                        tStatus.strength ?: tStatus.walk
                    } ?: error("No watch template installed")
                    val fallback = if (session.sport.moving) tStatus.strength else tStatus.walk

                    val built = FitBuilder.build(
                        session = session,
                        templateBytes = primary.file.readBytes(),
                        tizFallbackTemplateBytes = fallback?.file?.readBytes(),
                        customExerciseMap = mappingStore.toResolverMap(),
                    )
                    val crcOk = com.flexingg.wearosgarmin.fit.readFit(built.bytes).crcOk
                    debugLog.log(
                        "BUILD",
                        "sport=${session.sport.key} tpl=${primary.file.name} bytes=${built.bytes.size} crc=$crcOk " +
                            "recs=${built.recordCount} hr=${built.hrSamples} sets=${built.setCount} " +
                            "liftosaur=$liftosaurSetsCount name=${customName ?: "-"}"
                    )

                    val exportsDir = File(filesDir, "exports").apply { mkdirs() }
                    val stamp = Instant.ofEpochMilli(workout.startEpochMs)
                        .atOffset(ZoneOffset.ofTotalSeconds(workout.utcOffsetSec))
                        .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm", Locale.US))
                    val name = "${session.sport.key}_${stamp}.fit"
                    val file = File(exportsDir, name)
                    file.writeBytes(built.bytes)

                    val detail = buildString {
                        if (session.sport.moving) {
                            append(String.format(Locale.US, "%.2f km, ", built.distanceMeters / 1000.0))
                        }
                        if (liftosaurSetsCount > 0) {
                            append("$liftosaurSetsCount sets, ")
                        }
                        append("${built.hrSamples} HR pts")
                    }
                    BuiltBundle(name, built.bytes, file, customName, detail)
                }

                if (shareOnly) {
                    val uri = FileProvider.getUriForFile(
                        this@MainActivity,
                        "${packageName}.fileprovider",
                        builtBundle.file
                    )
                    autoSyncPrefs.markExported(workout.id)
                    shareFitUri(uri, builtBundle.fileName)
                    refreshAll()
                    return@launch
                }

                uiState = uiState.copy(busyLabel = "Uploading...")
                val startSec = workout.startEpochMs / 1000L
                val uploadRes = withContext(Dispatchers.IO) {
                    garminAuth.uploadFit(
                        fitBytes = builtBundle.bytes,
                        fileName = builtBundle.fileName,
                        customActivityName = builtBundle.customName,
                        startEpochSec = startSec,
                    )
                }
                uiState = uiState.copy(debugLogs = debugLog.getLines())
                when (uploadRes) {
                    is GarminUploadResult.Success -> {
                        autoSyncPrefs.markExported(workout.id)
                        refreshAll()
                        val titlePart = uploadRes.renamedTo?.let { "\"$it\"" } ?: builtBundle.fileName
                        snackbarHostState.showSnackbar("Uploaded $titlePart (${builtBundle.detail}) ✓")
                    }
                    is GarminUploadResult.Duplicate -> {
                        autoSyncPrefs.markExported(workout.id)
                        refreshAll()
                        snackbarHostState.showSnackbar("Already in Garmin Connect (duplicate)")
                    }
                    is GarminUploadResult.AuthRequired -> {
                        pendingWalkQueue.clear()
                        uiState = uiState.copy(garminSignedIn = false)
                        pendingUploadAfterLogin = workout
                        showGarminLogin = true
                        snackbarHostState.showSnackbar(uploadRes.reason)
                    }
                    is GarminUploadResult.Error -> {
                        pendingWalkQueue.clear()
                        snackbarHostState.showSnackbar(uploadRes.message)
                    }
                }
            } catch (e: Exception) {
                pendingWalkQueue.clear()
                debugLog.log("ERROR", "buildAndDeliver: ${e.message}")
                uiState = uiState.copy(debugLogs = debugLog.getLines())
                snackbarHostState.showSnackbar("Failed: ${e.message}")
            } finally {
                uiState = uiState.copy(busyWorkoutId = null)
                val nextWalk = pendingWalkQueue.removeFirstOrNull()
                if (nextWalk != null) {
                    startExport(nextWalk, shareOnly = false)
                }
            }
        }
    }

    private fun shareFitUri(uri: Uri, fileName: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share $fileName"))
    }

    private data class BuiltBundle(
        val fileName: String,
        val bytes: ByteArray,
        val file: File,
        val customName: String?,
        val detail: String,
    )
}
