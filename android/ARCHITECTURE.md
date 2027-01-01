# Android Architecture Guidelines

These guidelines define the package structure, naming, file organization, state management, theming, resource, and testing conventions for Haus Media and future Android apps built in the same style.

---

## 1. Core Principles

- **Minimal dependencies by default.** Prefer platform and Jetpack primitives (`HttpURLConnection`, `org.json`, `SharedPreferences`, `NsdManager`, `WorkManager`, `MediaSession`, Compose) over heavier frameworks (Hilt, Retrofit, Room) until a concrete requirement justifies the added complexity and APK size.
- **Single module until scale demands otherwise.** Keep code in `:app` with `internal` visibility as the default. Split into additional Gradle modules only when build times, team boundaries, or multi-app sharing justify it.
- **Pure logic stays Android-free.** Keep filtering, formatting, reconciliation, and validation functions free of Android imports so they remain fast and testable on the JVM (`src/test/`).
- **One UI codebase for phone and TV.** Branch form-factor behavior via `LocalIsTv` inside shared theme/UI primitives rather than duplicating screens.
- **Safe release defaults.** Keep `isMinifyEnabled = true`, `isShrinkResources = true`, `allowBackup="false"`, `jniLibs.useLegacyPackaging = false`, and `.debug` application ID suffixes.

---

## 2. Package Structure

All Kotlin sources live under the app's base namespace (e.g., `haus.media`). Use the following subpackage layout:

```text
haus/media/
├── HausAndroidViewModel.kt       # Top-level app AndroidViewModel (split per feature if it grows past ~400 lines)
├── app/                          # Entry point, root shell, navigation routes, app-wide dialogs
│   ├── MainComponentActivity.kt
│   └── HausApp.kt                # Routes, NavHost, snackbar/toast host, root insets, ConflictDialog
├── ui/
│   ├── theme/                    # Theme-specific code ONLY (colors, spacing tokens, LocalIsTv, ColorSchemes, HausTheme)
│   │   └── Theme.kt
│   ├── component/                # Reusable composable UI components — ONE component per file
│   │   ├── Action.kt
│   │   ├── Brand.kt
│   │   ├── CastButton.kt
│   │   ├── CastSheet.kt
│   │   ├── Confirm.kt
│   │   ├── Cover.kt
│   │   ├── DetailsSheet.kt
│   │   ├── GlyphButton.kt
│   │   ├── Input.kt
│   │   ├── Label.kt
│   │   ├── MobileBar.kt
│   │   ├── Note.kt
│   │   ├── Page.kt
│   │   ├── Section.kt
│   │   └── Symbol.kt
│   └── screen/                   # All user-facing screens
│       ├── ConnectScreen.kt
│       ├── LibraryScreen.kt      # LibraryScreen, internal FilterStrip, private TitleCard
│       ├── MetadataSettingsScreen.kt # MetadataSettingsScreen, private OptionRow
│       ├── PlayerScreen.kt       # PlayerScreen, private TvTimeline
│       └── SettingsScreen.kt
├── model/                        # Immutable domain models, pure helpers, and JSON mappers
│   ├── CatalogState.kt           # CatalogState, createCatalogState()
│   └── Title.kt                  # SAMPLE_ENDPOINT, DOWNLOADS_ENDPOINT, ProgressConflict, Title, toTitle(), toJson(), matching(), formatDurationClock(), joinMetadataFields()
├── data/                         # Repositories, HTTP, persistence, caching, sync rules, workers
│   ├── DownloadCoroutineWorker.kt # WorkManager CoroutineWorker for background transfers
│   ├── DownloadStore.kt          # Download, SyncAction, reconcileProgress(), DownloadStore
│   └── LibraryRepository.kt      # AccessEndedIOException, progressWriteScope, LibraryRepository
└── platform/                     # Android/hardware/SDK integrations and services
    ├── CastOutputManager.kt      # LibVLC Cast renderer discovery/selection
    ├── CastService.kt            # Foreground MediaSession Service
    ├── Nearby.kt                 # Server, DiscoveryState, discoverNearbyServers()
    ├── PlaybackController.kt     # LibVLC playback session controller
    └── VlcIntent.kt              # Scoped media handoff to the VLC Android app
```

### Dependency direction

Keep dependencies flowing cleanly downward so pure code and UI stay decoupled:

```text
app  ──▶  ui/screen  ──▶  ui/component  ──▶  ui/theme
 │            │                │
 └────────────┴────────────────┴──▶  HausAndroidViewModel / model / data / platform
```

- `model/` must not import `ui/`, `data/`, `platform/`, `app/`, or Android framework classes.
- `ui/theme/` must contain **only** theme-specific code (no widget/component composables).
- `ui/component/` holds reusable composables used across multiple screens (or promoted design-system primitives), **each in its own file**.
- `data/` and `platform/` must not import `ui/`.

