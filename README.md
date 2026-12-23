# Grand Sage

Grand Sage is an Android assistant with configurable AI providers. API credentials are encrypted with an AES key held by Android Keystore and are not written to logs.

## Build

Open this directory in Android Studio and let it install the Android Gradle Plugin and Android SDK (API 35). Build and run the `app` configuration on an Android 8.0+ device.

GitHub Actions also builds a debug APK on pushes to any branch, pull requests, or manual dispatch. Download the `grand-sage-debug` artifact from the completed workflow run.

The repository currently does not include the French Vosk model archive, and speech recognition is not yet connected to the chat screen. The chat app works without it; the Vosk feature needs `vosk-model-fr-0.22.zip` under `app/src/main/assets/models/` plus a recording UI and microphone permission.

## Download

Download an installable test build from [GitHub Releases](https://github.com/j70313385-boop/Grand-sage/releases). On Android, open the downloaded APK and approve installation for the browser or file manager if Android asks. These debug builds are for testing, not Play Store distribution.

## Configure an AI provider

Choose a provider in the app, enter its model and API key, then save. Settings are kept separately for each provider. Leave the key field empty to retain the saved key; use **Supprimer la clé** to remove it.

- **OpenAI** uses the Chat Completions API.
- **Anthropic** uses the Messages API.
- **Google Gemini** uses `generateContent`.
- **OpenAI-compatible / personnalisé** accepts a base URL and model for OpenAI-compatible services such as OpenRouter, Groq, DeepSeek, Together, and local gateways.
- **Ollama local** uses its OpenAI-compatible endpoint. The default URL targets the Android emulator; on a physical phone, use the computer's private LAN address.

Provider protocols are not interchangeable just because they all issue API keys. The built-in connectors cover these common protocols; another provider with a different protocol needs a dedicated adapter. HTTPS is required except for local/private HTTP endpoints, for example an Ollama server on a LAN.

API usage may incur charges according to the provider. The app itself does not provide API credits.

## Phone skills and privacy

Grand Sage can open an installed app, search the web, open the phone dialer, prepare an SMS draft, schedule local reminders, call a contact by name, and search/play audio or video files already indexed on the phone. Contact access and media access are requested only when the matching command is used. A real call requires a clear confirmation and Android's call permission. SMS commands resolve the contact and open a prefilled draft; the app never presses Send.

The main screen is a responsive chat interface with a provider selector and quick prompt cards. API keys and advanced provider settings, along with the classic interface, remain available from the settings menu.

Reminders use Android notifications and are restored after a reboot. Android may delay them to save battery; notification permission is requested only when scheduling the first reminder. Grand Sage does not read other apps' screens, contacts, messages, or notification contents.

### Offline commands and optional screen control

Grand Sage can use an optional Android foreground microphone service and a customizable wake name. Open **Réglages > Réveil vocal et mode arrière-plan**, accept the explicit microphone consent, choose the wake name, response prefix, and phonetic tolerance, then grant notification and microphone permissions. The service prefers Android's on-device recognizer when available, requests offline recognition, retries transient failures with backoff, and provides an **Arrêter** notification action. The privacy consent explains that some Android recognition services may process audio over the network when on-device recognition is unavailable. Speech recognition availability depends on the Android implementation and language pack; wake mode is not a guarantee of always-on detection in every room, app, or manufacturer configuration. Android restricts microphone foreground services during boot, so re-enable voice wake manually after restarting the phone.

The chat input recognizes a small, fixed French command set before it contacts any AI provider. Examples: `ouvre YouTube`, `rappelle-moi de marcher dans 20 minutes`, `rappelle-moi d'appeler maman à 18h30`, `retour`, `accueil`, `ouvre les notifications`, `ouvre les paramètres rapides`, `appelle maman`, `écris à Alex pour lui dire que j'arrive`, `cherche la chanson Imagine dans mon téléphone`, and `télécharge l'application Spotify`. Simple local questions such as `quelle heure est-il ?`, `quelle est la date ?`, and `aide hors ligne` are answered on-device without an AI key or internet connection.

Calls are initiated only after a confirmation dialog, contact selection if needed, and Android's call permission. Message commands open an unsent, prefilled SMS draft; the user must press Send themselves. Local media search is limited to audio/video files indexed by Android MediaStore and launches the user's chosen media player. App download commands only open the official Google Play search results; the user chooses whether to install. Grand Sage does not download films/anime or bypass streaming-app controls. Every action requires an explicit user command, and Grand Sage does not initiate phone actions on its own.

For back/home/notification-shade actions and a user-requested exact-text tap in another app, tap **Activer le contrôle d’écran**, enable the service yourself in Android Accessibility settings, then configure the Android Accessibility button/shortcut. From another app, use that shortcut to open Grand Sage's small command panel, enter one precise French order and confirm it. Android requires this manual opt-in for cross-app control. The service only searches the current visible window after a specific tap is confirmed, does not store screen text, skips editable/password fields, and refuses common send/payment/delete/permission button labels. It does not read messages or contacts, type into other apps, take screenshots, or perform arbitrary background actions. You can turn the service off in Android settings at any time.

Offline command recognition is text-based. Voice recognition is not yet connected to the chat, and this repository does not include its offline French Vosk model.
