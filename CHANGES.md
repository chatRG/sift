# Changes from Clear SMS

Sift is a modified version of Clear SMS, originally published at
https://github.com/itsluminous/ClearSMS under the Apache License 2.0. This file
records the modifications, as required by section 4(b) of that licence. It is
not a complete commit log; see the repository history for that.

## Changed

- **Interface.** Allo (SIL OFL 1.1) is now the only typeface: every Material
  type role, OTP code, transaction amount, regex preview and notification
  layout uses it, with tabular figures for anything read digit by digit. The
  bottom navigation is a floating frosted-glass dock (Haze) over the content;
  tab lists, the compose FAB and snackbars reserve its clearance. Wallpaper
  dynamic color is opt-in rather than on by default.
- **OTP auto-delete default.** The existing OTP auto-delete setting now
  defaults to 2 days (previously off); the other cleanup groups keep messages
  forever by default.
- **Build.** `compileSdk` is 37.1 (API 37.1) and `minSdk` is 26 (Android 8.0),
  raised for the latest Compose, Coil, Haze and ML Kit GenAI AAR metadata;
  building needs SDK platform 37.1. The Gradle wrapper is 9.9.4, with AGP
  9.5.3, Kotlin 2.5.0, KSP 2.3.16 and Hilt 2.61.
- **Dependencies.** Compose BOM 2026.12.00 (Compose 1.13, latest Material3),
  Activity 1.13.0, Navigation 2.10.2, Lifecycle 2.11.1, core-ktx 1.20.0,
  Paging 3.5.3, Biometric 1.4.0, Coil 3.7.0, Haze 2.3.0 (blur moved to the
  `haze-blur` artifact; the floating dock uses `hazeBlur` with
  `HazeInput.Sources`) and ktlint Gradle plugin 15.0.1. Room, Work, DataStore,
  Coroutines, serialization, Material, desugar and test libraries were
  already current. Hilt's annotation processor classpath forces
  `kotlin-metadata-jvm` 2.5.0 so it can read Kotlin 2.5 metadata.

## Added

- **Message cleanup.** A preview-first cleanup centre under *Settings →
  Messages* with six groups: OTP codes, Spam, Promotional, Business, Bank &
  bills (messages linked to a transaction or reminder) and Personal numbers &
  contacts. OTP codes auto-delete after 2 days by default; every other group
  is Keep forever until the user opts it into auto-delete (7/30/90/180/365
  days), except Personal, which has no auto-delete option. Manual deletions
  and the daily `CleanupWorker` (which folds in the OTP worker) always go
  through a real message-list review, a "Move N messages to Recycle bin"
  confirm sheet, an undo snackbar and a device-local cleanup history (last 50
  runs). Auto rules skip pinned threads, threads with drafts, messages with
  attachments, messages with a live reminder and senders marked "Always keep
  this sender". Deleted messages go to the 30-day recycle bin, or are
  permanently deleted with a warning when the bin is off. Cleanup never
  touches transactions, reminders or finance facts; `rawSmsId` links survive.
- **Optional on-device AI suggestions.** Gemini Nano through Google ML Kit
  GenAI (`com.google.mlkit:genai-prompt:1.0.0`, proprietary, Google ML Kit
  Terms of Service) can suggest likely junk, looks fine or unsure with a
  reason in the Promotional and Business review lists and pre-select messages
  for the user. It is advisory only: it never applies deletions, runs no
  background jobs, and is not offered for OTP, Bank & bills or Personal. It
  works only on supported devices with AICore, and the app is fully functional
  without it. The dependency's transitive libraries declare the `INTERNET`
  permission; the debug and release manifest overlays remove it, so no app or
  library code can make network calls and no data leaves the device.
- **Spam filter.** A dedicated Spam folder, a "Report spam" / "Not spam"
  action, automatic quarantine (spam leaves the All view and never notifies),
  and an "Empty spam" action. Reporting is a reversible sender rule, not a
  delete; blocking keeps its own destructive, separately-confirmed path.
  Heuristics that file bulk marketing are vetoed by transactional DLT headers
  (`-T` / `-S` / `-G`), contacts and financial evidence, and the categorizer's
  invariants still lift OTPs, transactions and bills out of Spam.
- **DLT header parsing** (`-P` / `-T` / `-S` / `-G`), used by the spam
  heuristics and by the mixed-traffic warning.

## Fixed

- **OTP auto-delete now purges the phone's SMS store.** The scheduled
  `OtpAutoDeleteWorker` deleted rows straight through `MessageDao`, which
  removed them from the app's own database but left them in Android's Telephony
  provider. After a reinstall, or once another app held the default-SMS role,
  the "deleted" OTPs were still there. The worker now goes through
  `MessageRepository.deleteOtpOlderThan`, the same batched path that also syncs
  the provider delete.
- **Blocking a sender can no longer destroy a conversation.** With the recycle
  bin off, "Block" used to hard-delete every message in the thread, in the app
  and in the system SMS store, with no undo. Blocking now always moves the
  conversation to the recycle bin, and bins every live thread the sender owns
  rather than one arbitrary thread id (upstream #159).
- **Keyword blocking now applies to MMS.** The blocked-keyword list was checked
  on SMS only; an MMS whose body matched a blocked keyword still notified. Both
  the live download path and the history import now apply the same check as SMS
  (upstream #133).
- **SBI cheque-clearing debits are parsed.** `Chq 12345 for INR 500.00 recd in
  clearing debited from AC ... Avl bal INR ...` matched no rule, so the debit
  was missing from Finance and the running balance stayed stale. New bundled
  rule `sbi-cheque-clear-debit-01` (upstream #155).
- **Sentence capitalisation in the composer**, and a phone keypad plus "Next"
  on the recipient field (upstream #171).

## Rebranded

- The application is named **Sift**, with a new `applicationId`
  (`app.sift.sms`) so it installs beside Clear SMS. Every user-facing string
  resource in every locale uses the new name; the Kotlin package and database
  identifiers are unchanged, deliberately, so the app's data model and
  migrations stay identical to upstream.

## Removed

- The original author's personal payment endpoints (PayPal handle and UPI VPA)
  and their Settings rows.
- The "share rules with the developer" email address; sharing rules now opens
  the ordinary Android share sheet.
- The upstream F-Droid publishing recipe, store metadata and the original
  app's changelog history (`fastlane/`).
- The generated translation-coverage table, its enforcing test
  (`TranslationStatusTest`) and `scripts/translation_status.py`.
- Store badges, links and screenshots from `README.md`, which described the
  upstream distribution rather than this fork.

The upstream copyright and attribution notices, the `LICENSE` file, the
`NOTICE` file and all third-party MIT notices are retained unchanged.