---

## 3. File Organization

- **One primary type or screen per file.** Do not bury secondary screens or shared sheets inside unrelated files.
- **File name matches primary type name.** For example, `LibraryRepository` lives in `LibraryRepository.kt`, `MainComponentActivity` in `MainComponentActivity.kt`.
- **Screen-private composables stay co-located.** Helpers used by only one screen (e.g., `TitleCard`, `TvTimeline`, `OptionRow`) remain `private` in that screen's file. Move a composable into `ui/component/` in its own file as soon as a second screen reuses it.
- **Keep serialization together.** Place `JSONObject.toTitle()` and `Title.toJson()` in the same file (`model/Title.kt`).
- **Top-to-bottom file order:**
  1. `package` and `import` statements
  2. Public/`internal` constants and data models
  3. Primary class or top-level `@Composable`
  4. Secondary/private `@Composable`s and helpers
  5. `companion object` / mapping extensions
- **Target file size:** Aim for ~150–350 lines; treat ~400 lines as a signal to split.

---

## 4. Naming Conventions

Err on the side of **verbosity and clarity**. Readers should understand a class, property, parameter, or boolean without jumping to its definition.

### Packages

- Use **all lowercase, singular nouns** for every package (`app`, `data`, `model`, `platform`, `ui`, `ui.component`, `ui.screen`, `ui.theme`).

### Exact Superclass Suffixes

Any class that extends a framework or library base class must end with the **exact superclass name**:

| Superclass | Class Name |
| --- | --- |
| `AndroidViewModel` | `HausAndroidViewModel` |
| `ComponentActivity` | `MainComponentActivity` |
| `Service` | `CastService` |
| `CoroutineWorker` | `DownloadCoroutineWorker` |
| `IOException` | `AccessEndedIOException` |

### Role Suffixes for Plain Classes & Types

Classes that don't inherit from a framework base class still carry an explicit role suffix describing what they are:

| Role | Suffix | Examples |
| --- | --- | --- |
| Data access / network + caching | `Repository` | `LibraryRepository` |
| Local persistence / queue store | `Store` | `DownloadStore` |
| Hardware / discovery / SDK coordinator | `Manager` | `CastOutputManager` |
| Stateful session / lifecycle driver | `Controller` | `PlaybackController` |
| Immutable UI / flow state snapshot | `State` | `CatalogState`, `DiscoveryState` |
| Action / decision enum | `Action` | `SyncAction` |
| Qualified domain event / conflict | Descriptive noun | `ProgressConflict` |
| Screen file & composable | `Screen` | `LibraryScreen`, `PlayerScreen`, `ConnectScreen`, `SettingsScreen`, `MetadataSettingsScreen` |
| Modal / sheet / dialog | `Sheet` / `Dialog` | `DetailsSheet`, `CastSheet`, `ConflictDialog` |
| Plain record / domain model | Singular noun | `Title`, `Server`, `Download` |

### Variables, Parameters, Booleans & Constants

- **Avoid single- or two-letter names.** Write `connection` instead of `c`, `playback` instead of `p`, `normalizedQuery` instead of `q`, `charsRead` instead of `n`, `exception` instead of `e`, `isTv` instead of `tv`, `totalSeconds` instead of `s`, `durationMillis` instead of `ms`.
- **Avoid cryptic abbreviations.** Prefer `sharedPreferences`, `navController`, `snackbarHostState`, `wakeLock`, `mediaSession`, `mediaPlayer`, `partialFile`, `etagFile`.
- **Prefix booleans with `is`, `has`, `can`, `should`, or `are`.** Examples: `isSampleLibrary`, `isServerLibrary`, `isCastPickerVisible`, `isReady`, `isPaused`, `areControlsVisible`, `isSeekable`, `hasUnsavedProgress`, `isAudio`, `isMusic`, `shouldRestart`.
- **Prefix `CompositionLocal` properties with `Local`.** Example: `LocalIsTv` (matches Compose conventions like `LocalContext`, `LocalDensity`, `LocalView`).
- **Include units in numeric names** where ambiguity is possible: `durationMillis`, `positionMillis`, `fontSizeSp`, `sizeDp`, `gutterPixels`, `progressPercent`.
- **Acceptable short forms:** Universal identifiers (`id`, `url`, `uri`, `ip` — qualified like `titleId` or `serverRootUrl` when multiple appear in scope), `_` for unused catch/lambda parameters, and `it` inside concise single-line lambdas (use named lambda parameters for multi-line or nested lambdas).
- **Visibility:** Default to `internal`; `private` for file-local helpers; `public` only for manifest components & test entry points.
- **Constants & resources:** `UPPER_SNAKE_CASE` for `const val` (`SAMPLE_ENDPOINT`, `URL_KEY`); `PascalCase` for Compose theme tokens and `CompositionLocal`s (`MobileMargin`, `LocalIsTv`); `ic_<name>` for vector icons; `<feature>_<purpose>` for strings.
- **Tests:** `<Target>Test` (JVM) / `<App/Feature>UiTest` (instrumented); descriptive camelCase test names.

