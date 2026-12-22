# Grand Sage

Grand Sage is an Android assistant with configurable AI providers. API credentials are encrypted with an AES key held by Android Keystore and are not written to logs.

## Build

Open this directory in Android Studio and let it install the Android Gradle Plugin and Android SDK (API 35). Build and run the `app` configuration on an Android 8.0+ device.

GitHub Actions also builds a debug APK on pushes to any branch, pull requests, or manual dispatch. Download the `grand-sage-debug` artifact from the completed workflow run.

The repository currently does not include the French Vosk model archive, and speech recognition is not yet connected to the chat screen. The chat app works without it; the Vosk feature needs `vosk-model-fr-0.22.zip` under `app/src/main/assets/models/` plus a recording UI and microphone permission.

## Download

Download the latest installable test build from [GitHub Releases](https://github.com/j70313385-boop/Grand-sage/releases/latest). On Android, open the downloaded APK and approve installation for the browser or file manager if Android asks. These debug builds are for testing, not Play Store distribution.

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

Grand Sage can open an installed app, search the web, open the phone dialer, prepare an SMS draft, and schedule local reminders. The assistant may propose one of these actions in chat; the app shows a confirmation before carrying it out. Calls are never placed directly, and SMS messages are never sent directly: Android opens the dialer or message composer for the user to review.

Reminders use Android notifications and are restored after a reboot. Android may delay them to save battery; notification permission is requested only when scheduling the first reminder. Grand Sage does not read other apps' screens, contacts, messages, or notification contents.
