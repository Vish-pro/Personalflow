# Personal Flow

A floating ✦ bubble for Android that sits next to the text box in any app: WhatsApp, Reddit, Discord, Messages, Claude and the rest.

- **Rewrite:** type your message, tap the bubble, and get 3 versions in the tone you pick. It never reads the chat.
- **Model switch:** Fast, Balanced or Best, right in the bubble.
- **Every app:** shows wherever you type, except password fields and banking, UPI, wallet and password apps. Hide it from any app with "Hide here".
- **Movable bubble:** drag it anywhere; it stays there (reset it in Settings).
- **Speak:** talk in Kannada, Konkani, Hindi, English or a mix; get a clean message in English, Hinglish or the language you spoke.
- **Tone:** Formal, Semi-formal, Casual, Friendly or Short, switchable in the bubble.

It types the text into the box. You always press Send yourself. Modelled on how Superflow works.

Android only, built with Flutter (app screens) and Kotlin (accessibility service, bubble, voice).

## Download

[personalflow-android.apk](https://github.com/Vish-pro/personalflow/releases/latest/download/personalflow-android.apk) (latest build from `main`)

## Install and set up

1. **Updating?** Uninstall the old Personal Flow first (see *Signing* below), then open the new APK. You'll need to paste your key again.
2. Open the APK on your phone and allow installing from your browser or Files app when asked.
   - **"App blocked to protect your device" (Play Protect):** in India, Play Protect blocks APKs from a browser or Files app that ask for Accessibility, and offers no *Install anyway* button. Two ways round it:
     - **From a PC (safest):** turn on USB debugging, then run `adb install personalflow-android.apk`. Play Protect stays on.
     - **On the phone:** Play Store → profile icon → Play Protect → ⚙ → turn off *Scan apps with Play Protect*, install, then **turn it back on straight away**. If a later scan flags Personal Flow, you can choose to keep it.
     - If you see *More details → Install anyway* instead, that's the simpler path.
3. Open **Personal Flow** and do the four setup steps:
   1. **Read what Personal Flow reads** and tap *I agree*.
   2. **Add your Gemini API key.** Get one free at Google AI Studio and paste it in. It's checked, then stored encrypted on the phone. The default model is `gemini-3.5-flash-lite`; if Google refuses a model for your key, the app tries `gemini-3.1-flash-lite` and `gemini-flash-lite-latest` and switches to the first that works. Errors show Google's own message.
   3. **Turn on Personal Flow in Accessibility.** If the switch is greyed out or says *Restricted setting*: App info → ⋮ → *Allow restricted settings*, then try again (Android 13+ does this for apps installed from an APK).
   4. **Allow the microphone** for voice typing.
4. Tap **Try it here** for a sample chat, or open WhatsApp and tap the message box.

## Privacy

- It never reads your chats. Rewrite sends only the text you typed in the box to Google Gemini with your key; Speak sends only your voice clip. Nothing is read until you tap.
- The accessibility service still has to stay on: it gets only focus, tap and window events to place the bubble, reads the box you're typing in when you tap Rewrite, and types the version you pick.
- Voice clips are recorded only while the mic panel is open and deleted after sending.
- Password, PIN and card fields are skipped. No chat history, no analytics, no server of its own.
- On Gemini's free tier Google may use what you send to improve its products; a billed key avoids that.

## How it works

| Part | Where |
|---|---|
| Accessibility service: finds the focused text box, reads your draft on tap, types text | `android/app/src/main/kotlin/.../FlowAccessibilityService.kt` |
| Bubble and panel (accessibility overlay, plain Android views) | `Overlay.kt` |
| Chat reader (right side = Me, left side = Them, WhatsApp ids where available) | `ScreenReader.kt` |
| Prompts and Gemini REST client | `Assistant.kt`, `Gemini.kt` |
| Voice recording (short microphone foreground service) | `RecordService.kt` |
| Settings and encrypted key (Android Keystore) | `Prefs.kt` |
| Setup, tone, language, key and apps screens | `lib/` |

Default model: `gemini-2.5-flash-lite` (changeable in settings).

## Build

```bash
flutter pub get
flutter test
flutter build apk --release
```

CI (`.github/workflows/build.yml`) runs tests, builds the APK and publishes it to the release on every push to `main`.

### Signing

Without secrets the APK is signed with a throwaway debug key, so each new build has to be uninstalled before installing. To sign with your own key, add these repository secrets (same names as the finance app): `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.

## Not yet

- Google Play: needs the accessibility declaration, a disclosure video, privacy policy and Data safety form.
- Offline mode (Gemini Nano on supported phones) and offline voice.
- Custom tones learned from your own writing.
