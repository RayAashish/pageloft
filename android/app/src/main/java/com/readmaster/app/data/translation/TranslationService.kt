package com.readmaster.app.data.translation

import com.readmaster.app.data.dictionary.BilingualDictionary
import com.readmaster.app.data.dictionary.VocabEntry
import com.readmaster.app.data.dictionary.VocabSense
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray

/**
 * Intelligent online & offline translation engine.
 * Supports:
 * 1. Single-word deep lookup with IPA phonetics, definitions, synonyms, antonyms, and examples.
 * 2. Full-sentence and multi-line phrase translation (English to Hindi & Nepali) in parallel.
 * 3. Root-lemma enrichment across Google Dictionary (`md`/`ss`/`ex`), FreeDictionaryAPI, and Datamuse.
 * 4. Graceful offline fallback to embedded glossary without polluting cache.
 */
object TranslationService {

    private val cache = HashMap<String, VocabEntry>()
    private val htmlTagRegex = Regex("</?b>", RegexOption.IGNORE_CASE)

    internal data class GoogleTranslationData(
        val translation: String,
        val lemma: String = "",
        val partOfSpeech: String = "",
        val definition: String = "",
        val synonyms: List<String> = emptyList(),
        val examples: List<String> = emptyList()
    )

    internal data class DictData(
        val definition: String,
        val phonetic: String,
        val partOfSpeech: String,
        val examples: List<String>,
        val synonyms: List<String>,
        val antonyms: List<String>
    )

    suspend fun translateText(rawText: String): VocabEntry = withContext(Dispatchers.IO) {
        val normalized = rawText.replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty()) {
            return@withContext BilingualDictionary.lookup("")
        }

        val cacheKey = normalized.lowercase()
        synchronized(cache) {
            val cached = cache[cacheKey]
            if (cached != null) return@withContext cached
        }

        val isSentence = normalized.contains(' ')
        val lookupToken = if (isSentence) normalized else normalized.trim(
            '"', '\'', '.', ',', ';', ':', '?', '!', '(', ')', '[', ']', '{', '}', '“', '”', '‘', '’'
        ).ifBlank { normalized }

        val offlineHit = if (!isSentence) BilingualDictionary.findExactHit(lookupToken) else null
        val guessedStem = if (!isSentence) inferCandidateStem(lookupToken) else ""

