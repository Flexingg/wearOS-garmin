package com.flexingg.wearosgarmin

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import com.flexingg.wearosgarmin.hc.WorkoutSummary
import com.flexingg.wearosgarmin.ui.GarminLoginScreen
import com.flexingg.wearosgarmin.ui.MainScreen
import com.flexingg.wearosgarmin.ui.MainUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var hcRepo: HealthConnectRepo
    private lateinit var templateStore: TemplateStore
    private lateinit var garminAuth: GarminAuthClient
    private val snackbarHostState = SnackbarHostState()

    private var uiState by mutableStateOf(MainUiState())
    private var showGarminLogin by mutableStateOf(false)
    private var pendingUploadAfterLogin: WorkoutSummary? = null

    private var routeConsentWorkout: WorkoutSummary? = null
    private var routeConsentShareOnly: Boolean = false

    private val prefs by lazy { getSharedPreferences("wearos_garmin", MODE_PRIVATE) }

    private val requestPermissionsLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { _ ->
        refreshAll()
    }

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
        hcRepo = HealthConnectRepo(this)
        templateStore = TemplateStore(this)
        garminAuth = GarminAuthClient(this)

        setContent {
            MaterialTheme {
                Surface {
                    if (showGarminLogin) {
                        GarminLoginScreen(
                            onTicketCaptured = { ticket -> handleServiceTicket(ticket) },
                            onClose = {
                                showGarminLogin = false
                                pendingUploadAfterLogin = null
                            },
                        )
                    } else {
                        MainScreen(
                            state = uiState,
                            snackbarHostState = snackbarHostState,
                            onPickTemplates = { pickTemplatesLauncher.launch(arrayOf("*/*")) },
                            onRequestPermissions = {
                                requestPermissionsLauncher.launch(hcRepo.requiredPermissions)
                            },
                            onSignInGarmin = { showGarminLogin = true },
                            onSignOutGarmin = {
                                garminAuth.signOut()
                                uiState = uiState.copy(garminSignedIn = false)
                                lifecycleScope.launch {
                                    snackbarHostState.showSnackbar("Signed out of Garmin Connect")
                                }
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

    override fun onResume() {
        super.onResume()
        refreshAll()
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
            val workouts = if (hasPerms) {
                try {
                    withContext(Dispatchers.IO) {
                        hcRepo.listRecentWorkouts(daysBack = 30, exportedIds = exportedIds())
                    }
                } catch (e: Exception) {
                    snackbarHostState.showSnackbar("Health Connect read failed: ${e.message}")
                    emptyList()
                }
            } else {
                emptyList()
            }
            uiState = uiState.copy(
                hcAvailability = avail,
                hasPermissions = hasPerms,
                templates = tplStatus,
                garminSignedIn = signedIn,
                workouts = workouts,
                isLoading = false,
            )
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
            uiState = uiState.copy(
                busyWorkoutId = workout.id,
                busyLabel = if (shareOnly) "Building FIT..." else "Building FIT...",
            )
            try {
                val (fileName, fitBytes, outFile, summary) = withContext(Dispatchers.IO) {
                    val session = hcRepo.loadSessionData(workout, consentedRoute)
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
                    )

                    val exportsDir = File(filesDir, "exports").apply { mkdirs() }
                    val stamp = Instant.ofEpochMilli(workout.startEpochMs)
                        .atOffset(ZoneOffset.ofTotalSeconds(workout.utcOffsetSec))
                        .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm", Locale.US))
                    val name = "${session.sport.key}_${stamp}.fit"
                    val file = File(exportsDir, name)
                    file.writeBytes(built.bytes)

                    val distText = if (session.sport.moving) {
                        String.format(Locale.US, "%.2f km, ", built.distanceMeters / 1000.0)
                    } else {
                        ""
                    }
                    Quad(name, built.bytes, file, "$distText${built.hrSamples} HR pts")
                }

                if (shareOnly) {
                    val uri = FileProvider.getUriForFile(this@MainActivity, "${packageName}.fileprovider", outFile)
                    markExported(workout.id)
                    shareFitUri(uri, fileName)
                    refreshAll()
                    return@launch
                }

                uiState = uiState.copy(busyLabel = "Uploading...")
                val uploadRes = withContext(Dispatchers.IO) {
                    garminAuth.uploadFit(fitBytes, fileName)
                }
                when (uploadRes) {
                    is GarminUploadResult.Success -> {
                        markExported(workout.id)
                        refreshAll()
                        snackbarHostState.showSnackbar("Uploaded $fileName ($summary) ✓")
                    }
                    is GarminUploadResult.Duplicate -> {
                        markExported(workout.id)
                        refreshAll()
                        snackbarHostState.showSnackbar("Already in Garmin Connect (duplicate)")
                    }
                    is GarminUploadResult.AuthRequired -> {
                        uiState = uiState.copy(garminSignedIn = false)
                        pendingUploadAfterLogin = workout
                        showGarminLogin = true
                        snackbarHostState.showSnackbar(uploadRes.reason)
                    }
                    is GarminUploadResult.Error -> {
                        snackbarHostState.showSnackbar(uploadRes.message)
                    }
                }
            } catch (e: Exception) {
                snackbarHostState.showSnackbar("Failed: ${e.message}")
            } finally {
                uiState = uiState.copy(busyWorkoutId = null)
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

    private fun exportedIds(): Set<String> =
        prefs.getStringSet("exported_ids", emptySet()).orEmpty()

    private fun markExported(id: String) {
        val updated = HashSet(exportedIds()).apply { add(id) }
        prefs.edit().putStringSet("exported_ids", updated).apply()
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
