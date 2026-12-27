import express, { Request, Response } from 'express';
import cors from 'cors';
import { GoogleTranslateProvider, DetailedWordTranslation } from './providers/google-translate-provider';
import { MyMemoryTranslationProvider } from './providers/my-memory-provider';
import { FallbackTranslationProvider } from './providers/rule-fallback-provider';
import { AIExplainerProvider } from './providers/ai-explainer';
import { syncRouter } from './sync/sync-router';

export const app = express();

app.use(cors());
app.use(express.json());

const apiRouter = express.Router();
apiRouter.use('/sync', syncRouter);

const primaryProvider = new GoogleTranslateProvider();
const secondaryProvider = new MyMemoryTranslationProvider();
const fallbackProvider = new FallbackTranslationProvider();
const aiExplainer = new AIExplainerProvider();

async function translateWithFallback(
  text: string,
  targetLang: 'hi' | 'ne',
  preservedTerms: string[]
): Promise<{ text: string; provider: string; wordDetails?: DetailedWordTranslation }> {
  // 1. Try Google Neural Translation
  try {
    const res = await primaryProvider.translate(text, 'en', targetLang, preservedTerms);
    if (res.translatedText && res.translatedText.trim()) {
      return { text: res.translatedText, provider: res.provider, wordDetails: res.wordDetails };
    }
  } catch (err) {
    console.warn(`Primary provider (${primaryProvider.name}) failed:`, err);
  }

  // 2. Try MyMemory
  try {
    const res = await secondaryProvider.translate(text, 'en', targetLang, preservedTerms);
    if (res.translatedText && res.translatedText.trim()) {
      return { text: res.translatedText, provider: res.provider };
    }
  } catch (err) {
    console.warn(`Secondary provider (${secondaryProvider.name}) failed:`, err);
  }

  // 3. Fallback glossary
  const fallbackRes = await fallbackProvider.translate(text, 'en', targetLang, preservedTerms);
  return { text: fallbackRes.translatedText, provider: fallbackRes.provider };
}

// Health check endpoint
apiRouter.get('/health', (_req: Request, res: Response) => {
  res.json({
    status: 'ok',
    version: '0.1.0',
    providers: [primaryProvider.name, secondaryProvider.name, fallbackProvider.name],
  });
});

// Machine translation & dictionary lookup endpoint
apiRouter.post('/translate', async (req: Request, res: Response) => {
  try {
    const { text, targetLang = 'both', contextTerms = [] } = req.body;

    if (!text || typeof text !== 'string' || !text.trim()) {
      return res.status(400).json({ error: 'Missing or empty text property' });
    }

    const cleanText = text.trim();
    let hindiTranslation: string | undefined;
    let nepaliTranslation: string | undefined;
    let providerName = primaryProvider.name;
    let hiWordDetails: DetailedWordTranslation | undefined;
    let neWordDetails: DetailedWordTranslation | undefined;

    if (targetLang === 'hi' || targetLang === 'both') {
      const hiRes = await translateWithFallback(cleanText, 'hi', contextTerms);
      hindiTranslation = hiRes.text;
      providerName = hiRes.provider;
      hiWordDetails = hiRes.wordDetails;
    }

    if (targetLang === 'ne' || targetLang === 'both') {
      const neRes = await translateWithFallback(cleanText, 'ne', contextTerms);
      nepaliTranslation = neRes.text;
      providerName = neRes.provider;
      neWordDetails = neRes.wordDetails;
    }

    return res.json({
      originalText: cleanText,
      hindi: hindiTranslation,
      nepali: nepaliTranslation,
      provider: providerName,
      wordDetails: {
        hindi: hiWordDetails,
        nepali: neWordDetails,
      },
    });
  } catch (err: unknown) {
    console.error('Translation error:', err);
    return res.status(500).json({
      error: 'Translation failed',
      details: err instanceof Error ? err.message : String(err),
    });
  }
});

// AI "Explain this" endpoint
apiRouter.post('/explain', async (req: Request, res: Response) => {
  try {
    const { text, language = 'en', mode = 'standard' } = req.body;
    if (!text || typeof text !== 'string' || !text.trim()) {
      return res.status(400).json({ error: 'Missing or empty text property' });
    }

    const result = await aiExplainer.explain({
      text: text.trim(),
      language,
      mode,
    });

    return res.json(result);
  } catch (err: unknown) {
    console.error('Explain error:', err);
    return res.status(500).json({
      error: 'Explanation failed',
      details: err instanceof Error ? err.message : String(err),
    });
  }
});

// Desktop OAuth 2.0 PKCE authorization-code exchange (keeps client secret strictly server-side on Vercel)
const GOOGLE_DESKTOP_CLIENT_ID =
  process.env.GOOGLE_DESKTOP_CLIENT_ID ||
  '505127151715-89ei28n68iv1i4prtlt7adafoemlr44c.apps.googleusercontent.com';

apiRouter.post('/oauth/desktop-exchange', async (req: Request, res: Response) => {
  try {
    const clientSecret = process.env.GOOGLE_DESKTOP_CLIENT_SECRET;
    if (!clientSecret) {
      return res.status(503).json({ error: 'Desktop OAuth exchange is not configured on server.' });
    }

    const { code, codeVerifier, redirectUri } = req.body ?? {};
    if (
      typeof code !== 'string' ||
      !code.trim() ||
      code.length > 512 ||
      typeof codeVerifier !== 'string' ||
      codeVerifier.length < 43 ||
      codeVerifier.length > 128 ||
      typeof redirectUri !== 'string' ||
      !/^http:\/\/127\.0\.0\.1:\d{2,5}\/oauth\/callback$/.test(redirectUri)
    ) {
      return res.status(400).json({ error: 'Invalid OAuth exchange parameters.' });
    }

    const params = new URLSearchParams({
      client_id: GOOGLE_DESKTOP_CLIENT_ID,
      client_secret: clientSecret,
      code: code.trim(),
      code_verifier: codeVerifier,
      redirect_uri: redirectUri,
      grant_type: 'authorization_code',
    });

    const tokenResp = await fetch('https://oauth2.googleapis.com/token', {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: params.toString(),
    });
    const tokenJson = (await tokenResp.json()) as {
      access_token?: string;
      expires_in?: number;
      scope?: string;
      token_type?: string;
      id_token?: string;
      error?: string;
      error_description?: string;
    };

    if (!tokenResp.ok || !tokenJson.access_token) {
      return res.status(401).json({
        error: tokenJson.error_description || tokenJson.error || 'Google token exchange failed.',
      });
    }

    // Never return client_secret or persist/echo long-lived refresh_token
    return res.json({
      access_token: tokenJson.access_token,
      expires_in: tokenJson.expires_in ?? 3600,
      scope: tokenJson.scope ?? '',
      token_type: tokenJson.token_type ?? 'Bearer',
      id_token: tokenJson.id_token,
    });
  } catch (err: unknown) {
    console.error('Desktop OAuth exchange error:', err instanceof Error ? err.message : 'unknown');
    return res.status(500).json({ error: 'OAuth exchange failed.' });
  }
});

// Mount router under both /api and root to handle any rewrite variations
app.use('/api', apiRouter);
app.use(apiRouter);

export default app;