        try {
            val (hiData, nepaliText, primaryDict, stemDict, datamuseAnts, datamuseSyns) = coroutineScope {
                val hiDeferred = async {
                    runCatching { fetchGoogleTranslation(lookupToken, "hi", includeLexicon = !isSentence) }
                        .getOrDefault(GoogleTranslationData(""))
                }
                val neDeferred = async {
                    runCatching { fetchGoogleTranslation(lookupToken, "ne", includeLexicon = false).translation }
                        .getOrDefault("")
                }
                val dictDeferred = async {
                    if (!isSentence) runCatching { fetchWordDefinition(lookupToken) }.getOrNull() else null
                }
                val stemDictDeferred = async {
                    if (!isSentence && guessedStem.isNotBlank() && !guessedStem.equals(lookupToken, ignoreCase = true)) {
                        runCatching { fetchWordDefinition(guessedStem) }.getOrNull()
                    } else null
                }
                val antTarget = if (guessedStem.isNotBlank()) guessedStem else lookupToken
                val antDeferred = async {
                    if (!isSentence) runCatching { fetchDatamuseWords(antTarget, "rel_ant", 6) }.getOrDefault(emptyList()) else emptyList()
                }
                val synDeferred = async {
                    if (!isSentence) runCatching { fetchDatamuseWords(antTarget, "rel_syn", 6) }.getOrDefault(emptyList()) else emptyList()
                }
                LexiconBundle(
                    hi = hiDeferred.await(),
                    ne = neDeferred.await(),
                    dict = dictDeferred.await(),
                    stemDict = stemDictDeferred.await(),
                    datamuseAnts = antDeferred.await(),
                    datamuseSyns = synDeferred.await()
                )
            }

            val hindiText = hiData.translation

            // Fetch lemma definition & relations if Google returned a cleaner root lemma different from lookupToken and guessedStem
            val hasDistinctLemma = !isSentence &&
                hiData.lemma.isNotBlank() &&
                !hiData.lemma.equals(lookupToken, ignoreCase = true) &&
                !hiData.lemma.equals(guessedStem, ignoreCase = true)

            val (extraLemmaDict, extraLemmaAnts, extraLemmaSyns) = if (hasDistinctLemma) {
                coroutineScope {
                    val dDef = async { runCatching { fetchWordDefinition(hiData.lemma) }.getOrNull() }
                    val aDef = async {
                        if (datamuseAnts.isEmpty()) runCatching { fetchDatamuseWords(hiData.lemma, "rel_ant", 6) }.getOrDefault(emptyList())
                        else emptyList()
                    }
                    val sDef = async {
                        if (datamuseSyns.size < 4) runCatching { fetchDatamuseWords(hiData.lemma, "rel_syn", 6) }.getOrDefault(emptyList())
                        else emptyList()
                    }
                    Triple(dDef.await(), aDef.await(), sDef.await())
                }
            } else {
                Triple(null, emptyList(), emptyList())
            }

            val mergedDict = mergeDictData(mergeDictData(primaryDict, stemDict), extraLemmaDict)

            // If all network calls returned empty (offline / unreachable), fall back safely without caching failure
            if (hindiText.isBlank() && nepaliText.isBlank() && mergedDict == null && hiData.definition.isBlank()) {
                return@withContext offlineHit ?: BilingualDictionary.lookup(lookupToken)
            }

            val offlineSense = offlineHit?.senses?.firstOrNull()
            val definition: String
            val phonetics: String
            val partOfSpeech: String
            val synonyms = LinkedHashSet<String>()
            val antonyms = LinkedHashSet<String>()
            val examples = LinkedHashSet<String>()

            if (!isSentence) {
                definition = mergedDict?.definition?.ifBlank { null }
                    ?: hiData.definition.ifBlank { null }
                    ?: offlineSense?.englishDefinition
                    ?: "Live translation retrieved for '$lookupToken'."

                phonetics = mergedDict?.phonetic?.ifBlank { null }
                    ?: offlineHit?.phonetic
                    ?: "/$lookupToken/"

                partOfSpeech = mergedDict?.partOfSpeech?.ifBlank { null }
                    ?: hiData.partOfSpeech.ifBlank { null }
                    ?: offlineSense?.partOfSpeech
                    ?: "vocabulary term"

                mergedDict?.synonyms?.forEach { synonyms.add(it) }
                hiData.synonyms.forEach { synonyms.add(it) }
                offlineSense?.synonyms?.forEach { synonyms.add(it) }
                if (synonyms.size < 4) {
                    datamuseSyns.forEach { synonyms.add(it) }
                    extraLemmaSyns.forEach { synonyms.add(it) }
                }

                mergedDict?.antonyms?.forEach { antonyms.add(it) }
                offlineSense?.antonyms?.forEach { antonyms.add(it) }
                datamuseAnts.forEach { antonyms.add(it) }
                extraLemmaAnts.forEach { antonyms.add(it) }

                mergedDict?.examples?.forEach { examples.add(it) }
                hiData.examples.forEach { examples.add(it) }
                offlineSense?.exampleSentence?.takeIf { it.isNotBlank() }?.let { examples.add(it) }
                offlineSense?.additionalExamples?.forEach { examples.add(it) }
            } else {
                definition = "Complete sentence translated into Hindi and Nepali."
                phonetics = ""
                partOfSpeech = "sentence"
                examples.add(lookupToken)
            }

            val finalHindi = if (hindiText.isNotBlank()) {
                listOf(hindiText)
            } else {
                offlineSense?.hindi ?: listOf("हिन्दी अनुवाद उपलब्ध नहीं है")
            }
            val finalNepali = if (nepaliText.isNotBlank()) {
                listOf(nepaliText)
            } else {
                offlineSense?.nepali ?: listOf("नेपाली अनुवाद उपलब्ध छैन")
            }

            val cleanExamples = examples
                .map { it.trim() }
                .filter { it.isNotBlank() && (isSentence || !it.equals(lookupToken, ignoreCase = true)) }
                .distinctBy { it.lowercase() }
                .take(5)

            val devanagariBadge = if (!isSentence) {
                hindiText.takeIf { it.length <= 24 } ?: hindiText.split(" ").firstOrNull().orEmpty()
            } else ""

            val entry = VocabEntry(
                word = lookupToken,
                phonetic = phonetics,
                devanagariPhonetic = devanagariBadge,
                isOfflineFallback = false,
                senses = listOf(
                    VocabSense(
                        partOfSpeech = partOfSpeech,
                        hindi = finalHindi,
                        nepali = finalNepali,
                        englishDefinition = definition,
                        exampleSentence = cleanExamples.firstOrNull() ?: "",
                        synonyms = synonyms.filter { !it.equals(lookupToken, ignoreCase = true) }.take(8),
                        antonyms = antonyms.filter { !it.equals(lookupToken, ignoreCase = true) }.take(6),
                        additionalExamples = cleanExamples.drop(1)
                    )
                )
            )

            // Only cache valid online results
            if (hindiText.isNotBlank() || nepaliText.isNotBlank()) {
                synchronized(cache) {
                    cache[cacheKey] = entry
                }
            }

            return@withContext entry
        } catch (_: Exception) {
            return@withContext offlineHit ?: BilingualDictionary.lookup(lookupToken)
        }
    }

    private data class LexiconBundle(
        val hi: GoogleTranslationData,
        val ne: String,
        val dict: DictData?,
        val stemDict: DictData?,
        val datamuseAnts: List<String>,
        val datamuseSyns: List<String>
    )

    internal fun inferCandidateStem(word: String): String {
        val clean = word.lowercase().replace(Regex("[^a-z]"), "")
        if (clean.length <= 4) return ""
        return when {
            clean.endsWith("ies") && clean.length > 5 -> clean.dropLast(3) + "y"
            clean.endsWith("ches") || clean.endsWith("shes") ||
                clean.endsWith("sses") || clean.endsWith("xes") || clean.endsWith("zes") -> clean.dropLast(2)
            clean.endsWith("s") && !clean.endsWith("ss") -> clean.dropLast(1)
            clean.endsWith("ied") && clean.length > 5 -> clean.dropLast(3) + "y"
            clean.endsWith("ed") && clean.length > 5 -> clean.dropLast(2)
            clean.endsWith("ing") && clean.length > 6 -> clean.dropLast(3)
            clean.endsWith("ly") && clean.length > 5 -> clean.dropLast(2)
            else -> ""
        }
    }

    internal fun mergeDictData(primary: DictData?, fallback: DictData?): DictData? {
        if (primary == null) return fallback
        if (fallback == null) return primary
        return DictData(
            definition = primary.definition.ifBlank { fallback.definition },
            phonetic = primary.phonetic.ifBlank { fallback.phonetic },
            partOfSpeech = primary.partOfSpeech.ifBlank { fallback.partOfSpeech },
            examples = (primary.examples + fallback.examples).distinctBy { it.lowercase() }.take(5),
            synonyms = (primary.synonyms + fallback.synonyms).distinct().take(8),
            antonyms = (primary.antonyms + fallback.antonyms).distinct().take(6)
        )
    }

    private fun fetchGoogleTranslation(
        text: String,
        targetLang: String,
        includeLexicon: Boolean
    ): GoogleTranslationData {
        val encoded = URLEncoder.encode(text, "UTF-8")
        val dtParams = if (includeLexicon) "dt=t&dt=ss&dt=md&dt=ex" else "dt=t"
        val urlStr = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&$dtParams&q=$encoded"
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 6000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Android; Mobile)")
        }

        try {
            if (conn.responseCode != 200) return GoogleTranslationData("")
            val jsonStr = conn.inputStream.bufferedReader().use { it.readText() }
            return parseGoogleResponse(jsonStr)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseGoogleResponse(jsonStr: String): GoogleTranslationData {
        val root = JSONArray(jsonStr)
        val parts = root.optJSONArray(0)
        val sb = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONArray(i) ?: continue
                val trans = part.optString(0, "")
                if (trans.isNotEmpty()) sb.append(trans)
            }
        }
        val translation = sb.toString().replace(Regex("\\s+"), " ").trim()

        var lemma = ""
        var pos = ""
        var definition = ""
        val synonyms = LinkedHashSet<String>()
        val examples = LinkedHashSet<String>()

        // dt=ss -> root[11]
        val ssArray = root.optJSONArray(11)
        if (ssArray != null) {
            for (p in 0 until ssArray.length()) {
                val posGroup = ssArray.optJSONArray(p) ?: continue
                if (pos.isBlank()) pos = posGroup.optString(0, "")
                if (lemma.isBlank()) lemma = posGroup.optString(2, "")
                val synGroups = posGroup.optJSONArray(1) ?: continue
                for (g in 0 until synGroups.length()) {
                    val bucket = synGroups.optJSONArray(g) ?: continue
                    val wordList = bucket.optJSONArray(0) ?: continue
                    for (w in 0 until wordList.length()) {
                        val syn = wordList.optString(w, "").trim()
                        if (syn.isNotBlank() && synonyms.size < 8) synonyms.add(syn)
                    }
                }
            }
        }

        // dt=md -> root[12]
        val mdArray = root.optJSONArray(12)
        if (mdArray != null) {
            for (p in 0 until mdArray.length()) {
                val posGroup = mdArray.optJSONArray(p) ?: continue
                if (pos.isBlank()) pos = posGroup.optString(0, "")
                if (lemma.isBlank()) lemma = posGroup.optString(2, "")
                val defs = posGroup.optJSONArray(1) ?: continue
                for (d in 0 until defs.length()) {
                    val defArr = defs.optJSONArray(d) ?: continue
                    if (definition.isBlank()) {
                        definition = defArr.optString(0, "").trim()
                    }
                    val mdEx = defArr.optString(2, "").replace(htmlTagRegex, "").trim()
                    if (mdEx.isNotBlank() && examples.size < 5) examples.add(mdEx)
                }
            }
        }

        // dt=ex -> root[13]
        val exWrapper = root.optJSONArray(13)?.optJSONArray(0)
        if (exWrapper != null) {
            for (i in 0 until exWrapper.length()) {
                val exArr = exWrapper.optJSONArray(i) ?: continue
                val exText = exArr.optString(0, "").replace(htmlTagRegex, "").trim()
                if (exText.isNotBlank() && examples.size < 5) examples.add(exText)
            }
        }

        return GoogleTranslationData(
            translation = translation,
            lemma = lemma,
            partOfSpeech = pos,
            definition = definition,
            synonyms = synonyms.toList(),
            examples = examples.toList()
        )
    }

    private fun fetchWordDefinition(word: String): DictData? {
        val clean = word.lowercase().replace(Regex("[^a-z]"), "")
        if (clean.isBlank()) return null
        val urlStr = "https://api.dictionaryapi.dev/api/v2/entries/en/$clean"
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4500
            readTimeout = 5000
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }

        try {
            if (conn.responseCode != 200) return null
            val jsonStr = conn.inputStream.bufferedReader().use { it.readText() }
            return parseDictionaryApiResponse(jsonStr)
        } catch (_: Exception) {
            return null
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseDictionaryApiResponse(jsonStr: String): DictData? {
        val root = JSONArray(jsonStr)
        if (root.length() == 0) return null

        var phonetic = ""
        var pos = ""
        var def = ""
        val examples = LinkedHashSet<String>()
        val syns = LinkedHashSet<String>()
        val ants = LinkedHashSet<String>()

        for (entryIdx in 0 until root.length()) {
            val entryObj = root.optJSONObject(entryIdx) ?: continue
            if (phonetic.isBlank()) {
                phonetic = entryObj.optString("phonetic", "")
                if (phonetic.isBlank()) {
                    val phoneticsArray = entryObj.optJSONArray("phonetics")
                    if (phoneticsArray != null) {
                        for (i in 0 until phoneticsArray.length()) {
                            val p = phoneticsArray.optJSONObject(i)?.optString("text", "") ?: ""
                            if (p.isNotBlank()) {
                                phonetic = p
                                break
                            }
                        }
                    }
                }
            }

            val meanings = entryObj.optJSONArray("meanings") ?: continue
            for (mIdx in 0 until meanings.length()) {
                val meaning = meanings.optJSONObject(mIdx) ?: continue
                if (pos.isBlank()) pos = meaning.optString("partOfSpeech", "")

                val synArray = meaning.optJSONArray("synonyms")
                if (synArray != null) {
                    for (i in 0 until synArray.length()) {
                        val s = synArray.optString(i, "").trim()
                        if (s.isNotBlank() && syns.size < 8) syns.add(s)
                    }
                }

                val antArray = meaning.optJSONArray("antonyms")
                if (antArray != null) {
                    for (i in 0 until antArray.length()) {
                        val a = antArray.optString(i, "").trim()
                        if (a.isNotBlank() && ants.size < 6) ants.add(a)
                    }
                }

                val defs = meaning.optJSONArray("definitions") ?: continue
                for (dIdx in 0 until defs.length()) {
                    val dObj = defs.optJSONObject(dIdx) ?: continue
                    if (def.isBlank()) def = dObj.optString("definition", "")
                    val ex = dObj.optString("example", "").trim()
                    if (ex.isNotBlank() && examples.size < 5) examples.add(ex)

                    val defSyns = dObj.optJSONArray("synonyms")
                    if (defSyns != null) {
                        for (i in 0 until defSyns.length()) {
                            val s = defSyns.optString(i, "").trim()
                            if (s.isNotBlank() && syns.size < 8) syns.add(s)
                        }
                    }
                    val defAnts = dObj.optJSONArray("antonyms")
                    if (defAnts != null) {
                        for (i in 0 until defAnts.length()) {
                            val a = defAnts.optString(i, "").trim()
                            if (a.isNotBlank() && ants.size < 6) ants.add(a)
                        }
                    }
                }
            }
        }

        if (def.isBlank() && syns.isEmpty() && ants.isEmpty() && examples.isEmpty()) return null

        return DictData(
            definition = def,
            phonetic = phonetic,
            partOfSpeech = pos.ifBlank { "term" },
            examples = examples.toList(),
            synonyms = syns.toList(),
            antonyms = ants.toList()
        )
    }

    private fun fetchDatamuseWords(word: String, relation: String, max: Int): List<String> {
        val clean = word.lowercase().replace(Regex("[^a-z]"), "")
        if (clean.isBlank()) return emptyList()
        val urlStr = "https://api.datamuse.com/words?$relation=${URLEncoder.encode(clean, "UTF-8")}&max=$max"
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 3500
            readTimeout = 4000
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        return try {
            if (conn.responseCode != 200) return emptyList()
            val jsonStr = conn.inputStream.bufferedReader().use { it.readText() }
            parseDatamuseWords(jsonStr)
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseDatamuseWords(jsonStr: String): List<String> {
        val arr = JSONArray(jsonStr)
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val w = arr.optJSONObject(i)?.optString("word", "")?.trim().orEmpty()
            if (w.isNotBlank()) out.add(w)
        }
        return out
    }
}
