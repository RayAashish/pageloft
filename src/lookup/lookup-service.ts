import { db } from '../storage/db';
import { LookupResult, SentenceTranslation, TargetLanguage, VocabMeaning } from '../types';
import { lookupWordInLocalDictionary } from './dictionary-dataset';
import { getApiUrl } from '../services/api-config';

export class LookupService {
  /**
   * Looks up a word or sentence, utilizing:
   * 1. Offline dictionary for single words (immediate)
   * 2. IndexedDB cache (zero network latency for previously looked up text)
   * 3. PageLoft translation proxy (`/api/translate`)
   * 4. Direct client-side Google `gtx` fallback (essential for offline/static/Tauri desktop mode)
   */
  async lookup(
    text: string,
    targetLanguage: TargetLanguage = 'both',
    neverTranslateTerms: string[] = []
  ): Promise<LookupResult> {
    const clean = text.trim();
    if (!clean) {
      throw new Error('Lookup text cannot be empty');
    }

    const words = clean.split(/\s+/).filter(Boolean);
    const isSingleWord = words.length === 1;

    // 1. Single Word: Check built-in open dictionary dataset
    if (isSingleWord) {
      const dictHit = lookupWordInLocalDictionary(clean);
      if (dictHit) {
        return {
          type: 'word',
          data: dictHit,
        };
      }
    }

    // 2. Check IndexedDB lookup cache
    const cacheKey = `${targetLanguage}:${clean.toLowerCase()}`;
    const cached = await db.lookupCache.get(cacheKey);
    if (cached) {
      return cached.result;
    }

    // 3. Machine translation via backend proxy
    try {
      const res = await fetch(getApiUrl('/api/translate'), {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          text: clean,
          targetLang: targetLanguage,
          contextTerms: neverTranslateTerms,
        }),
      });

      if (!res.ok) {
        throw new Error(`Proxy error: ${res.statusText}`);
      }

      const data: any = await res.json();
      const result = this.buildResultFromPayload(clean, isSingleWord, data);

      await db.lookupCache.put({
        id: cacheKey,
        key: cacheKey,
        provider: data.provider || 'Translation Proxy',
        result,
        cachedAt: new Date().toISOString(),
      });

      return result;
    } catch {
      // 4. Direct client-side Google Translate `gtx` fallback (CORS-friendly on desktop/PWA)
      try {
        const direct = await this.translateDirectClientSide(clean, targetLanguage);
        if (direct.hindi || direct.nepali) {
          const result = this.buildResultFromPayload(clean, isSingleWord, direct);
          await db.lookupCache.put({
            id: cacheKey,
            key: cacheKey,
            provider: direct.provider,
            result,
            cachedAt: new Date().toISOString(),
          });
          return result;
        }
      } catch {
        // Fall through to offline graceful fallback
      }

      if (isSingleWord) {
        const fallbackWord: VocabMeaning = {
          word: clean,
          senses: [
            {
              partOfSpeech: 'word',
              hindi: [clean],
              nepali: [clean],
              englishDefinition: 'Offline definition unavailable. Check internet connection for live translation.',
            },
          ],
        };
        return { type: 'word', data: fallbackWord };
      }

      return {
        type: 'sentence',
        data: {
          originalText: clean,
          hindi: targetLanguage === 'ne' ? undefined : 'Offline translation unavailable — reconnect to translate full sentences.',
          nepali: targetLanguage === 'hi' ? undefined : 'अफलाइन अनुवाद उपलब्ध छैन — वाक्य अनुवादका लागि इन्टरनेट जोड्नुहोस्।',
          provider: 'Offline Mode',
        },
      };
    }
  }

  private buildResultFromPayload(clean: string, isSingleWord: boolean, data: any): LookupResult {
    if (isSingleWord && (data.wordDetails || data.hindi || data.nepali)) {
      const hiDetails = data.wordDetails?.hindi;
      const neDetails = data.wordDetails?.nepali;
      const hiMeanings =
        hiDetails?.senses?.[0]?.meanings?.slice(0, 4) || (data.hindi ? [data.hindi] : []);
      const neMeanings =
        neDetails?.senses?.[0]?.meanings?.slice(0, 4) || (data.nepali ? [data.nepali] : []);

      const wordMeaning: VocabMeaning = {
        word: clean,
        phonetic: hiDetails?.phonetic || neDetails?.phonetic,
        devanagariPhonetic: hiDetails?.romanized || neDetails?.romanized,
        senses: [
          {
            partOfSpeech: hiDetails?.senses?.[0]?.partOfSpeech || 'noun / term',
            hindi: hiMeanings.length > 0 ? hiMeanings : [clean],
            nepali: neMeanings.length > 0 ? neMeanings : [clean],
            englishDefinition: `Contextual definition of "${clean}".`,
          },
        ],
      };

      return {
        type: 'word',
        data: wordMeaning,
      };
    }

    return {
      type: 'sentence',
      data: data as SentenceTranslation,
    };
  }

  private async translateDirectClientSide(
    text: string,
    targetLanguage: TargetLanguage
  ): Promise<{ originalText: string; hindi?: string; nepali?: string; provider: string }> {
    const fetchOne = async (tl: 'hi' | 'ne'): Promise<string | undefined> => {
      const url = `https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=${tl}&dt=t&q=${encodeURIComponent(
        text
      )}`;
      const res = await fetch(url);
      if (!res.ok) return undefined;
      const json = await res.json();
      if (!Array.isArray(json?.[0])) return undefined;
      return json[0].map((c: any) => (Array.isArray(c) && typeof c[0] === 'string' ? c[0] : '')).join('').trim();
    };

    const [hindi, nepali] = await Promise.all([
      targetLanguage === 'hi' || targetLanguage === 'both' ? fetchOne('hi') : Promise.resolve(undefined),
      targetLanguage === 'ne' || targetLanguage === 'both' ? fetchOne('ne') : Promise.resolve(undefined),
    ]);

    return {
      originalText: text,
      hindi,
      nepali,
      provider: 'Google Direct Neural Fallback',
    };
  }

  /**
   * Speaks the word out loud using Web Speech API (speechSynthesis).
   */
  speak(text: string, lang = 'en-US'): void {
    if (typeof window === 'undefined' || !('speechSynthesis' in window)) {
      console.warn('Speech synthesis not supported in this browser.');
      return;
    }

    window.speechSynthesis.cancel(); // Stop any pending speech
    const utterance = new SpeechSynthesisUtterance(text);
    utterance.lang = lang;
    utterance.rate = 0.85; // Slightly slower for crisp language learning
    window.speechSynthesis.speak(utterance);
  }
}

export const lookupService = new LookupService();
