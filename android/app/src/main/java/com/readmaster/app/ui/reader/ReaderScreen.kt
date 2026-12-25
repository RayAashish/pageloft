package com.readmaster.app.ui.reader

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.ShortText
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FirstPage
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.readmaster.app.engine.canvas.ReadingMode
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.readmaster.app.data.converter.DocumentConverterEngine
import com.readmaster.app.data.dictionary.BilingualDictionary
import com.readmaster.app.data.dictionary.VocabEntry
import com.readmaster.app.data.dictionary.VocabSense
import com.readmaster.app.data.model.DocumentEntity
import com.readmaster.app.data.model.VocabularyEntity
import com.readmaster.app.data.translation.TranslationService
import com.readmaster.app.engine.canvas.CanvasTool
import com.readmaster.app.engine.canvas.InkCanvasView
import com.readmaster.app.engine.pdf.PdfLinkTarget
import com.readmaster.app.engine.pdf.TextSelectionSpan
import com.readmaster.app.speech.TtsManager
import com.readmaster.app.ui.dialogs.ColorPickerDialog
import com.readmaster.app.ui.dialogs.ExportPdfDialog
import com.readmaster.app.ui.dialogs.WordLookupDialog
import com.readmaster.app.ui.theme.AppThemeMode
import com.readmaster.app.ui.theme.LocalPageLoftPalette
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    document: DocumentEntity,
    ttsManager: TtsManager,
    themeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onSaveVocab: (VocabularyEntity) -> Unit,
    onUpdateDocProgress: (page: Int) -> Unit,
    onBackClick: () -> Unit
) {
    val palette = LocalPageLoftPalette.current
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val screenWidthDp = configuration.screenWidthDp
    val isCompact = screenWidthDp < 600
    val isMedium = screenWidthDp in 600..839
    val isExpanded = screenWidthDp >= 840
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    // Canvas view reference
    var inkCanvasView: InkCanvasView? by remember { mutableStateOf(null) }

    val readingPrefs = remember { context.getSharedPreferences("lipi_reading_prefs", Context.MODE_PRIVATE) }
    var isResumeEnabled by remember {
        mutableStateOf(readingPrefs.getBoolean("pref_resume_reading_enabled", true))
    }

    // Persistent reading progress initialization (honoring the Resume vs Start from Page 1 setting)
    val savedPage = remember(document.id) {
        if (isResumeEnabled) {
            val prefPage = readingPrefs.getInt("last_page_${document.id}", -1)
            if (prefPage in 0 until document.pageCount) prefPage else document.lastPage
        } else {
            0
        }
    }

    var currentPage by remember(document.id) { mutableIntStateOf(savedPage) }
    var totalPages by remember { mutableIntStateOf(document.pageCount.coerceAtLeast(1)) }
    var currentTool by remember { mutableStateOf(CanvasTool.BOOK) }
    var currentColor by remember { mutableIntStateOf(AndroidColor.parseColor("#111318")) }
    var currentWidth by remember { mutableFloatStateOf(1.6f) }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    var isZenMode by remember { mutableStateOf(false) }
    var isPalmFilterActive by remember { mutableStateOf(true) }
    var readingMode by remember { mutableStateOf(ReadingMode.BOOK_FLIP) }
    var isFixedScreen by remember { mutableStateOf(false) }
    var hasLassoSelection by remember { mutableStateOf(false) }
    var showLassoColorPicker by remember { mutableStateOf(false) }
    var lastBackPressTime by remember { mutableStateOf(0L) }

    // One-time Book Mode Reading Hint
    var hasShownBookHint by rememberSaveable {
        mutableStateOf(readingPrefs.getBoolean("has_shown_book_mode_hint", false))
    }

    LaunchedEffect(currentTool) {
        if (currentTool == CanvasTool.BOOK && !hasShownBookHint) {
            hasShownBookHint = true
            readingPrefs.edit().putBoolean("has_shown_book_mode_hint", true).apply()
            android.widget.Toast.makeText(
                context,
                "Reading mode: pen is off. Select Pen to draw.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    // Lifecycle monitoring: save page and flush ink/highlighter annotations on pause/stop
    DisposableEffect(lifecycleOwner, document.id) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                inkCanvasView?.flushSave()
                readingPrefs.edit()
                    .putInt("last_page_${document.id}", currentPage)
                    .apply()
                onUpdateDocProgress(currentPage)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            inkCanvasView?.flushSave()
            readingPrefs.edit()
                .putInt("last_page_${document.id}", currentPage)
                .apply()
            // Do NOT write "last_opened_doc_id" here so exiting to library/folders stays in library/folders
        }
    }

    // Dialogs & Text Selection State
    val clipboardManager = LocalClipboardManager.current
    val density = LocalDensity.current
    var showColorStudio by remember { mutableStateOf(false) }
    var lookupEntry: VocabEntry? by remember { mutableStateOf(null) }
    var isTranslating by remember { mutableStateOf(false) }
    var activeTextSelection: TextSelectionSpan? by remember { mutableStateOf(null) }
    var selectionScreenRect: RectF? by remember { mutableStateOf(null) }
    var isDraggingSelection by remember { mutableStateOf(false) }
    var linkJumpBackPage by remember { mutableStateOf<Int?>(null) }
    var showJumpPageDialog by remember { mutableStateOf(false) }
    var showManualLookupDialog by remember { mutableStateOf(false) }
    var showExportPdfDialog by remember { mutableStateOf(false) }
    var manualWordInput by remember { mutableStateOf("") }

    LaunchedEffect(themeMode, inkCanvasView) {
        inkCanvasView?.themeMode = themeMode
    }

    fun launchTranslation(rawText: String) {
        val normalized = rawText.replace(Regex("\\s+"), " ").trim()
        if (normalized.isBlank()) return
        val isSentence = normalized.contains(' ')
        val cleanTarget = if (isSentence) {
            normalized
        } else {
            normalized.trim(
                '"', '\'', '.', ',', ';', ':', '?', '!',
                '(', ')', '[', ']', '{', '}', '“', '”', '‘', '’'
            ).ifBlank { normalized }
        }
        val offlineExact = if (!isSentence) BilingualDictionary.findExactHit(cleanTarget) else null
        lookupEntry = offlineExact ?: VocabEntry(
            word = cleanTarget,
            phonetic = if (isSentence) "" else "/$cleanTarget/",
            devanagariPhonetic = "",
            senses = listOf(
                VocabSense(
                    partOfSpeech = if (isSentence) "sentence" else "vocabulary term",
                    hindi = listOf("अनुवाद लोड हो रहा है..."),
                    nepali = listOf("अनुवाद लोड हुँदैछ..."),
                    englishDefinition = if (isSentence) "Translating full sentence..." else "Fetching live dictionary definition...",
                    exampleSentence = cleanTarget
                )
            )
        )
        isTranslating = true
        coroutineScope.launch {
            lookupEntry = TranslationService.translateText(cleanTarget)
            isTranslating = false
        }
    }

    // Defensive Back Handler: Prevents accidental system back gestures while swiping from kicking user out
    BackHandler {
        if (isZenMode) {
            isZenMode = false
        } else {
            val now = SystemClock.uptimeMillis()
            if (now - lastBackPressTime < 2500L) {
                onUpdateDocProgress(currentPage)
                onBackClick()
            } else {
                lastBackPressTime = now
                android.widget.Toast.makeText(
                    context,
                    "Swipe or press back again to exit document",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // Palette
    val colors = listOf(
        "#FFD600" to "Yellow",
        "#111318" to "Black",
        "#1E88E5" to "Blue",
        "#E53935" to "Red",
        "#43A047" to "Green",
        "#FB8C00" to "Orange"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.readerDeskBg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // TOP BAR (Hidden completely in Full Page / Zen Mode)
            AnimatedVisibility(
                visible = !isZenMode,
                enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
                exit = fadeOut() + slideOutVertically(targetOffsetY = { -it })
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 3.dp,
                    modifier = Modifier.statusBarsPadding()
                ) {
                    Column {
                        TopAppBar(
                            title = {
                                Text(
                                    text = document.title,
                                    fontSize = if (isCompact) 15.sp else 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            navigationIcon = {
                                IconButton(onClick = {
                                    onUpdateDocProgress(currentPage)
                                    onBackClick()
                                }) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            },
                            actions = {
                                // Resume Reading Mode Toggle Pill (Resume from last page vs Start over from Page 1)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isResumeEnabled) Color(0xFFDCFCE7) else Color(0xFFF1F5F9))
                                        .border(1.dp, if (isResumeEnabled) Color(0xFF86EFAC) else Color(0xFFCBD5E1), RoundedCornerShape(8.dp))
                                        .clickable {
                                            val newSetting = !isResumeEnabled
                                            isResumeEnabled = newSetting
                                            readingPrefs.edit().putBoolean("pref_resume_reading_enabled", newSetting).apply()
                                            android.widget.Toast.makeText(
                                                context,
                                                if (newSetting) "Resume mode ON: PDFs will open from your last read page"
                                                else "Start Over mode: PDFs will start from Page 1",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                        .padding(horizontal = if (isCompact) 6.dp else 8.dp, vertical = 5.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = if (isResumeEnabled) Icons.Default.AutoStories else Icons.Default.FirstPage,
                                            contentDescription = "Resume Mode",
                                            tint = if (isResumeEnabled) Color(0xFF15803D) else Color(0xFF64748B),
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text(
                                            text = if (isCompact) (if (isResumeEnabled) "Resume" else "Page 1") else (if (isResumeEnabled) "Resume: ON" else "Start: Page 1"),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isResumeEnabled) Color(0xFF15803D) else Color(0xFF475569)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(if (isCompact) 2.dp else 6.dp))

                                // Theme Cycle Button (Light -> Dark -> Eye-Care)
                                IconButton(
                                    onClick = {
                                        val next = themeMode.next()
                                        onThemeModeChange(next)
                                        android.widget.Toast.makeText(
                                            context,
                                            "${next.label} Mode",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    modifier = if (isCompact) Modifier.size(34.dp) else Modifier
                                ) {
                                    Icon(
                                        imageVector = when (themeMode) {
                                            AppThemeMode.LIGHT -> Icons.Default.LightMode
                                            AppThemeMode.DARK -> Icons.Default.DarkMode
                                            AppThemeMode.READING -> Icons.Default.MenuBook
                                        },
                                        contentDescription = "Theme Mode",
                                        tint = palette.accent,
                                        modifier = Modifier.size(if (isCompact) 19.dp else 22.dp)
                                    )
                                }

                                // Download / Share Annotated PDF Button
                                IconButton(
                                    onClick = {
                                        inkCanvasView?.flushSave()
                                        showExportPdfDialog = true
                                    },
                                    modifier = if (isCompact) Modifier.size(34.dp) else Modifier
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = "Download or Share Annotated PDF",
                                        tint = palette.textPrimary,
                                        modifier = Modifier.size(if (isCompact) 19.dp else 22.dp)
                                    )
                                }

                                // Manual Word Lookup Button
                                IconButton(
                                    onClick = { showManualLookupDialog = true },
                                    modifier = if (isCompact) Modifier.size(34.dp) else Modifier
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Search,
                                        contentDescription = "Lookup Word",
                                        tint = Color(0xFF818CF8),
                                        modifier = Modifier.size(if (isCompact) 19.dp else 22.dp)
                                    )
                                }

                                // Full Page Mode Button
                                IconButton(
                                    onClick = { isZenMode = true },
                                    modifier = if (isCompact) Modifier.size(34.dp) else Modifier
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Fullscreen,
                                        contentDescription = "Full Page Mode",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(if (isCompact) 19.dp else 22.dp)
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            )
                        )

                        // Secondary Nav Toolbar (High-Contrast Page Navigation + Zoom & Fit)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = if (isCompact) 8.dp else 16.dp, vertical = if (isCompact) 4.dp else 6.dp)
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 10.dp)
                        ) {
                            // Page Navigation Pill (High contrast with crisp white text & chevrons)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF1E293B))
                                    .border(1.dp, Color(0xFF475569), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            ) {
                                IconButton(
                                    onClick = { inkCanvasView?.prevPage() },
                                    enabled = currentPage > 0,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ChevronLeft,
                                        contentDescription = "Previous Page",
                                        tint = if (currentPage > 0) Color.White else Color(0xFF64748B),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                Text(
                                    text = "Page ${currentPage + 1} / $totalPages",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier
                                        .clickable { showJumpPageDialog = true }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )

                                IconButton(
                                    onClick = { inkCanvasView?.nextPage() },
                                    enabled = currentPage < totalPages - 1,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ChevronRight,
                                        contentDescription = "Next Page",
                                        tint = if (currentPage < totalPages - 1) Color.White else Color(0xFF64748B),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            Spacer(modifier = Modifier.width(10.dp))

                            // Reading Mode Switch: Book Page Turn vs Continuous Vertical Scroll
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF1E293B))
                                    .border(1.dp, Color(0xFF475569), RoundedCornerShape(10.dp))
                                    .padding(2.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (readingMode == ReadingMode.BOOK_FLIP) Color(0xFF4F46E5) else Color.Transparent)
                                        .clickable {
                                            readingMode = ReadingMode.BOOK_FLIP
                                            inkCanvasView?.readingMode = ReadingMode.BOOK_FLIP
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "📖 Book",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (readingMode == ReadingMode.BOOK_FLIP) Color.White else Color(0xFFF1F5F9)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (readingMode == ReadingMode.CONTINUOUS_SCROLL) Color(0xFF4F46E5) else Color.Transparent)
                                        .clickable {
                                            readingMode = ReadingMode.CONTINUOUS_SCROLL
                                            inkCanvasView?.readingMode = ReadingMode.CONTINUOUS_SCROLL
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "📜 Scroll",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (readingMode == ReadingMode.CONTINUOUS_SCROLL) Color.White else Color(0xFFF1F5F9)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            // Fixed Screen Lock Toggle (Locks viewport bounds so page cannot drift or exceed screen)
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isFixedScreen) Color(0xFF059669) else Color(0xFF1E293B))
                                    .border(1.dp, if (isFixedScreen) Color(0xFF10B981) else Color(0xFF475569), RoundedCornerShape(10.dp))
                                    .clickable {
                                        isFixedScreen = !isFixedScreen
                                        inkCanvasView?.isFixedScreen = isFixedScreen
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = if (isFixedScreen) Icons.Default.Lock else Icons.Default.LockOpen,
                                        contentDescription = "Fixed Screen",
                                        tint = Color.White,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = if (isFixedScreen) "Fixed Screen ON" else "Fixed Screen",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            // Zoom & Fit Controls (High-contrast, bold buttons)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF1E293B))
                                    .border(1.dp, Color(0xFF475569), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                            ) {
                                IconButton(
                                    onClick = { inkCanvasView?.zoomOut() },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ZoomOut,
                                        contentDescription = "Zoom Out",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                Text(
                                    text = "Reset",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier
                                        .clickable { inkCanvasView?.resetZoom() }
                                        .padding(horizontal = 8.dp)
                                )

                                IconButton(
                                    onClick = { inkCanvasView?.zoomIn() },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ZoomIn,
                                        contentDescription = "Zoom In",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(0xFF2563EB))
                                        .clickable {
                                            val w = inkCanvasView?.width?.toFloat() ?: 1200f
                                            val h = inkCanvasView?.height?.toFloat() ?: 1600f
                                            inkCanvasView?.fitWidth(w, h)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = "Fit Width",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }

                                Spacer(modifier = Modifier.width(6.dp))

                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(0xFF4F46E5))
                                        .clickable {
                                            val w = inkCanvasView?.width?.toFloat() ?: 1200f
                                            val h = inkCanvasView?.height?.toFloat() ?: 1600f
                                            inkCanvasView?.fitPage(w, h)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = "Fit Page",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // CENTER CANVAS AREA (Occupies 100% full screen in Full Page Mode)
            var canvasBoxWidthPx by remember { mutableIntStateOf(0) }
            var canvasBoxHeightPx by remember { mutableIntStateOf(0) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(palette.readerDeskBg)
                    .onSizeChanged {
                        canvasBoxWidthPx = it.width
                        canvasBoxHeightPx = it.height
                    }
            ) {
                AndroidView(
                    factory = { ctx ->
                        InkCanvasView(ctx).apply {
                            inkCanvasView = this
                            this.themeMode = themeMode

                            // Open PDF Document using unified PdfPageEngine (local file, cached copy, or SAF fallback)
                            try {
                                val cachedLocal = DocumentConverterEngine.getLocalPdfFile(ctx, document.id)
                                when {
                                    cachedLocal.exists() && cachedLocal.length() > 0L -> {
                                        pageEngine.openPdf(cachedLocal)
                                    }
                                    document.uriString.startsWith("content://") -> {
                                        val uri = Uri.parse(document.uriString)
                                        context.contentResolver.openFileDescriptor(uri, "r")?.let { pfd ->
                                            pageEngine.openPdf(pfd)
                                        }
                                        pageEngine.loadPdfLinks {
                                            context.contentResolver.openInputStream(uri)
                                        }
                                    }
                                    else -> {
                                        val file = File(document.uriString)
                                        if (file.exists()) {
                                            pageEngine.openPdf(file)
                                        }
                                    }
                                }
                                if (pageEngine.pageCount > 0) {
                                    totalPages = pageEngine.pageCount
                                    setPdfPage(currentPage, fitToScreen = true)
                                }
                            } catch (e: Exception) {
                                e.printStackTrace()
                            }

                            currentTool = CanvasTool.BOOK
                            inkCanvasView?.activeTool = CanvasTool.BOOK
                            strokeColor = currentColor
                            strokeWidth = currentWidth
                            this.themeMode = themeMode
                            isFixedScreen = isFixedScreen
                            documentId = document.id

                            // Undo / Redo listener
                            onUndoRedoStateChanged = { u, r ->
                                canUndo = u
                                canRedo = r
                            }

                            // Lasso selection listener
                            onLassoSelectionChanged = { hasSel ->
                                hasLassoSelection = hasSel
                                if (!hasSel) showLassoColorPicker = false
                            }

                            // Page changed listener (swipes, buttons, links)
                            onPageChanged = { page ->
                                currentPage = page
                                onUpdateDocProgress(page)
                            }

                            // Non-blocking text selection listener with screen anchor rect (word / line / sentence)
                            onTextSelectionChanged = { span, rect, dragging ->
                                activeTextSelection = span
                                selectionScreenRect = rect
                                isDraggingSelection = dragging
                            }

                            // PDF hyperlink listener (TOC links, cross-references, web URLs)
                            onLinkActivated = { target ->
                                when (target) {
                                    is PdfLinkTarget.InternalPage -> {
                                        if (target.pageIndex in 0 until totalPages && target.pageIndex != currentPage) {
                                            linkJumpBackPage = currentPage
                                            setPdfPage(target.pageIndex, fitToScreen = (readingMode == ReadingMode.BOOK_FLIP))
                                            android.widget.Toast.makeText(
                                                context,
                                                "Jumped to Page ${target.pageIndex + 1}",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                    is PdfLinkTarget.ExternalUrl -> {
                                        try {
                                            val parsed = Uri.parse(target.uri)
                                            val scheme = parsed.scheme?.lowercase()
                                            if (scheme == "http" || scheme == "https" || scheme == "mailto") {
                                                val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                }
                                                context.startActivity(intent)
                                            }
                                        } catch (_: Exception) {
                                            android.widget.Toast.makeText(
                                                context,
                                                "Unable to open link",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            }

                            // Fallback word selection callback
                            onWordSelected = { rawWord, _, _ ->
                                launchTranslation(rawWord)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // QUICK RETURN PILL WHEN USER FOLLOWED AN INTERNAL PDF LINK (e.g. from Contents page)
                val returnPage = linkJumpBackPage
                androidx.compose.animation.AnimatedVisibility(
                    visible = returnPage != null && returnPage != currentPage,
                    enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
                    exit = fadeOut() + slideOutVertically(targetOffsetY = { -it }),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .then(if (isZenMode) Modifier.statusBarsPadding() else Modifier)
                        .padding(12.dp)
                ) {
                    if (returnPage != null) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xEE1E293B),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF4F46E5)),
                            shadowElevation = 8.dp
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable {
                                            inkCanvasView?.setPdfPage(returnPage, fitToScreen = (readingMode == ReadingMode.BOOK_FLIP))
                                            linkJumpBackPage = null
                                        }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back to link origin",
                                        tint = Color(0xFF818CF8),
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "Return to Page ${returnPage + 1}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss",
                                    tint = Color(0xFF94A3B8),
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .clickable { linkJumpBackPage = null }
                                )
                            }
                        }
                    }
                }

                // ANCHORED FLOATING TEXT SELECTION ACTION PILL
                // Positions directly above the selected word/range (flips below if near top) and clamps cleanly inside screen.
                val selectionSpan = activeTextSelection
                val selRect = selectionScreenRect
                if (selectionSpan != null && selRect != null && !isDraggingSelection && canvasBoxWidthPx > 0 && canvasBoxHeightPx > 0) {
                    var popupWidthPx by remember { mutableIntStateOf(0) }
                    var popupHeightPx by remember { mutableIntStateOf(0) }

                    val safeEdgePx = with(density) { 8.dp.roundToPx() }
                    val gapAbovePx = with(density) { 10.dp.roundToPx() }
                    val handleClearanceBelowPx = with(density) { 24.dp.roundToPx() }
                    val bottomReservePx = if (isZenMode) {
                        with(density) { 16.dp.roundToPx() }
                    } else {
                        with(density) { 96.dp.roundToPx() }
                    }
                    val maxPopupWidthDp = with(density) {
                        (canvasBoxWidthPx - safeEdgePx * 2).coerceAtLeast(160).toDp()
                    }

                    val selCenterX = ((selRect.left + selRect.right) * 0.5f).roundToInt()
                    val maxX = (canvasBoxWidthPx - popupWidthPx - safeEdgePx).coerceAtLeast(safeEdgePx)
                    val targetX = (selCenterX - popupWidthPx / 2).coerceIn(safeEdgePx, maxX)

                    val maxY = (canvasBoxHeightPx - bottomReservePx - popupHeightPx).coerceAtLeast(safeEdgePx)
                    val aboveY = (selRect.top - popupHeightPx - gapAbovePx).roundToInt()
                    val belowY = (selRect.bottom + handleClearanceBelowPx).roundToInt()
                    val targetY = if (aboveY >= safeEdgePx) {
                        aboveY.coerceAtMost(maxY)
                    } else if (belowY <= maxY) {
                        belowY
                    } else {
                        aboveY.coerceIn(safeEdgePx, maxY)
                    }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xF5161A23),
                        border = androidx.compose.foundation.BorderStroke(1.2.dp, Color(0xFF3B82F6)),
                        tonalElevation = 14.dp,
                        shadowElevation = 18.dp,
                        modifier = Modifier
                            .widthIn(max = maxPopupWidthDp)
                            .offset { IntOffset(targetX, targetY) }
                            .alpha(if (popupWidthPx > 0 && popupHeightPx > 0) 1f else 0f)
                            .onSizeChanged {
                                popupWidthPx = it.width
                                popupHeightPx = it.height
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            // Copy Selected Word / Line / Sentence
                            Button(
                                onClick = {
                                    clipboardManager.setText(AnnotatedString(selectionSpan.selectedText))
                                    android.widget.Toast.makeText(
                                        context,
                                        "Copied: ${selectionSpan.selectedText.take(40)}${if (selectionSpan.selectedText.length > 40) "…" else ""}",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                    inkCanvasView?.clearTextSelection()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669)),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(14.dp), tint = Color.White)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Copy", fontSize = 11.5.sp, color = Color.White, fontWeight = FontWeight.Bold)
                            }

                            // Expand Selection to Full Visual Line
                            Button(
                                onClick = { inkCanvasView?.expandSelectionToLine() },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155)),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ShortText, contentDescription = "Pick Line", modifier = Modifier.size(14.dp), tint = Color.White)
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("Line", fontSize = 11.5.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                            }

                            // Expand Selection to Complete Sentence
                            Button(
                                onClick = { inkCanvasView?.expandSelectionToSentence() },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155)),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = "Pick Sentence", modifier = Modifier.size(14.dp), tint = Color.White)
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("Sentence", fontSize = 11.5.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                            }

                            // Translate Selected Word / Line / Complete Sentence
                            Button(
                                onClick = { launchTranslation(selectionSpan.selectedText) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4F46E5)),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(Icons.Default.Translate, contentDescription = "Translate", modifier = Modifier.size(14.dp), tint = Color.White)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Translate", fontSize = 11.5.sp, color = Color.White, fontWeight = FontWeight.Bold)
                            }

                            // Pronounce / Read Aloud
                            IconButton(
                                onClick = { ttsManager.speak(selectionSpan.selectedText) },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "Speak Selection",
                                    tint = Color(0xFF93C5FD),
                                    modifier = Modifier.size(17.dp)
                                )
                            }

                            // Clear Selection
                            IconButton(
                                onClick = { inkCanvasView?.clearTextSelection() },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear Selection",
                                    tint = Color(0xFF94A3B8),
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }

                // FULL PAGE MODE: Top floating pill indicator with Exit button
                if (isZenMode) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = Color(0xDD1E1B4B),
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .statusBarsPadding()
                            .padding(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoStories,
                                contentDescription = null,
                                tint = Color(0xFFFBBF24),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Page ${currentPage + 1} / $totalPages",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { showJumpPageDialog = true }
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.2f))
                                    .clickable { isZenMode = false },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FullscreenExit,
                                    contentDescription = "Exit Full Page Mode",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // FLOATING LASSO ACTIONS BAR (Visible when Lasso tool has an active selection)
        AnimatedVisibility(
            visible = !isZenMode && currentTool == CanvasTool.LASSO && hasLassoSelection,
            enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 88.dp)
                .padding(horizontal = 16.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF1E222B),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF6366F1)),
                tonalElevation = 14.dp,
                shadowElevation = 18.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Delete Button
                    Button(
                        onClick = {
                            inkCanvasView?.deleteLassoSelection()
                            hasLassoSelection = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(16.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Delete", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    }

                    // Duplicate Button
                    Button(
                        onClick = { inkCanvasView?.duplicateLassoSelection() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669)),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Duplicate", modifier = Modifier.size(16.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Duplicate", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    }

                    // Color Button
                    Button(
                        onClick = { showLassoColorPicker = !showLassoColorPicker },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4F46E5)),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.Palette, contentDescription = "Change Color", modifier = Modifier.size(16.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Color", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    }

                    if (showLassoColorPicker) {
                        listOf("#111318", "#2563EB", "#DC2626", "#059669", "#D97706", "#7C3AED").forEach { hex ->
                            val c = AndroidColor.parseColor(hex)
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color(c))
                                    .border(1.5.dp, Color.White, CircleShape)
                                    .clickable {
                                        inkCanvasView?.changeLassoSelectionColor(c)
                                    }
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            inkCanvasView?.clearLassoSelection()
                            hasLassoSelection = false
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Deselect", tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // FLOATING INK & READING TOOLBAR (Bottom Center, High Contrast & Responsive clearance)
        AnimatedVisibility(
            visible = !isZenMode,
            enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (isCompact) 14.dp else 26.dp)
                .padding(horizontal = if (isCompact) 8.dp else 16.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(if (isCompact) 20.dp else 28.dp),
                color = Color(0xFF1E222B),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF333A48)),
                tonalElevation = 10.dp,
                shadowElevation = 14.dp
            ) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = if (isCompact) 6.dp else 10.dp, vertical = if (isCompact) 4.dp else 6.dp)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isCompact) 3.dp else 5.dp)
                ) {
                    // Tools: Book Read, Pen, Highlighter, Eraser, Lasso, Text Select / Copy / Translate
                    listOf(
                        Triple(CanvasTool.BOOK, Icons.Default.AutoStories, "Book"),
                        Triple(CanvasTool.PEN, Icons.Default.Edit, "Pen"),
                        Triple(CanvasTool.HIGHLIGHT, Icons.Default.Highlight, "Highlight"),
                        Triple(CanvasTool.ERASER, Icons.Default.CleaningServices, "Eraser"),
                        Triple(CanvasTool.LASSO, Icons.Default.CropFree, "Lasso"),
                        Triple(CanvasTool.TRANSLATE, Icons.Default.TextFields, "Select")
                    ).forEach { (tool, icon, label) ->
                        val isSelected = when (tool) {
                            CanvasTool.BOOK -> currentTool == CanvasTool.BOOK || currentTool == CanvasTool.BOOK_HIGHLIGHT
                            CanvasTool.HIGHLIGHT -> currentTool == CanvasTool.HIGHLIGHT || currentTool == CanvasTool.BOOK_HIGHLIGHT
                            else -> currentTool == tool
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(if (isCompact) 10.dp else 12.dp))
                                .background(
                                    if (isSelected) Color(0xFF4F46E5) else Color.Transparent
                                )
                                .border(
                                    width = if (isSelected) 1.5.dp else 0.dp,
                                    color = if (isSelected) Color(0xFF818CF8) else Color.Transparent,
                                    shape = RoundedCornerShape(if (isCompact) 10.dp else 12.dp)
                                )
                                .clickable {
                                    val nextTool: CanvasTool = when (tool) {
                                        CanvasTool.BOOK -> {
                                            when (currentTool) {
                                                CanvasTool.BOOK_HIGHLIGHT -> CanvasTool.HIGHLIGHT
                                                CanvasTool.HIGHLIGHT -> CanvasTool.BOOK_HIGHLIGHT
                                                CanvasTool.BOOK -> CanvasTool.BOOK
                                                else -> CanvasTool.BOOK
                                            }
                                        }
                                        CanvasTool.HIGHLIGHT -> {
                                            when (currentTool) {
                                                CanvasTool.BOOK_HIGHLIGHT -> CanvasTool.BOOK
                                                CanvasTool.BOOK -> CanvasTool.BOOK_HIGHLIGHT
                                                CanvasTool.HIGHLIGHT -> CanvasTool.BOOK_HIGHLIGHT
                                                else -> CanvasTool.HIGHLIGHT
                                            }
                                        }
                                        else -> tool
                                    }

                                    if (tool == CanvasTool.HIGHLIGHT || nextTool == CanvasTool.BOOK_HIGHLIGHT) {
                                        if (currentColor == AndroidColor.parseColor("#111318")) {
                                            currentColor = AndroidColor.parseColor("#FFD600")
                                            inkCanvasView?.strokeColor = currentColor
                                        }
                                        if (currentWidth < 8.0f) {
                                            currentWidth = 16.0f
                                            inkCanvasView?.strokeWidth = 16.0f
                                        }
                                    } else if (tool == CanvasTool.PEN) {
                                        if (currentColor == AndroidColor.parseColor("#FFD600")) {
                                            currentColor = AndroidColor.parseColor("#111318")
                                            inkCanvasView?.strokeColor = currentColor
                                        }
                                        if (currentWidth >= 8.0f) {
                                            currentWidth = 1.6f
                                            inkCanvasView?.strokeWidth = 1.6f
                                        }
                                    }

                                    currentTool = nextTool
                                    inkCanvasView?.activeTool = nextTool
                                }
                                .padding(horizontal = if (isCompact) 8.dp else 10.dp, vertical = if (isCompact) 5.dp else 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = label,
                                    tint = if (isSelected) Color.White else Color(0xFFE2E8F0),
                                    modifier = Modifier.size(if (isCompact) 16.dp else 18.dp)
                                )
                                Spacer(modifier = Modifier.width(if (isCompact) 3.dp else 4.dp))
                                Text(
                                    text = label,
                                    fontSize = if (isCompact) 11.5.sp else 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    color = if (isSelected) Color.White else Color(0xFFF8FAFC)
                                )
                            }
                        }
                    }

                    // Stroke Intensity / Thickness Presets (Visible when Pen or Highlighter or Book+Highlight is active)
                    val isHighlightMode = currentTool == CanvasTool.HIGHLIGHT || currentTool == CanvasTool.BOOK_HIGHLIGHT
                    val isPenMode = currentTool == CanvasTool.PEN
                    if (isPenMode || isHighlightMode) {
                        Spacer(modifier = Modifier.width(3.dp))
                        Box(modifier = Modifier.width(1.dp).height(20.dp).background(Color(0xFF475569)))
                        Spacer(modifier = Modifier.width(3.dp))

                        val widthPresets = if (isHighlightMode) {
                            listOf(
                                12.0f to "Fine",
                                16.0f to "Med",
                                22.0f to "Bold",
                                30.0f to "Thick"
                            )
                        } else {
                            listOf(
                                1.1f to "Fine",
                                1.6f to "Med",
                                2.5f to "Bold",
                                3.8f to "Thick"
                            )
                        }

                        widthPresets.forEach { (size, label) ->
                            val tolerance = if (isHighlightMode) 3.0f else 0.35f
                            val isSizeSelected = kotlin.math.abs(currentWidth - size) < tolerance
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSizeSelected) Color(0xFF4F46E5) else Color(0xFF1E293B))
                                    .border(
                                        1.dp,
                                        if (isSizeSelected) Color(0xFF818CF8) else Color(0xFF475569),
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        currentWidth = size
                                        inkCanvasView?.strokeWidth = size
                                    }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSizeSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    color = if (isSizeSelected) Color.White else Color(0xFFE2E8F0)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(4.dp))
                    Box(modifier = Modifier.width(1.dp).height(24.dp).background(Color(0xFF333A48)))
                    Spacer(modifier = Modifier.width(4.dp))

                    // Palm Rejection Badge (Moto Pad 70 Pro 144Hz Active) - Clickable Toggle
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isPalmFilterActive) Color(0xFF064E3B) else Color(0xFF334155))
                            .border(1.dp, if (isPalmFilterActive) Color(0xFF059669) else Color(0xFF64748B), RoundedCornerShape(8.dp))
                            .clickable {
                                isPalmFilterActive = !isPalmFilterActive
                                inkCanvasView?.isPalmFilterActive = isPalmFilterActive
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (isPalmFilterActive) Icons.Default.Security else Icons.Default.Edit,
                                contentDescription = null,
                                tint = if (isPalmFilterActive) Color(0xFF34D399) else Color(0xFFE2E8F0),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isPalmFilterActive) "Palm Filter ON" else "Draw with Finger",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isPalmFilterActive) Color(0xFF34D399) else Color(0xFFE2E8F0)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(4.dp))
                    Box(modifier = Modifier.width(1.dp).height(24.dp).background(Color(0xFF333A48)))
                    Spacer(modifier = Modifier.width(4.dp))

                    // Colors Palette & Spectrum Color Studio
                    colors.forEach { (hex, _) ->
                        val parsedColor = AndroidColor.parseColor(hex)
                        val isColorSelected = currentColor == parsedColor
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(parsedColor))
                                .border(
                                    width = if (isColorSelected) 2.5.dp else 0.dp,
                                    color = if (isColorSelected) Color.White else Color.Transparent,
                                    shape = CircleShape
                                )
                                .clickable {
                                    currentColor = parsedColor
                                    inkCanvasView?.strokeColor = parsedColor
                                }
                        )
                    }

                    // If custom color is picked, display it here
                    val isCustomColor = colors.none { AndroidColor.parseColor(it.first) == currentColor }
                    if (isCustomColor) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(currentColor))
                                .border(
                                    width = 2.5.dp,
                                    color = Color.White,
                                    shape = CircleShape
                                )
                        )
                    }

                    // Spectrum & Extended Palette Button
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.sweepGradient(
                                    listOf(
                                        Color(0xFFEF4444),
                                        Color(0xFFF59E0B),
                                        Color(0xFF10B981),
                                        Color(0xFF06B6D4),
                                        Color(0xFF3B82F6),
                                        Color(0xFF8B5CF6),
                                        Color(0xFFEC4899),
                                        Color(0xFFEF4444)
                                    )
                                )
                            )
                            .border(1.5.dp, Color.White, CircleShape)
                            .clickable { showColorStudio = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Palette,
                            contentDescription = "Color Studio",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))
                    Box(modifier = Modifier.width(1.dp).height(24.dp).background(Color(0xFF333A48)))
                    Spacer(modifier = Modifier.width(4.dp))

                    // Undo & Redo (High-contrast bright white when active)
                    IconButton(
                        onClick = { inkCanvasView?.undo() },
                        enabled = canUndo,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Undo,
                            contentDescription = "Undo",
                            tint = if (canUndo) Color.White else Color(0xFF52525B),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    IconButton(
                        onClick = { inkCanvasView?.redo() },
                        enabled = canRedo,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Redo,
                            contentDescription = "Redo",
                            tint = if (canRedo) Color.White else Color(0xFF52525B),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }

    // Export / Download / Share Annotated PDF Dialog
    if (showExportPdfDialog) {
        ExportPdfDialog(
            document = document,
            currentPageIndex = currentPage,
            includeCurrentPageOption = true,
            onDismiss = { showExportPdfDialog = false }
        )
    }

    // Color Studio Dialog (Extended Palette & RGB Spectrum)
    if (showColorStudio) {
        ColorPickerDialog(
            initialColor = currentColor,
            onColorSelected = { pickedColor ->
                currentColor = pickedColor
                inkCanvasView?.strokeColor = pickedColor
            },
            onDismiss = { showColorStudio = false }
        )
    }

    // Word & Sentence Lookup Translation Dialog
    lookupEntry?.let { entry ->
        WordLookupDialog(
            vocabEntry = entry,
            isLoading = isTranslating,
            onSpeak = { text -> ttsManager.speak(text) },
            onSaveWord = { vEntry ->
                val entity = VocabularyEntity(
                    word = vEntry.word,
                    phonetic = vEntry.phonetic,
                    devanagariPhonetic = vEntry.devanagariPhonetic,
                    hindiMeaning = vEntry.senses.firstOrNull()?.hindi?.joinToString(", ") ?: "",
                    nepaliMeaning = vEntry.senses.firstOrNull()?.nepali?.joinToString(", ") ?: "",
                    englishDefinition = vEntry.senses.firstOrNull()?.englishDefinition ?: "",
                    exampleSentence = vEntry.senses.firstOrNull()?.exampleSentence ?: "",
                    documentTitle = document.title,
                    pageNumber = currentPage + 1
                )
                onSaveVocab(entity)
            },
            onDismiss = {
                lookupEntry = null
                isTranslating = false
            }
        )
    }

    // Manual Word & Sentence Lookup Dialog (High-Contrast Theme)
    if (showManualLookupDialog) {
        Dialog(onDismissRequest = { showManualLookupDialog = false }) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF1E222B),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF333A48)),
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "Translate Word or Sentence",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = manualWordInput,
                        onValueChange = { manualWordInput = it },
                        label = { Text("Enter English word or entire sentence", color = Color(0xFF94A3B8)) },
                        placeholder = { Text("e.g. Inversion of Control, or full sentence...", color = Color(0xFF64748B)) },
                        maxLines = 4,
                        singleLine = false,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Color(0xFF6366F1),
                            unfocusedBorderColor = Color(0xFF475569)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { showManualLookupDialog = false }) {
                            Text("Cancel", color = Color(0xFF94A3B8))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = {
                                if (manualWordInput.isNotBlank()) {
                                    val textToLookup = manualWordInput.trim()
                                    showManualLookupDialog = false
                                    manualWordInput = ""
                                    launchTranslation(textToLookup)
                                }
                            }
                        ) {
                            Text("Translate & Look Up")
                        }
                    }
                }
            }
        }
    }

    // Jump to Page Dialog (High-Contrast Theme)
    if (showJumpPageDialog) {
        var pageInput by remember { mutableStateOf((currentPage + 1).toString()) }
        Dialog(onDismissRequest = { showJumpPageDialog = false }) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF1E222B),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF333A48)),
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "Jump to Page (1 - $totalPages)",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = pageInput,
                        onValueChange = { pageInput = it.filter { ch -> ch.isDigit() } },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Color(0xFF6366F1),
                            unfocusedBorderColor = Color(0xFF475569)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { showJumpPageDialog = false }) {
                            Text("Cancel", color = Color(0xFF94A3B8))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = {
                                val target = (pageInput.toIntOrNull() ?: 1) - 1
                                if (target in 0 until totalPages) {
                                    currentPage = target
                                    inkCanvasView?.setPdfPage(target)
                                    onUpdateDocProgress(target)
                                    showJumpPageDialog = false
                                }
                            }
                        ) {
                            Text("Go")
                        }
                    }
                }
            }
        }
    }
}
