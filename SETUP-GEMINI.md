# Gemini, memory and offline mode

```
Android app ──HTTPS + app token──▶ your Cloudflare Worker ──HTTPS + Gemini key──▶ Gemini
```

## Read this first

- **Region.** Iran is not on Google's [list of regions for the Gemini API](https://ai.google.dev/gemini-api/docs/available-regions). Using it from there through a proxy may break Google's terms, and Google can suspend the key.
- **A Worker does not guarantee access.** Your network may block the Worker's address, and Google sometimes refuses requests from particular Cloudflare data centres ("User location is not supported"). The app shows both cases; the Worker cannot fix the second.
- Get a key at https://aistudio.google.com/apikey.

## 1. Deploy the Worker

### A. In the browser (no computer tools)

1. https://dash.cloudflare.com → **Workers & Pages** → **Create** → Worker (the "Hello World" template). Name it `kavir-gemini` → **Deploy**.
2. **Edit code** → delete everything → paste all of `cloudflare-worker/src/index.js` → **Deploy**.
3. Worker → **Settings** → **Variables and Secrets** → **Add**, type **Secret**:
   - `GEMINI_API_KEY`: your Gemini key
   - `APP_TOKEN`: a long random password you invent (30+ characters). It stops strangers who find the URL from using your key.
4. **Deploy** again if asked. Copy the address, like `https://kavir-gemini.<you>.workers.dev`.

(Menu names in the dashboard can change slightly.)

### B. With Node.js

```bash
cd cloudflare-worker
node --test                               # optional
npx wrangler login
npx wrangler deploy
npx wrangler secret put GEMINI_API_KEY    # paste when asked
npx wrangler secret put APP_TOKEN
```

## 2. Configure the app

**Gemini and memory** on the main screen:

| Field | Value |
|---|---|
| Worker URL | the address from step 1 (must be `https://`) |
| App token | exactly the `APP_TOKEN` value |
| Model | leave empty for the Worker default (`gemini-3.8-flash`) |

Press **Save and test connection**. The test checks the token, key and model without generating text. A passing test does not promise that generation is allowed from your location, so also send one message in **Chat**.

To change the model later, type it in the app, or edit the Worker variable `GEMINI_MODEL`. Current names: https://ai.google.dev/gemini-api/docs/models

## Testing the Worker from any computer

```bash
curl -H "Authorization: Bearer YOUR_APP_TOKEN" "https://YOUR-WORKER/health?deep=1"
curl -H "Authorization: Bearer YOUR_APP_TOKEN" -H "Content-Type: application/json" \
     -d '{"messages":[{"role":"user","text":"Hello"}]}' https://YOUR-WORKER/v1/chat
```

Open the address once on the phone without VPN: a short `"unauthorized"` JSON means the phone can reach it. If it does not load, try a custom domain (Worker → Settings → Domains & Routes); `workers.dev` addresses are blocked on some networks.

| Message | Meaning |
|---|---|
| token does not match | `APP_TOKEN` differs between app and Worker |
| did not come from the Worker | wrong URL, or a block page from the network |
| location_unsupported text | Google refused the location the Worker called from |
| does not know this model | change the model name |
| quota or rate limit | wait, or check your Gemini plan |

## How it behaves

- **Phone commands** (calls, apps, alarms, messages, notes…) are handled on the phone as before and are not sent to Gemini. Anything the command engine does not understand is treated as a question. A speech-recognition mistake can therefore send a garbled command to Gemini. Start with "ask gemini" to force a question.
- **Offline there is no language model.** The assistant runs the same commands as before and can repeat saved Gemini answers and things you told it. Those start with "From memory". It cannot compose new answers.
- **Search and recall are keyword-based** (rare words count more, small spelling differences are tolerated). This is not semantic search: a question in completely different words may not be found.
- **Modes:** Automatic (rests 30 s to 5 min after a failure), Online (tries every time, still falls back), Offline only (nothing is sent or queued).
- **Waiting questions** are asked again when the connection returns, while the app or voice service is running, otherwise at the next start. The late answer is added; nothing is overwritten.
- If a connection drops after Gemini received a question, asking again may use quota twice. Only one answer is saved.

## Shared knowledge (answers for people without Gemini)

