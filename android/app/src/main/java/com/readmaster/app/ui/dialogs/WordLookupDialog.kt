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
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.readmaster.app.data.dictionary.VocabEntry

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WordLookupDialog(
    vocabEntry: VocabEntry,
    isLoading: Boolean = false,
    onSpeak: (String) -> Unit,
    onSaveWord: (VocabEntry) -> Unit,
    onDismiss: () -> Unit
) {
    val isSentence = vocabEntry.senses.firstOrNull()?.partOfSpeech == "sentence" || vocabEntry.word.trim().contains(' ')
    // 0: English, 1: Hindi, 2: Nepali, 3: Combined (Default to Combined for sentences so translations show immediately)
    var selectedTab by remember(vocabEntry.word, isSentence) { mutableIntStateOf(if (isSentence) 3 else 0) }
    var isSaved by remember(vocabEntry.word) { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = true)
    ) {
        // Lighten the window dim slightly so the ~11% liquid glass translucency lets soft contours show safely
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.setDimAmount(0.36f)
        }

        val outerShape = RoundedCornerShape(22.dp)
        // ~11% transparency (0.89f opacity) dark liquid-glass gradient keeping text clarity razor sharp
        val liquidGlassBrush = Brush.verticalGradient(
            colors = listOf(
                Color(0xFF1D222D).copy(alpha = 0.89f),
                Color(0xFF151821).copy(alpha = 0.88f)
            )
        )
        val glassBorderBrush = Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.26f),
                Color(0xFF6366F1).copy(alpha = 0.28f),
                Color.White.copy(alpha = 0.12f)
            )
        )

        Surface(
            shape = outerShape,
            color = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .clip(outerShape)
                .background(brush = liquidGlassBrush, shape = outerShape)
                .border(width = 1.25.dp, brush = glassBorderBrush, shape = outerShape)
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Top Bar: Word/Sentence + distinctly spaced Audio & Copy circular buttons + Close
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = vocabEntry.word,
                            fontSize = if (isSentence || vocabEntry.word.length > 30) 15.sp else 22.sp,
                            lineHeight = if (isSentence) 21.sp else 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = if (isSentence) 10 else 3,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        // Use exact-size Box circles instead of Material3 IconButton (avoids 48dp minimum touch target collision)
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF4F46E5))
                                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                                .clickable { onSpeak(vocabEntry.word) }
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = "Pronounce",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF1E293B))
                                .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                                .clickable {
                                    val hindi = vocabEntry.senses.firstOrNull()?.hindi?.joinToString(", ") ?: ""
                                    val nepali = vocabEntry.senses.firstOrNull()?.nepali?.joinToString(", ") ?: ""
                                    val textToCopy = "${vocabEntry.word}\nHindi: $hindi\nNepali: $nepali"
                                    clipboardManager.setText(AnnotatedString(textToCopy))
                                    android.widget.Toast.makeText(context, "Translation copied", android.widget.Toast.LENGTH_SHORT).show()
                                }
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Copy Translation",
                                tint = Color(0xFFE2E8F0),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable { onDismiss() }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = Color(0xFFCBD5E1),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                if (isLoading) {
                    Spacer(modifier = Modifier.height(10.dp))
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp)),
                        color = Color(0xFF818CF8),
                        trackColor = Color(0xFF242A38)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (isSentence) "Translating full sentence..." else "Fetching live dictionary & translation...",
                        fontSize = 12.sp,
                        color = Color(0xFFCBD5E1)
                    )
                }

                // Phonetics & Devanagari Pronunciation
                if (vocabEntry.phonetic.isNotBlank() || vocabEntry.devanagariPhonetic.isNotBlank()) {
                    FlowRow(
                        modifier = Modifier.padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (vocabEntry.phonetic.isNotBlank()) {
                            Text(
                                text = vocabEntry.phonetic,
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                        if (vocabEntry.devanagariPhonetic.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF312E81).copy(alpha = 0.92f))
                                    .border(1.dp, Color(0xFF4338CA), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = vocabEntry.devanagariPhonetic,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFE0E7FF)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 4 Classic Tabs: English, Hindi, Nepali, Combined
                val tabTitles = listOf("English 📖", "Hindi 🇮🇳", "Nepali 🇳🇵", "Combined 🌐")
                ScrollableTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = Color(0xFF0E1219).copy(alpha = 0.78f),
                    edgePadding = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                ) {
                    tabTitles.forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            text = {
                                Text(
                                    text = title,
                                    fontSize = 13.sp,
                                    fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selectedTab == index) Color(0xFFA5B4FC) else Color(0xFFCBD5E1)
                                )
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Content of Senses inside high-contrast frosted card (retains clarity with subtle glass border)
                vocabEntry.senses.forEach { sense ->
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF10141D).copy(alpha = 0.82f)),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.11f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            // Part of Speech Pill
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF312E81))
                                    .border(1.dp, Color(0xFF4338CA), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = sense.partOfSpeech.uppercase(),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFE0E7FF)
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            // --- TAB 0: ENGLISH DICTIONARY ---
                            if (selectedTab == 0 || selectedTab == 3) {
                                Text(
                                    text = "DEFINITION",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF94A3B8)
                                )
                                Text(
                                    text = sense.englishDefinition,
                                    fontSize = 15.sp,
                                    lineHeight = 21.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFFF8FAFC),
                                    modifier = Modifier.padding(top = 2.dp, bottom = 8.dp)
                                )

                                // Synonyms Section
                                if (sense.synonyms.isNotEmpty()) {
                                    Text(
                                        text = "SYNONYMS",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF38BDF8)
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                                    ) {
                                        sense.synonyms.distinct().forEach { syn ->
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(Color(0xFF0C4A6E))
                                                    .border(1.dp, Color(0xFF0284C7), RoundedCornerShape(16.dp))
                                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Text(
                                                    text = syn,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color(0xFFE0F2FE)
                                                )
                                            }
                                        }
                                    }
                                }

                                // Antonyms Section
                                if (sense.antonyms.isNotEmpty()) {
                                    Text(
                                        text = "ANTONYMS",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFF87171)
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                                    ) {
                                        sense.antonyms.distinct().forEach { ant ->
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(Color(0xFF450A0A))
                                                    .border(1.dp, Color(0xFFDC2626), RoundedCornerShape(16.dp))
                                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Text(
                                                    text = ant,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color(0xFFFEE2E2)
                                                )
                                            }
                                        }
                                    }
                                }

                                // Deduplicated Usage Examples
                                val allExamples = buildList {
                                    val first = sense.exampleSentence.trim()
                                    if (first.isNotBlank() && !first.equals(vocabEntry.word.trim(), ignoreCase = true)) {
                                        add(first)
                                    }
                                    sense.additionalExamples.forEach { ex ->
                                        val clean = ex.trim()
                                        if (clean.isNotBlank() && !clean.equals(vocabEntry.word.trim(), ignoreCase = true)) {
                                            add(clean)
                                        }
                                    }
                                }.distinctBy { it.lowercase() }

                                if (allExamples.isNotEmpty()) {
                                    Text(
                                        text = "EXAMPLES",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF94A3B8)
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    allExamples.forEach { ex ->
                                        Row(
                                            modifier = Modifier.padding(bottom = 4.dp),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            Text(
                                                text = "• ",
                                                fontSize = 13.sp,
                                                color = Color(0xFF818CF8),
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = "“$ex”",
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp,
                                                fontStyle = FontStyle.Italic,
                                                color = Color(0xFFE2E8F0)
                                            )
                                        }
                                    }
                                }
                            }

                            // --- TAB 1: HINDI TRANSLATION ---
                            if (selectedTab == 1 || selectedTab == 3) {
                                if (selectedTab == 3) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                                val hindiVal = sense.hindi.joinToString(", ")
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "HINDI TRANSLATION (हिन्दी अर्थ)",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFFB923C)
                                    )
                                    Text(
                                        text = "Copy",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFFA5B4FC),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                clipboardManager.setText(AnnotatedString(hindiVal))
                                                android.widget.Toast.makeText(context, "Hindi translation copied", android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = hindiVal,
                                    fontSize = 16.sp,
                                    lineHeight = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFFED7AA),
                                    modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
                                )
                                if (selectedTab == 1 && !isSentence && sense.exampleSentence.isNotBlank() &&
                                    !sense.exampleSentence.equals(vocabEntry.word.trim(), ignoreCase = true)
                                ) {
                                    Text(
                                        text = "“${sense.exampleSentence}”",
                                        fontSize = 13.sp,
                                        fontStyle = FontStyle.Italic,
                                        color = Color(0xFFE2E8F0),
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                            }

                            // --- TAB 2: NEPALI TRANSLATION ---
                            if (selectedTab == 2 || selectedTab == 3) {
                                if (selectedTab == 3) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                                val nepaliVal = sense.nepali.joinToString(", ")
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "NEPALI TRANSLATION (नेपाली अर्थ)",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFA78BFA)
                                    )
                                    Text(
                                        text = "Copy",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFFA5B4FC),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                clipboardManager.setText(AnnotatedString(nepaliVal))
                                                android.widget.Toast.makeText(context, "Nepali translation copied", android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = nepaliVal,
                                    fontSize = 16.sp,
                                    lineHeight = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFEDE9FE),
                                    modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
                                )
                                if (selectedTab == 2 && !isSentence && sense.exampleSentence.isNotBlank() &&
                                    !sense.exampleSentence.equals(vocabEntry.word.trim(), ignoreCase = true)
                                ) {
                                    Text(
                                        text = "“${sense.exampleSentence}”",
                                        fontSize = 13.sp,
                                        fontStyle = FontStyle.Italic,
                                        color = Color(0xFFE2E8F0),
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
                Spacer(modifier = Modifier.height(12.dp))

                // Bottom Action: Save to Notebook
                Button(
                    onClick = {
                        onSaveWord(vocabEntry)
                        isSaved = true
                    },
                    enabled = !isSaved,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isSaved) Color(0xFF059669) else Color(0xFF4F46E5),
                        disabledContainerColor = Color(0xFF059669)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.BookmarkAdd,
                        contentDescription = "Save",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isSaved) "Saved to Notebook ✓" else if (isSentence) "Save Sentence to Notebook" else "Save Word to Notebook",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
