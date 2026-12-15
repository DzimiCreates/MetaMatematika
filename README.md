# MetaMatematika (prototip 1)

Slikaš zadatak iz matematike, Claude ga pročita i reši, a kratak odgovor ti se izgovori naglas. Ceo postupak se vidi na telefonu.

Ovo je prva faza: radi sa **kamerom telefona** ili sa **slikom koju izabereš iz galerije** (npr. fotografija koju su naočare snimile i prebacile u Meta AI aplikaciju). Ako su naočare povezane sa telefonom preko Bluetooth-a, glasovni odgovor čuješ u naočarima.

## Šta je unutra

- `server.js`: Node/Express server. `POST /api/solve` prima sliku (base64 JPEG), šalje je Claude-u (model `claude-opus-5-5`) i vraća JSON:
  `procitano`, `zadatak`, `kratak_odgovor` (za glas), `postupak` (za ekran), `napomena`.
- `public/index.html`: stranica za telefon. Kamera, dugme **Reši** (ili tap na sliku), izbor slike iz galerije, glasovna komanda "reši" / "ponovi", izgovaranje odgovora na srpskom.

## Pokretanje na računaru

```bash
npm install
cp .env.example .env   # pa upiši ANTHROPIC_API_KEY i APP_PASSWORD
node --env-file=.env server.js
```

Otvori http://localhost:3000. Za probu bez API ključa: `MOCK=1 node server.js` (vraća izmišljen odgovor).

Napomena: kamera na telefonu radi samo preko HTTPS-a, zato je za probu na telefonu najlakše postaviti server na Railway.

## Postavljanje na Railway

1. Napravi API ključ na https://platform.claude.com (Settings > API keys) i dodaj malo kredita.
2. Stavi ovaj folder u GitHub repozitorijum (ili `railway up` iz foldera).
3. Na Railway-u: New Project > Deploy from GitHub repo.
4. U Variables dodaj:
   - `ANTHROPIC_API_KEY` = tvoj ključ
   - `APP_PASSWORD` = bilo koja lozinka (da niko drugi ne troši tvoj kredit)
5. Settings > Networking > Generate Domain. Otvori taj link na telefonu u Chrome-u, upiši lozinku, dozvoli kameru.

## Podešavanja (Variables)

| Promenljiva | Podrazumevano | Opis |
|---|---|---|
| `CLAUDE_MODEL` | `claude-opus-5-5` | Model koji rešava zadatke |
| `CLAUDE_EFFORT` | `medium` | `low` je brže, `high` je pažljivije za teže zadatke |
| `MOCK` | prazno | `1` = bez poziva Claude-a, za test stranice |

## Sledeća faza

Android aplikacija sa Meta Wearables Device Access Toolkit-om: slika se uzima direktno sa kamere naočara (tap na naočare ili glasovna komanda), šalje na ovaj isti `/api/solve`, a odgovor se pušta u zvučnike naočara. Server ostaje isti.