The app does not train a model. It saves questions with their answers and finds them by keywords.

**You:** Gemini and memory → Shared knowledge → Choose answers to publish → tick them → Save the file (`kavir-knowledge.json`). On GitHub: **Add file → Upload files**, and put it at `knowledge/kavir-knowledge.json` on `main`. To get that folder from a phone: **Add file → Create new file**, type that full path as the name, and paste the file's text.

**Others:** same screen → **Download / update**. After that it works offline, with no Worker or key.

- The file is public and stays in the repository history even after you delete it. Read each entry before ticking. Phone commands, contacts and messages are never offered, but a Gemini answer can contain your name or other things you told it.
- Publishing merges your ticked answers with the ones you have downloaded. Download first. To remove an entry, edit the file on GitHub.
- Anyone can point the app at another file; only use files from people you trust. Downloaded text is shown, never run as a command and never sent to Gemini.
- Uploading into `knowledge/` does not rebuild the app (the updated workflow file is needed).

## Better hearing and voice

In **Gemini and memory**, both are off until you turn them on. **Redeploy the Worker with the new `index.js` first.**

- **Better hearing:** the recording of each spoken command is sent through the Worker to Gemini, which writes it down (names and places come out much better). This includes phone commands and names you say. Offline, or on failure, the on-phone model is used. It adds a short delay. The wake word is still detected on the phone only.
- **Natural voice:** Gemini answers and memory answers are read by a Gemini voice. Replies to phone commands stay with the phone's voice. Adds a delay and uses a separate, possibly small, quota. Optional Worker variables: `TTS_VOICE`, `TTS_MODEL`, `TRANSCRIBE_MODEL`.

## Admin app

Two apps come from the same code:

| | Normal | Admin |
|---|---|---|
| Workflow | **Android Build** (on push) | **Admin Build** (run by hand) |
| APK | `KavirAssistant.apk`, published as a release | `KavirAdmin.apk`, workflow artifact only |
| Extra | none | **Admin panel** icon |

The admin app installs beside the normal one, with its own separate memory and settings (enter the Worker URL and app token there too).

**Build:** GitHub → **Actions** → **Admin Build** → **Run workflow**, then download `kavir-admin-apk` from the finished run.

**Token:** GitHub → Settings → Developer settings → **Fine-grained personal access tokens** → Generate. Repository access: **only** `KavirAssistant`. Permissions: **Contents: Read and write**. Set an expiry date.

**Use:** open the **Admin panel** icon and paste the token. Then pick answers and press **Upload to GitHub**, or turn on automatic publishing (only new answers, while the app is running; follow-ups under four words and anything that looks personal are skipped).

- Only the account `MmdKavir22` with write access can log in. The real protection is GitHub's: nobody can upload without such a token, even with a modified app.
- If your repository is public, any signed-in GitHub user can download the admin artifact. It contains no token, so they cannot publish with it.
- Never put the token in the code or send it to anyone. If it leaks, delete it on GitHub.

## Privacy

- Conversations and saved facts are encrypted (AES-GCM, key protected by the Android Keystore). Android backup is off.
- **Not encrypted** (as before, in the app's private storage): the old command history, voice notes and saved chat notifications.
- With a question, Gemini receives recent question-and-answer turns, and, if the switch is on, related saved answers and facts about you. Phone-command turns are left out.
- **Delete all history and memory** removes conversations, facts, the queue, command history and saved notifications.
- **Your signing key is in the repository** (`app/kavir.jks` with its password in `build.gradle.kts`). If the repository is public, anyone can sign an APK that installs over yours and reads this data. Make the repository private (the in-app update check then needs another way), or move to a new key in GitHub Secrets.

## Build

No new Gradle dependencies. Push to your repository and the existing GitHub Actions workflow tests the Worker, then builds the APK. A push to `main` also publishes a release that the in-app Update button offers, so try a new build on your own phone first.

## Check on your phone

1. Old commands: flashlight, a call, an alarm, a note.
2. Ask a question online; turn on airplane mode; ask it again. You should get "From memory".
3. Offline, ask something new; turn the network on; the answer should arrive with a notification.
4. Close the app from recents, reopen **Chat**: everything is still there.
5. Say a question by voice and listen to a long answer.
