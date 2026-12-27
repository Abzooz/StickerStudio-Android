# Native Compose migration

Target branch: `native-compose-migration`
Source baseline: `main` at `f299d2c4aa953f74ceed37f1affd73e1d909e026`

## Architecture
- Android UI: Kotlin + Jetpack Compose only.
- No HTML, JavaScript, or WebView runtime.
- Keep the existing application ID, manifest intent filters, FileProvider, launcher assets, and Android 17 toolchain.
- Migrate operations into Kotlin repositories/services and expose them to Compose state holders/ViewModels.
- UI styling and button components will be implemented from the user's supplied HTML/CSS snippets after they are provided.

## Existing native operations to migrate from the previous MainActivity
- SAF tree access, directory listing, recursive JSON listing, read/write, copy, move, delete, and share.
- Incoming JSON intents (VIEW/SEND/SEND_MULTIPLE) with validation and direct editor navigation.
- TGS gzip decompression and Lottie JSON validation/conversion.
- Telegram pack URL parsing, token-based API requests, download queue, original-package download, JSON conversion, and progress reporting.
- Pack history read/check/save.
- WebP/video-to-Lottie JSON conversion helpers.
- Unique output naming and FileProvider sharing.

## Important
This is the native application shell only. The operations listed above are not yet connected to Compose. They must be migrated and tested before claiming feature parity or removing their source implementation from the migration history.
