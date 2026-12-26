# Kavir Assistant (دستیار کویر)

Voice assistant for Android (Kotlin, Material 3, Vosk, foreground service, VoiceInteractionService). Phone commands work offline; optional Gemini answers go through your own Cloudflare Worker.
Target: Samsung Galaxy A22, Android 13. minSdk 26 (Android 8.0). No API key is ever stored in the app. **Online mode and memory: see [SETUP-GEMINI.md](SETUP-GEMINI.md).**

## Build the APK with GitHub Actions (no computer build needed)

1. Create an empty repository on github.com (branch `main`).
2. Upload **everything in this folder** (keep the `.github/workflows/android-build.yml` path). On the web: *Add file → Upload files*, drag the folder contents, commit to `main`.
   With git: `git init && git add . && git commit -m "Kavir" && git branch -M main && git remote add origin <URL> && git push -u origin main`
3. Open the **Actions** tab → *Android Build*. It runs on every push to `main`; you can also press *Run workflow*.
4. When it is green, open the run and download **kavir-assistant-debug-apk** under *Artifacts*. Unzip it and install `app-debug.apk` (allow "install unknown apps").
5. If it is red, open the failed step and send me the error text. Build reports are uploaded as the `build-reports` artifact.

The project has no Gradle wrapper on purpose; the workflow installs Gradle 8.9 and JDK 17 itself. For local builds run `gradle wrapper` once, or open the folder in Android Studio.

## First run

1. Open the app → **Download speech model** (about 40 MB, needs internet **once**). Offline afterwards.
   Offline alternative: download `vosk-model-small-en-us-0.15.zip` (or `vosk-model-small-fa-0.42.zip` for Persian) from https://alphacephei.com/vosk/models on any device, copy it to the phone and use **Settings → Import model ZIP**.
2. Tap **Start Assistant** and allow microphone, contacts, phone and notification permissions.
3. Say "Hey Kavir", wait for the beep, then give a command.

## Commands (English; Persian equivalents work with the Persian model)

- Calls: "call Ali" (asks which contact / number when ambiguous, confirms fuzzy matches, never calls silently)
- Apps: "open WhatsApp / Telegram / Chrome / YouTube / Settings" (any installed launcher app by name)
- System: flashlight on/off, "set an alarm for seven thirty", "set a timer for five minutes", time, date, volume up/down, "open Bluetooth / Wi-Fi / battery settings"
- Chat: hello, how are you, what can you do, goodbye, go to sleep
- Custom aliases (Settings): one per line, `my music = open spotify`

## Honest limitations

- **Wake word:** "kavir" is not an English dictionary word, so the English model listens for similar-sounding words (Settings → wake words: kavir, kaveer, caviar, carver…). Expect some misses and false triggers; tune the list for your voice. Wake detection uses a restricted grammar and skips silent audio to save CPU.
- **Persian:** uses Vosk's small Persian model; accuracy is clearly lower than English. Persian Android TTS must be installed on the phone for spoken answers.
- **Background:** Android may stop any app (especially on Samsung). Follow Settings → *Samsung battery guide*. The persistent notification has **Listen now** and **Stop** buttons.
- **Reboot:** since Android 12/14 a boot receiver may not start a microphone service. After restart you get a notification; tap it to resume.
- **Starting apps/alarms/settings from the background** is blocked by Android 10+ unless *Display over other apps* is allowed (Settings screen). Otherwise Kavir posts a tap-to-continue notification.
- **Wi-Fi/Bluetooth** cannot be toggled by apps on modern Android; Kavir opens the settings page. Calls use `TelecomManager.placeCall` (falls back to the dialer).
- **Default assistant:** Settings → *Choose Kavir as assistant* (or Settings → Apps → Default apps → Digital assistant). The assistant gesture starts a one-shot listening session. This is separate from background microphone access.
- A release build is not configured. For a signed release you would store the keystore base64 and passwords as GitHub Secrets and add a signing step.

## Status of features

| Area | Status |
|---|---|
| Code written for all features above | implemented |
| Compiled / run on a device | **not verified** (no network in the authoring environment); the first GitHub Actions run is the real compile check |
| XML resources, manifest and workflow YAML | syntax-checked only |
| Wake-word accuracy, Persian accuracy, assistant gesture, boot behaviour on Samsung | unverified, test on your A22 |

## Layout

`app/src/main/java/com/kavir/assistant`: `KavirService` (audio state machine), `ModelManager`, `WakeWord`, `SpeechOutput`, `commands/*` (router, contacts, apps, time parsing), `assistant/*` (VoiceInteractionService, session, AssistActivity), `ai/*` (memory, retrieval, Gemini client, online/offline), `ui/*` (Main, Chat, Settings). `cloudflare-worker/` holds the gateway.