---

## 5. Theme & UI Conventions

- **All theming lives in `ui/theme/Theme.kt`.** Define color tokens (`Navy`, `Panel`, `Steel`, `Slate`, `Cloud`, `Muted`, `Ice`), spacing tokens (`MobileMargin`, `MobileGap`), `LocalIsTv`, `SheetProperties`, `mobileColorScheme`, `tvColorScheme`, and `HausTheme` exclusively there.
- **No UI widgets in `Theme.kt`.** Reusable composables belong in `ui/component/`, one per file.
- **Insets & edge-to-edge:** Apply `WindowInsets.safeDrawing` once at the root shell (`HausApp`). Child app bars (`MobileBar`) use `windowInsets = WindowInsets(0)`. Pass `SheetProperties` to `ModalBottomSheet` so system bar icons match the dark theme.
- **Standard page layouts:** Use Material 3 `Scaffold` for screens with a top bar, apply its content padding, and set `contentWindowInsets = WindowInsets(0)` because the root already handles system insets. Full-screen experiences such as the player may use their own layout.
- **Phone & TV ergonomics:** Keep mobile touch targets at least `48.dp`, provide visible focused borders/states (`Ice`) for TV D-pad controls, and manage initial/restored focus explicitly with `FocusRequester`.
- **Component signatures:** Place `modifier: Modifier = Modifier` as the first optional parameter and the primary callback lambda last when idiomatic.

---

## 6. Strings & Resources

- **Single `strings.xml`.** Keep all user-facing strings (including Compose labels, accessibility content descriptions, snackbar/toast messages, notification text, and channel names) in `app/src/main/res/values/strings.xml`, grouped by feature comments (`<!-- Library -->`, `<!-- Cast -->`, etc.).
- **Use plurals** (`<plurals>`) for counts such as `library_title_count`.
- **Keep protocol/logic values in Kotlin.** Filter identifiers (`"All"`, `"Recent"`, `"Downloaded"`), JSON field keys, route keys (`Routes.*`), and server state strings (`"allowed"`, `"pending"`, etc.) are not user-facing prose and stay as code constants.
- **Format placeholders explicitly** (`%1$s`, `%1$d`) and escape literal `%` as `%%`.

---

## 7. State, Concurrency & Data Conventions

- **ViewModel ownership:** `HausAndroidViewModel` owns lifecycle-aware state and coordinates `data/` and `platform/`. Avoid placing raw HTTP, JSON parsing, or file I/O inside ViewModels or composables.
- **Observable types:**
  - `StateFlow` for asynchronous/background state (`catalogState`, `downloadStates`), always collected with `collectAsStateWithLifecycle()`.
  - `SharedFlow` (buffered) for one-shot messages (`userMessages`).
  - Compose `mutableStateOf` for synchronous UI-thread state (`PlaybackController` flags, `searchQuery`, `isCastPickerVisible`).
- **Ordered I/O:** Use named bounded dispatchers (`libraryIoDispatcher = Dispatchers.IO.limitedParallelism(1)` for write-then-read ordering, `imageDecodeDispatcher = Dispatchers.IO.limitedParallelism(3)` for bounded image decoding).
- **Explicit errors & conflicts:** Map protocol status codes to domain types at the boundary (`403` → `AccessEndedIOException`, `409` → `ConcurrentModificationException`, offline sync → `SyncAction.PULL / PUSH / ASK`). Always rethrow `CancellationException`.
- **Centralized routes:** Define navigation route constants in `Routes` (`app/HausApp.kt`) rather than scattering raw string literals.

---

## 8. Tooling, Linting & Testing

- **Formatting:** Enforce `ktlint` (with `android.set(true)`) via Gradle and shared `.editorconfig` rules (`ktlint_standard_no-wildcard-imports = disabled`, `ktlint_standard_function-naming = disabled`).
- **Dependency management:** Declare all versions, libraries, and plugins in `gradle/libs.versions.toml`.
- **Tests:**
  - `src/test/` (JVM): Fast unit tests for pure domain logic (`LibraryTest` covers filtering, metadata classification, formatting, and offline sync reconciliation).
  - `src/androidTest/` (Compose UI): Core flows across **both** mobile (touch targets, gestures, search, sheets) and TV (D-pad focus, remote playback keys) using the bundled `SAMPLE_ENDPOINT` library.
  - Cross-package / end-to-end tests live in the root package (`haus.media`); unit tests targeting a single package may mirror that package.
