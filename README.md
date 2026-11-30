# SheetForge — Android XLSX Scanner, OCR Table Extractor & Editor

**SheetForge** is a complete offline-first Android application built with **Kotlin** and **Jetpack Compose (Material 3)** for scanning, opening, editing, formatting, calculating, and re-exporting `.xlsx` spreadsheet workbooks—including 10,000+ row datasets and camera/photo OCR table extraction.

---

## Features

- **Device `.xlsx` Scanner & File Opener**:
  - Scans `.xlsx` files via MediaStore (`Downloads`), Storage Access Framework (`OpenDocumentTree` folder scan), and system document picker (`OpenDocument`).
  - Supports opening `.xlsx` files directly from WhatsApp, Gmail, or File Manager via Android `ACTION_VIEW`.
  - Built-in **corrupt file detection** (validates ZIP signature, `workbook.xml`, and XML integrity without crashing).
- **OCR Document to Table (CameraX + ML Kit)**:
  - Live camera capture (`CameraX`) or Gallery image picker (`Photo Picker`).
  - On-device **ML Kit Text Recognition** paired with `OcrTableParser` spatial row/column clustering to convert photographed tables/receipts directly into editable spreadsheet rows.
- **High-Performance 10,000+ Row Grid**:
  - Bidirectional scrollable grid powered by `LazyColumn` lazy row virtualization + synchronized horizontal scrolling.
  - Includes a one-tap **Load 12,000 Rows** benchmark workbook generator on the Home screen.
- **Full Spreadsheet Editing & Formulas**:
  - **Multi-sheet tabs**: Switch, add, rename, and delete sheets.
  - **Cell editing & validation**: Enforces `Text`, `Number`, and `Date` (`YYYY-MM-DD` / `DD/MM/YYYY`) validation.
  - **Formula Engine**: Live evaluation of `=SUM(...)`, `=AVERAGE(...)`, `=COUNT(...)`, single references, and basic arithmetic (`+`, `-`, `*`, `/`) with circular reference protection and automatic reference shifting when inserting/deleting rows or columns.
  - **Undo / Redo** history stack and **changed-cell highlighting** (amber dot + tinted cell).
  - **Copy & Paste** between cells (preserving value, formula, style, and validation type).
  - **Search, Column Sort & Column Filter**: Jump between search matches, sort ascending/descending (numeric & lexicographic), and filter rows per column.
  - **Cell Formatting**: Bold, Font Family (`Sans`, `Serif`, `Mono`), Font Size, Text Color, and Cell Fill Color—preserved in OOXML `xl/styles.xml`.
  - **Freeze Row 1 Header**: Pin header row while scrolling 10,000+ rows and persist `<pane state="frozen"/>` in exported `.xlsx`.
- **Security, Drafts & Version History**:
  - **Auto-Save Draft (30s)**: Automatically persists compressed drafts every 30 seconds via Room + GZIP file snapshots.
  - **Version History Backups**: Save manual or pre-export snapshots and restore any previous version.
  - **Sheet Password Protection**: Lock/unlock sheets with password (stored via SHA-256 + standard Excel 16-bit XOR `<sheetProtection>` hash).
- **Export Preview, Download & Share**:
  - Preview first rows & workbook stats, rename output `.xlsx`, save directly to `Downloads/SheetForge/`, and share via **WhatsApp**, **Email**, **Google Drive**, or Android Share Sheet (`FileProvider`).
- **Dark Mode & Bilingual UI (ID / EN)**:
  - Instant switching between **Bahasa Indonesia (ID)** and **English (EN)** plus **System / Light / Dark** themes persisted via DataStore.

---

## Project Structure

```text
app/src/main/java/com/example/
├── MainActivity.kt                  # Navigation Compose host, theme, ID/EN Localization, Share Intent launcher
├── model/
│   └── SpreadsheetModels.kt         # WorkbookDocument, SheetData, CellData, CellStyle, CellAddress
├── i18n/
│   └── AppStrings.kt                # Complete Indonesian (ID) & English (EN) string tables
├── engine/
│   ├── XlsxEngine.kt                # Streaming Zip + XmlPullParser/XmlSerializer .xlsx reader & writer
│   ├── FormulaEngine.kt             # =SUM, =AVERAGE, =COUNT evaluator & reference shifter
│   ├── OcrTableParser.kt            # Spatial bounding-box clustering for ML Kit OCR -> 2D table
│   └── CellValidator.kt             # Text/Number/Date validation & sheet password hashing
├── data/
│   ├── AppDatabase.kt               # Room database singleton
│   ├── Entities.kt & Daos.kt        # DraftEntity, VersionBackupEntity, RecentFileEntity
│   ├── WorkbookSerializer.kt        # GZIP + kotlinx.serialization snapshot storage
│   ├── PreferencesRepository.kt     # DataStore preferences (ThemeMode, AppLanguage)
│   └── StorageRepository.kt         # MediaStore/SAF scanning, Downloads export, FileProvider sharing
├── viewmodel/
│   └── MainViewModel.kt             # Editor state, Undo/Redo, 30s auto-save loop, Search/Sort/Filter, OCR
└── ui/
    ├── navigation/Routes.kt         # Type-safe @Serializable Navigation Compose routes
    ├── theme/                       # Color.kt, Type.kt (Plus Jakarta Sans + JetBrains Mono), Theme.kt
    └── screens/
        ├── HomeScreen.kt            # Scanner hub, draft restore, SAF folder/file pickers, 12k benchmark
        ├── OcrScannerScreen.kt      # CameraX + Photo Picker + ML Kit OCR table preview
        ├── EditorScreen.kt          # 10k+ row lazy grid, frozen header, formula bar, sheet tabs
        ├── EditorDialogs.kt         # Edit/validation, format, sort/filter, password & sheet dialogs
        ├── ExportPreviewScreen.kt   # Rename, stats summary, preview, Save to Downloads & Share
        ├── VersionHistoryScreen.kt  # Version snapshot timeline & restore
        └── SettingsScreen.kt        # Dark Mode & ID/EN language switcher
```

---

## Permissions

Declared in `app/src/main/AndroidManifest.xml` following Google Play scoped-storage compliance:
- `android.permission.CAMERA` — Requested at runtime only when opening live camera OCR scanning. Gallery OCR uses the zero-permission Android Photo Picker (`PickVisualMedia`).
- `android.permission.WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="28"`) — Used only on Android 9 and below for saving directly to the public `Download/SheetForge/` directory. Android 10+ uses zero-permission `MediaStore.Downloads` and Storage Access Framework (`SAF`).

---

## Setup & Running in Android Studio

1. **Prerequisites**:
   - **Android Studio** Ladybug / Meerkat or newer (AGP `9.1.x`, Gradle JDK 17/21).
   - Android SDK **36** installed (minimum supported device API **24** / Android 7.0+).
2. **Open Project**:
   - Launch Android Studio → **Open** → select the root `SheetForge` folder.
   - Wait for Gradle Sync to download dependencies (`CameraX`, `ML Kit Text Recognition`, `Room`, `DataStore`, `Navigation Compose`).
3. **Build & Run**:
   - Select an Android device or emulator (`API 24+`).
   - Click **Run ▶** (`app` configuration), or run from terminal:
     ```bash
     ./gradlew assembleDebug
     ```
4. **Run Unit / Robolectric Tests**:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ```
   *(In this cloud environment, invoke `gradle :app:testDebugUnitTest`.)*
