package com.readmaster.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.readmaster.app.data.db.ReadMasterDatabase
import com.readmaster.app.data.model.DocumentEntity
import com.readmaster.app.data.sync.DriveAuthOutcome
import com.readmaster.app.data.sync.DriveSyncEngine
import com.readmaster.app.data.sync.GoogleAccountProfile
import com.readmaster.app.data.sync.GoogleAuthManager
import com.readmaster.app.data.sync.InkflowSyncEngine
import com.readmaster.app.data.sync.InkflowUnauthorizedException
import com.readmaster.app.speech.TtsManager
import com.readmaster.app.ui.library.LibraryScreen
import com.readmaster.app.ui.reader.ReaderScreen
import com.readmaster.app.ui.theme.AppThemeMode
import com.readmaster.app.ui.theme.DailyLogoManager
import com.readmaster.app.ui.theme.PageLoftLogoVariant
import com.readmaster.app.ui.theme.ReadMasterTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var ttsManager: TtsManager
    private lateinit var database: ReadMasterDatabase

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val params = window.attributes
        params.preferredRefreshRate = 144.0f
        window.attributes = params

        database = ReadMasterDatabase.getDatabase(this)
        ttsManager = TtsManager(this)
        DailyLogoManager.scheduleDailyRotation(this)

        setContent {
            val context = LocalContext.current
            var themeMode by remember { mutableStateOf(AppThemeMode.load(context)) }
            var autoRotateLogo by remember { mutableStateOf(DailyLogoManager.isAutoRotateEnabled(context)) }
            var activeLogoVariant by remember { mutableStateOf(DailyLogoManager.resolveActiveVariant(context)) }

            ReadMasterTheme(themeMode = themeMode) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ReadMasterApp(
                        database = database,
                        ttsManager = ttsManager,
                        themeMode = themeMode,
                        onThemeModeChange = { next ->
                            themeMode = next
                            AppThemeMode.save(context, next)
                        },
                        activeLogoVariant = activeLogoVariant,
                        autoRotateLogo = autoRotateLogo,
                        onToggleAutoRotateLogo = { enabled ->
                            autoRotateLogo = enabled
                            DailyLogoManager.setAutoRotateEnabled(context, enabled)
                            activeLogoVariant = DailyLogoManager.resolveActiveVariant(context)
                        },
                        onSelectManualLogo = { chosen ->
                            autoRotateLogo = false
                            DailyLogoManager.setManualVariant(context, chosen)
                            activeLogoVariant = chosen
                        }
                    )
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            runCatching { DailyLogoManager.applyLauncherIcon(applicationContext) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        ttsManager.shutdown()
    }
}

