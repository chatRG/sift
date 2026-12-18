# Sift

An offline SMS app for Android that sorts your inbox, turns bank messages into a spending view, and keeps OTPs out of the way.

## What it does

Sift takes over as your default SMS app. Incoming messages are sorted into Important, Promotional, Personal, OTP, Unknown and Spam by a rules engine of plain JSON regexes, so every filing decision is a rule you can read and edit. Bank and card messages are parsed into a finance view of accounts, cards and spend, with bills and due dates in a separate alerts tab.

All of it runs on the device.

- SMS and MMS send and receive, dual-SIM, scheduled sending, per-thread drafts.
- Transparent categorisation — every rule is inspectable JSON, no ML black box.
- Finance dashboard, balance tracking and bill reminders built from bank SMS.
- OTP notifications with copy, optional auto-copy and auto-delete.
- A Spam folder that keeps bulk marketing out of the inbox: one-tap Report spam and Not spam, and a confirmed Empty spam. Nothing is deleted automatically.
- Message cleanup: a preview-first cleanup centre under Settings → Messages. OTP codes auto-delete after 2 days by default; every other group (Spam, Promotional, Business, Bank & bills, Personal numbers & contacts) is kept forever unless you opt it into auto-delete (7/30/90/180/365 days; Personal has no auto-delete option). Every deletion is reviewed in a real message list, confirmed, undoable, recorded in a device-local history (last 50 runs) and moved to the 30-day recycle bin. Auto rules skip pinned threads, threads with drafts, messages with attachments, live reminders and senders marked "Always keep this sender".
- Optional on-device AI suggestions (Gemini Nano via ML Kit GenAI, supported AICore devices only): advisory verdicts in the Promotional and Business review lists. They can suggest likely junk, looks fine or unsure with a reason and pre-select messages, but never apply a deletion themselves; the app works fully without them.
- Blocked senders and keywords, a 30-day recycle bin, local backup and restore.

## Screenshots

Captured from the debug build on an Android 15 emulator, with a synthetic SMS corpus (no real messages):

| Inbox | Spam | Finance | Conversation |
| --- | --- | --- | --- |
| <img src="docs/screenshots/inbox.png" width="190" alt="Sift inbox: OTP banner, category tabs and sorted messages"> | <img src="docs/screenshots/spam.png" width="190" alt="Sift Spam folder with Empty spam"> | <img src="docs/screenshots/finance.png" width="190" alt="Sift Finance dashboard with masked balances"> | <img src="docs/screenshots/conversation.png" width="190" alt="HDFC Bank conversation with a parsed debit alert"> |

## Privacy

Sift is fully offline: the app does not request the `INTERNET` permission and ships no HTTP client. Sift sends no telemetry; there is no analytics, crash reporting, ads or network calls. Parsing, categorisation, search, cleanup and the optional AI suggestions all run on the device, and backups are local files you choose the location of.

The optional Message cleanup AI suggestions bundle Google ML Kit GenAI (`com.google.mlkit:genai-prompt:1.0.0`), a proprietary library governed by the [ML Kit Terms of Service](https://developers.google.com/ml-kit/terms), together with the Play Services datatransport libraries it pulls in. It is used only on supported devices with AICore to run Gemini Nano locally; it is advisory, and the app is fully functional without it. The `INTERNET` permission those libraries declare is removed in the debug and release manifest overlays, so neither app code nor a bundled library can send anything over the network. No message content or other data leaves the device, and the AI never deletes anything — every cleanup deletion is confirmed by you.

The single network operation in the app is the one MMS cannot avoid — retrieving a picture message is a transaction the Android system's own MMS service performs with your carrier, over the carrier network, with no third party involved.

## Build

Requires JDK 17 and the Android SDK with platform 37.1. Gradle 9.9.4 comes from the wrapper; the build uses AGP 9.5.3, Kotlin 2.5.0 and Compose BOM 2026.12.00, with `compileSdk` 37.1 and `minSdk` 26 (Android 8.0).

```bash
# if ANDROID_HOME is not set
echo "sdk.dir=$HOME/Android/Sdk" > local.properties

./gradlew assembleDebug
```

The debug APK lands in `app/build/outputs/apk/debug/`. `./gradlew assembleRelease` produces a single R8-shrunk universal APK, unsigned unless the `SIGNING_*` environment variables are set. Checks:

```bash
./gradlew ktlintCheck lintDebug testDebugUnitTest
```

## Attribution

Sift is a fork of [Clear SMS](https://github.com/itsluminous/ClearSMS), copyright the Clear SMS contributors, licensed under the Apache License 2.0. The upstream copyright and third-party attribution notices are retained in [LICENSE](LICENSE) and [NOTICE](NOTICE). Modifications from the original are described in [CHANGES.md](CHANGES.md). The optional ML Kit GenAI dependency is proprietary and listed separately in [NOTICE](NOTICE).

## Licence

Apache License 2.0 for Sift's own source. See [LICENSE](LICENSE). The optional ML Kit GenAI dependency is covered by Google's ML Kit Terms of Service (see [NOTICE](NOTICE)).
