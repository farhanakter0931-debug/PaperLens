# PaperLens — Android Research Paper PDF Reader (Firebase + GitHub APK)

PaperLens is a native Android app (Kotlin + Jetpack Compose + Material 3) for reading academic research papers with **Summary / Method / Results** briefs, **grounded Q&A**, and **live sentence highlighting directly on the PDF pages** — powered by **Firebase AI Logic** (with an optional **Direct Gemini API Key** mode) and automated **GitHub Actions APK builds**.

## Key Features

- **Native PDF Reader (`PdfRenderer`)** — Crisp high-DPI page rendering, swipe paging, pinch-to-zoom & double-tap zoom, pan, page stepper, and `ACTION_VIEW` support to open PDFs directly from Files, Drive, or email.
- **Word-Level Coordinate Indexing (`PdfBox-Android`)** — Maps every word to its normalized `(0..1)` PDF bounding box, supporting two-column academic layouts, ligatures, hyphenated line breaks, and rotated pages.
- **Firebase AI Logic (Default) + Direct API Key Fallback** — Powered by `com.google.firebase:firebase-ai` (`GenerativeBackend.googleAI()`) with App Check (`DebugAppCheckProviderFactory` for debug builds, `PlayIntegrityAppCheckProviderFactory` for release builds), so no raw API key needs to live inside the APK. Also supports a direct Gemini API key in **Settings** if `google-services.json` is not yet configured.
- **Summary, Method & Results Brief** — Structured JSON output with overview, bullet points, quantitative metrics strip, limitations, Copy & Share, and clickable source excerpts.
- **Ask Any Question + Live PDF Highlighting** — Multi-turn Q&A strictly grounded in the uploaded paper, showing a confidence badge, verbatim citations with page numbers, and one-tap **Highlight source / Highlight all** with a **Prev / Next** citation stepper:
  - **Amber** — Summary evidence
  - **Teal** — Method evidence
  - **Indigo** — Results evidence
  - **Golden Yellow** — Q&A answer sources
- **GitHub Actions APK CI/CD** — [`.github/workflows/build-android-apk.yml`](.github/workflows/build-android-apk.yml) builds `PaperLens-debug.apk` (or `release` via manual dispatch), uploads it as a GitHub Actions Artifact, and publishes it to a GitHub Release on pushes to `main` or `v*` tags.

## Firebase Setup

1. Create or pick a Firebase project (Project ID + Android app registered with package name `com.paperlens.app`).
2. Enable **Firebase AI Logic** (Gemini Developer API provider) in the Firebase Console or via CLI:
   ```bash
   npx -y firebase-tools@latest init ailogic
   ```
3. Download `google-services.json`:
   ```bash
   npx -y firebase-tools@latest apps:sdkconfig ANDROID <APP_ID> --project <PROJECT_ID> > app/google-services.json
   ```
4. **For GitHub Actions APK builds:** save the contents of `app/google-services.json` (raw JSON or base64-encoded) as a repository secret named **`GOOGLE_SERVICES_JSON`** under **Settings → Secrets and variables → Actions**.
   - When `GOOGLE_SERVICES_JSON` is present (or `app/google-services.json` is committed), Gradle automatically applies `com.google.gms.google-services` and activates Firebase AI Logic.
   - Without it, the APK still compiles cleanly and lets you use a **Direct Gemini API Key** in **Settings**.
5. For **debug APKs** with App Check enforcement enabled, copy the generated debug token from Logcat and register it under **Firebase Console → App Check → Apps → Manage debug tokens**.

## GitHub APK Build

Every push to `main` (or manual run from the **Actions** tab → **Build Android APK**) builds the APK on Ubuntu with JDK 17, Android SDK 35, and Gradle 8.9:

- **Actions Artifact:** `PaperLens-debug-apk` (retained 30 days)
- **GitHub Release:** `latest` (contains `PaperLens-debug.apk` ready to install on any Android 8.0+ / API 26+ phone)

## Local Build (Optional)

1. Install **Android Studio** (Ladybug or newer) with JDK 17 and Android SDK 35.
2. Open this folder and sync Gradle.
3. Run on an emulator or Android device.

## Notes

- Text extraction and coordinate highlighting require PDFs with a selectable text layer (scanned image-only PDFs are detected and reported clearly).
- Long papers are capped safely (~160k–170k characters) before sending to Gemini.