@Composable
fun ReadMasterApp(
    database: ReadMasterDatabase,
    ttsManager: TtsManager,
    themeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    activeLogoVariant: PageLoftLogoVariant,
    autoRotateLogo: Boolean,
    onToggleAutoRotateLogo: (Boolean) -> Unit,
    onSelectManualLogo: (PageLoftLogoVariant) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("lipi_reading_prefs", Context.MODE_PRIVATE) }

    var currentDocument by remember { mutableStateOf<DocumentEntity?>(null) }

    // Google Account & Drive Sync State
    var signedInProfile by remember { mutableStateOf<GoogleAccountProfile?>(GoogleAuthManager.getSignedInProfile(context)) }
    var isSyncing by remember { mutableStateOf(false) }
    var syncStatusText by remember { mutableStateOf("") }
    var lastSyncTimeMs by remember { mutableLongStateOf(GoogleAuthManager.getLastSyncTimeMs(context)) }
    var pendingSyncAfterConsent by remember { mutableStateOf(false) }
    var pendingDownloadDocAfterConsent by remember { mutableStateOf<DocumentEntity?>(null) }

    val docDao = database.documentDao()
    val folderDao = database.folderDao()
    val vocabDao = database.vocabularyDao()

    suspend fun openDocumentWithProgress(openedDoc: DocumentEntity) {
        withContext(Dispatchers.IO) {
            val freshDoc = docDao.getDocumentById(openedDoc.id) ?: openedDoc
            val isResumeEnabled = prefs.getBoolean("pref_resume_reading_enabled", true)
            val targetPage = if (isResumeEnabled) {
                val savedPage = prefs.getInt("last_page_${freshDoc.id}", freshDoc.lastPage)
                savedPage.coerceIn(0, (freshDoc.pageCount - 1).coerceAtLeast(0))
            } else {
                0
            }
            val targetDoc = freshDoc.copy(lastPage = targetPage)
            prefs.edit()
                .putString("last_opened_doc_id", targetDoc.id)
                .putString("last_active_screen", "READER")
                .apply()
            withContext(Dispatchers.Main) {
                currentDocument = targetDoc
            }
        }
    }

    suspend fun executeSyncWithToken(token: String, docToDownloadAndOpen: DocumentEntity? = null) {
        isSyncing = true
        try {
            if (docToDownloadAndOpen != null) {
                syncStatusText = "Downloading ${docToDownloadAndOpen.title} from Google Drive..."
                val downloaded = DriveSyncEngine.downloadSingleDocumentPdf(context, database, token, docToDownloadAndOpen)
                isSyncing = false
                if (downloaded != null) {
                    syncStatusText = "Downloaded ${docToDownloadAndOpen.title}"
                    val refreshed = docDao.getDocumentById(docToDownloadAndOpen.id) ?: docToDownloadAndOpen.copy(uriString = downloaded.absolutePath, localCached = true)
                    openDocumentWithProgress(refreshed)
                } else {
                    syncStatusText = "Book file was not found in Google Drive."
                    android.widget.Toast.makeText(context, syncStatusText, android.widget.Toast.LENGTH_LONG).show()
                }
            } else {
                val summary = DriveSyncEngine.performFullSync(
                    context = context,
                    database = database,
                    accessToken = token,
                    onStatus = { status -> syncStatusText = status }
                )

                var inkflowText = ""
                val freshIdToken = GoogleAuthManager.getFreshIdToken(context)
                if (!freshIdToken.isNullOrBlank()) {
                    try {
                        val inf = InkflowSyncEngine.syncInkflowToPageLoft(
                            context = context,
                            database = database,
                            idToken = freshIdToken,
                            onStatus = { status -> syncStatusText = status }
                        )
                        if (inf.totalNotebooks > 0) {
                            inkflowText = " • Inkflow: ${inf.totalNotebooks} PDF(s)"
                        }
                    } catch (_: InkflowUnauthorizedException) {
                        // Ignore cleanly if user email is not allowlisted in Inkflow Worker
                    } catch (infErr: Exception) {
                        syncStatusText = "Drive OK; Inkflow: ${infErr.localizedMessage ?: "sync skipped"}"
                    }
                }

                lastSyncTimeMs = summary.timestampMs
                syncStatusText = "Synced ${summary.totalDocs} books, ${summary.totalFolders} folders$inkflowText"
                isSyncing = false
            }
        } catch (e: Exception) {
            isSyncing = false
            syncStatusText = e.localizedMessage ?: "Sync error"
            android.widget.Toast.makeText(context, "Drive Sync: $syncStatusText", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        val outcome = GoogleAuthManager.extractTokenFromConsentResult(context, res.resultCode, res.data)
        when (outcome) {
            is DriveAuthOutcome.Token -> {
                val docPending = pendingDownloadDocAfterConsent
                pendingDownloadDocAfterConsent = null
                pendingSyncAfterConsent = false
                scope.launch { executeSyncWithToken(outcome.accessToken, docPending) }
            }
            is DriveAuthOutcome.Error -> {
                pendingSyncAfterConsent = false
                pendingDownloadDocAfterConsent = null
                isSyncing = false
                syncStatusText = outcome.message
                android.widget.Toast.makeText(context, outcome.message, android.widget.Toast.LENGTH_LONG).show()
            }
            is DriveAuthOutcome.NeedsConsent -> Unit
        }
    }

    fun startDriveSync(allowInteractiveConsent: Boolean, docToDownloadAndOpen: DocumentEntity? = null) {
        val profile = signedInProfile ?: return
        if (isSyncing) return
        scope.launch {
            isSyncing = true
            syncStatusText = "Authorizing Google Drive..."
            when (val auth = GoogleAuthManager.requestDriveToken(context, profile.email)) {
                is DriveAuthOutcome.Token -> {
                    executeSyncWithToken(auth.accessToken, docToDownloadAndOpen)
                }
                is DriveAuthOutcome.NeedsConsent -> {
                    isSyncing = false
                    if (allowInteractiveConsent) {
                        pendingSyncAfterConsent = (docToDownloadAndOpen == null)
                        pendingDownloadDocAfterConsent = docToDownloadAndOpen
                        driveConsentLauncher.launch(IntentSenderRequest.Builder(auth.pendingIntent).build())
                    } else {
                        syncStatusText = "Tap Sync Now to grant Google Drive permission"
                    }
                }
                is DriveAuthOutcome.Error -> {
                    isSyncing = false
                    syncStatusText = auth.message
                    if (allowInteractiveConsent) {
                        android.widget.Toast.makeText(context, auth.message, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    // Auto-restore reading session + run initial Drive auto-sync if signed in
    LaunchedEffect(Unit) {
        val lastScreen = prefs.getString("last_active_screen", "LIBRARY")
        val lastOpenedId = prefs.getString("last_opened_doc_id", null)
        if (lastScreen == "READER" && lastOpenedId != null && currentDocument == null) {
            withContext(Dispatchers.IO) {
                val savedDoc = docDao.getDocumentById(lastOpenedId)
                if (savedDoc != null && savedDoc.localCached) {
                    val isResumeEnabled = prefs.getBoolean("pref_resume_reading_enabled", true)
                    val targetPage = if (isResumeEnabled) {
                        val savedPage = prefs.getInt("last_page_${savedDoc.id}", savedDoc.lastPage)
                        savedPage.coerceIn(0, (savedDoc.pageCount - 1).coerceAtLeast(0))
                    } else {
                        0
                    }
                    val syncedDoc = savedDoc.copy(lastPage = targetPage)
                    withContext(Dispatchers.Main) {
                        currentDocument = syncedDoc
                    }
                }
            }
        }

        if (signedInProfile != null && GoogleAuthManager.isAutoSyncEnabled(context)) {
            startDriveSync(allowInteractiveConsent = false)
        }
    }

    val doc = currentDocument
    if (doc == null) {
        LibraryScreen(
            documentDao = docDao,
            folderDao = folderDao,
            vocabularyDao = vocabDao,
            ttsManager = ttsManager,
            themeMode = themeMode,
            onThemeModeChange = onThemeModeChange,
            activeLogoVariant = activeLogoVariant,
            autoRotateLogo = autoRotateLogo,
            onToggleAutoRotateLogo = onToggleAutoRotateLogo,
            onSelectManualLogo = onSelectManualLogo,
            signedInProfile = signedInProfile,
            isSyncing = isSyncing,
            syncStatusText = syncStatusText,
            lastSyncTimeMs = lastSyncTimeMs,
            onSignInGoogle = {
                scope.launch {
                    when (val outcome = GoogleAuthManager.signInWithGoogle(context)) {
                        is com.readmaster.app.data.sync.GoogleSignInOutcome.Success -> {
                            signedInProfile = outcome.profile
                            android.widget.Toast.makeText(
                                context,
                                "Signed in as ${outcome.profile.email}",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            startDriveSync(allowInteractiveConsent = true)
                        }
                        is com.readmaster.app.data.sync.GoogleSignInOutcome.Error -> {
                            syncStatusText = outcome.message
                            android.widget.Toast.makeText(context, outcome.message, android.widget.Toast.LENGTH_LONG).show()
                        }
                        is com.readmaster.app.data.sync.GoogleSignInOutcome.Cancelled -> Unit
                    }
                }
            },
            onTriggerSync = { startDriveSync(allowInteractiveConsent = true) },
            onSignOutGoogle = {
                scope.launch {
                    GoogleAuthManager.signOut(context)
                    signedInProfile = null
                    syncStatusText = ""
                    android.widget.Toast.makeText(context, "Switched to Local-Only Mode", android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            onOpenDocument = { openedDoc ->
                scope.launch {
                    if (!openedDoc.localCached) {
                        if (signedInProfile != null) {
                            startDriveSync(allowInteractiveConsent = true, docToDownloadAndOpen = openedDoc)
                        } else {
                            android.widget.Toast.makeText(
                                context,
                                "Sign in with Google to download this synced book.",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    } else {
                        openDocumentWithProgress(openedDoc)
                    }
                }
            }
        )
    } else {
        ReaderScreen(
            document = doc,
            ttsManager = ttsManager,
            themeMode = themeMode,
            onThemeModeChange = onThemeModeChange,
            onSaveVocab = { vocab ->
                scope.launch(Dispatchers.IO) {
                    val keyed = vocab.copy(
                        syncKey = DriveSyncEngine.deriveVocabSyncKey(vocab),
                        updatedAt = System.currentTimeMillis()
                    )
                    vocabDao.insert(keyed)
                }
            },
            onUpdateDocProgress = { page ->
                val now = System.currentTimeMillis()
                currentDocument = currentDocument?.copy(lastPage = page, lastReadTime = now, updatedAt = now)
                prefs.edit()
                    .putInt("last_page_${doc.id}", page)
                    .apply()
                scope.launch(Dispatchers.IO) {
                    docDao.updatePageProgress(doc.id, page, now)
                }
            },
            onBackClick = {
                prefs.edit()
                    .remove("last_opened_doc_id")
                    .putString("last_active_screen", "LIBRARY")
                    .apply()
                currentDocument = null
                if (signedInProfile != null && GoogleAuthManager.isAutoSyncEnabled(context)) {
                    startDriveSync(allowInteractiveConsent = false)
                }
            }
        )
    }
}
