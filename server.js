// MetaMatematika: server koji prima sliku zadatka, šalje je Claude-u
// i vraća kratak odgovor (za glas) i ceo postupak (za ekran telefona).
import express from "express";
import Anthropic from "@anthropic-ai/sdk";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const PORT = process.env.PORT || 3000;
const APP_PASSWORD = process.env.APP_PASSWORD || "";
const MODEL = process.env.CLAUDE_MODEL || "claude-opus-5-5";
const EFFORT = process.env.CLAUDE_EFFORT || "medium";
// MOCK=1 vraća izmišljen odgovor bez poziva Claude-a (za test stranice bez ključa).
const MOCK = process.env.MOCK === "1";

const client = MOCK ? null : new Anthropic();

const SYSTEM_PROMPT = `Ti si pomoćnik za matematiku. Dobijaš fotografiju sa kamere (telefon ili pametne naočare) na kojoj je zadatak iz matematike, najčešće na papiru, tabli ili ekranu.

Uradi sledeće:
1. Pročitaj zadatak sa slike. Slika može biti mutna, iskrivljena ili pod uglom.
2. Reši ga tačno. Proveri rezultat pre nego što odgovoriš.
3. Ako na slici ima više zadataka, reši onaj koji je najbliže centru slike, a ostale samo pomeni u polju "napomena".
4. Ako na slici nema zadatka ili ne može da se pročita, postavi "procitano" na false i u "kratak_odgovor" napiši kratko šta korisnik treba da uradi (npr. "Ne vidim zadatak, priđi bliže.").

Piši na srpskom, latinicom.
- "kratak_odgovor" se čita naglas kroz zvučnik, zato najviše jedna ili dve kratke rečenice, bez specijalnih simbola. Brojeve i operacije piši rečima koje se lepo izgovaraju (npr. "x je jednako tri", "koren iz dva", "na kvadrat").
- "postupak" je za ekran: koraci rešenja, svaki u svom redu, sa običnim matematičkim zapisom (Unicode: ², √, π, ≤, ·). Bez LaTeX-a i bez markdown zaglavlja.`;

const OUTPUT_SCHEMA = {
  type: "object",
  properties: {
    procitano: {
      type: "boolean",
      description: "Da li je zadatak uspešno pročitan sa slike",
    },
    zadatak: { type: "string", description: "Tekst zadatka kako je pročitan" },
    kratak_odgovor: {
      type: "string",
      description: "Konačan odgovor za čitanje naglas, jedna do dve rečenice",
    },
    postupak: { type: "string", description: "Rešenje korak po korak" },
    napomena: { type: "string", description: "Prazno ako nema napomene" },
  },
  required: ["procitano", "zadatak", "kratak_odgovor", "postupak", "napomena"],
  additionalProperties: false,
};

const ALLOWED_TYPES = new Set(["image/jpeg", "image/png", "image/webp"]);

const app = express();
app.use(express.json({ limit: "12mb" }));
app.use(express.static(path.join(here, "public")));

app.get("/health", (_req, res) => res.json({ ok: true, model: MODEL, mock: MOCK }));

app.post("/api/solve", async (req, res) => {
  if (APP_PASSWORD && req.get("x-app-password") !== APP_PASSWORD) {
    return res.status(401).json({ error: "Pogrešna lozinka." });
  }

  const { image, mediaType = "image/jpeg", hint = "" } = req.body || {};
  if (typeof image !== "string" || image.length < 100) {
    return res.status(400).json({ error: "Nedostaje slika." });
  }
  if (!ALLOWED_TYPES.has(mediaType)) {
    return res.status(400).json({ error: "Nepodržan format slike." });
  }

  const started = Date.now();

  if (MOCK) {
    await new Promise((r) => setTimeout(r, 800));
    return res.json({
      procitano: true,
      zadatak: "2x + 3 = 9 (probni odgovor, MOCK režim)",
      kratak_odgovor: "x je jednako tri.",
      postupak: "2x + 3 = 9\n2x = 9 − 3\n2x = 6\nx = 3",
      napomena: "",
      ms: Date.now() - started,
    });
  }

  const userText = hint
    ? `Reši zadatak sa slike. Dodatno uputstvo korisnika: ${String(hint).slice(0, 500)}`
    : "Reši zadatak sa slike.";

  try {
    const response = await client.beta.messages.create({
      model: MODEL,
      max_tokens: 16000,
      betas: ["server-side-fallback-2026-07-01"],
      fallbacks: "default",
      system: SYSTEM_PROMPT,
      output_config: {
        effort: EFFORT,
        format: { type: "json_schema", schema: OUTPUT_SCHEMA },
      },
      messages: [
        {
          role: "user",
          content: [
            { type: "image", source: { type: "base64", media_type: mediaType, data: image } },
            { type: "text", text: userText },
          ],
        },
      ],
    });

    if (response.stop_reason === "refusal") {
      return res.status(422).json({ error: "Model je odbio da odgovori na ovaj zahtev." });
    }
    if (response.stop_reason === "max_tokens") {
      return res.status(502).json({ error: "Odgovor je bio predugačak, pokušaj ponovo." });
    }

    const text = response.content
      .filter((b) => b.type === "text")
      .map((b) => b.text)
      .join("");
    const result = JSON.parse(text);
    console.log(
      `[solve] ${Date.now() - started} ms, in=${response.usage.input_tokens} out=${response.usage.output_tokens}`,
    );
    return res.json({ ...result, ms: Date.now() - started });
  } catch (error) {
    if (error instanceof SyntaxError) {
      console.error("[solve] neispravan JSON od modela", error);
      return res.status(502).json({ error: "Neispravan odgovor modela, pokušaj ponovo." });
    }
    if (error instanceof Anthropic.AuthenticationError) {
      console.error("[solve] API ključ ne radi");
      return res.status(500).json({ error: "API ključ na serveru nije ispravan." });
    }
    if (error instanceof Anthropic.RateLimitError) {
      return res.status(429).json({ error: "Previše zahteva, sačekaj par sekundi." });
    }
    if (error instanceof Anthropic.APIError) {
      console.error(`[solve] API greška ${error.status}:`, error.message);
      return res.status(502).json({ error: `Greška Claude API-ja (${error.status}).` });
    }
    console.error("[solve] neočekivana greška", error);
    return res.status(500).json({ error: "Greška na serveru." });
  }
});

app.listen(PORT, () => {
  console.log(`MetaMatematika radi na portu ${PORT} (model ${MODEL}${MOCK ? ", MOCK" : ""})`);
});
