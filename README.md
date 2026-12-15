# MetaMatematika

Gledaš u zadatak iz matematike kroz Ray-Ban Meta naočare, kažeš "reši" (ili pritisneš dugme na naočarima), naočare slikaju, Claude pročita i reši zadatak, a odgovor ti se izgovori u zvučnicima naočara. Ceo postupak se vidi na telefonu.

Dva dela:

- **`android/`**: Android aplikacija koja preko Meta Wearables Device Access Toolkit-a uzima sliku direktno sa kamere naočara. Telefon može da stoji u džepu ili na stolu.
- **server** (`server.js`, `public/`): Node server koji sliku šalje Claude-u i vraća rešenje. Ima i test stranicu koja radi sa kamerom telefona.

```
naočare (kamera) --Bluetooth--> Android app --HTTPS--> server (Railway) --> Claude
naočare (zvučnik) <--Bluetooth-- Android app (izgovara odgovor)
```

## 1. Server na Railway-u

1. Napravi API ključ na https://platform.claude.com (Settings > API keys) i dodaj malo kredita.
2. Na Railway-u: New Project > Deploy from GitHub repo > izaberi ovaj repo.
3. U Variables dodaj:
   - `ANTHROPIC_API_KEY` = tvoj ključ
   - `APP_PASSWORD` = bilo koja lozinka (da niko drugi ne troši tvoj kredit)
4. Settings > Networking > Generate Domain. To je adresa servera (npr. `https://metamatematika-production.up.railway.app`).
5. Provera: otvori tu adresu na telefonu. Test stranica radi i sa kamerom telefona.

| Promenljiva | Podrazumevano | Opis |
|---|---|---|
| `CLAUDE_MODEL` | `claude-opus-5-5` | Model koji rešava zadatke |
| `CLAUDE_EFFORT` | `medium` | `low` je brže, `high` je pažljivije za teže zadatke |
| `MOCK` | prazno | `1` = bez poziva Claude-a, za test |

Lokalno: `npm install`, pa `node --env-file=.env server.js` (vidi `.env.example`).

## 2. Android aplikacija

### Preuzimanje APK-a

Svaki put kad se promeni kod u `android/`, GitHub sam napravi APK: na GitHub-u otvori **Actions > Android APK > poslednje pokretanje > Artifacts > MetaMatematika-apk**. Raspakuj zip i instaliraj `app-debug.apk` na telefon (dozvoli instalaciju iz nepoznatih izvora).

### Priprema naočara (jednom)

1. Naočare moraju biti povezane sa **Meta AI** aplikacijom na telefonu i ažurirane (Devices > zupčanik > General > About).
2. Uključi **Developer Mode**: u Meta AI aplikaciji Settings > App Info, tapni 5 puta na broj verzije, pa uključi Developer Mode.
   Od 9. decembra 2026. Meta traži da nalog za Developer Mode prođe proveru identiteta na https://wearables.developer.meta.com i da ima test nalog. Ako Developer Mode ne može da se uključi, to je razlog.

### Korišćenje

1. Otvori MetaMatematika, dozvoli Bluetooth i mikrofon.
2. Kod "Server" upiši adresu sa Railway-a i lozinku, pa Sačuvaj.
3. **Poveži sa Meta AI aplikacijom**: otvara se Meta AI, potvrdi, vraća te nazad.
4. **Pokreni naočare**: prvi put Meta AI traži dozvolu za kameru. Kad čuješ "Spremno", kamera naočara radi.
5. Uključi **Glasovna komanda**. Pogledaj zadatak i reci **"reši"**. Za ponavljanje odgovora reci **"ponovi"**.
   Probaj i kratak pritisak na dugme za slikanje ili tap na naočare: ta podrška u Meta SDK-u je još eksperimentalna, pa na ekranu u redu "Naočare:" piše šta je stiglo sa naočara.

Napomene:
- Ekran telefona ostaje uključen dok aplikacija radi, jer Android inače prekida vezu sa naočarima.
- Odgovor se izgovara preko telefona; ako su naočare povezane kao Bluetooth slušalice, čuješ ga u naočarima.
- Za srpski glas: Podešavanja telefona > Text-to-speech > Google > instaliraj srpski (ili hrvatski) glas.

### Pravljenje iz koda

Android Studio (ili `cd android && ./gradlew assembleDebug`), JDK 17, Android SDK 36.
