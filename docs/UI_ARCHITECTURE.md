# UI Architecture

LAI shall provide **one system with progressive disclosure** — not 15 top-level tabs.

## Current — Four-destination shell (redesign 2026-12-23)

`LaiApp` `Scaffold` (`imePadding()` once on the `Scaffold`, `contentWindowInsets` = `safeDrawing`
horizontal + top, `SnackbarHost` for one-shot notices (on Chat it is drawn inside the screen just
above the composer so it never covers the message box), bottom `NavigationBar` hidden while
`imeAnimationTarget` reports the keyboard opening). Destinations (`UiMode`):

*   **Chat** (`ChatScreen.kt`): top bar with the model status line and icon actions (reply settings,
    history, new chat); `ModelReadinessBanner` naming the single next step (choose a model / start
    the installed model); welcome state with localized suggestion chips; asymmetric bubbles with a
    thinking indicator in place of an empty reply; LAI-authored notes (tool results, hints) render as
    quiet centered text so they are never mistaken for model output; rounded composer with send/stop
    icon buttons; history sheet. The message list uses `reverseLayout` (newest item 0) so a streaming
    reply stays anchored to the bottom without a scroll command per token; tokens reach state every
    32 ms. The status line animates between idle, starting, thinking, writing and stopping.
*   **Models** (`ModelsScreen.kt`): CPU / GPU / NPU tabs (`ProcessorClass`), a status card per
    processor (ready, experimental, turned off after a crash, unavailable), model cards with runtime,
    parameters, quantization and size; run-on-processor uses `MainViewModel.loadModelOn` with a crash
    marker (`UiPreferences.acceleratorAttempt`). Also: download progress card (pause/cancel), installed models
    (start/stop, keep a copy, delete with confirmation), verified catalog with a Recommended badge and
    memory need; catalog identifiers and manual URL/SHA entry only in Developer Mode.
*   **Assist** (`AssistScreen.kt`): permissions first (screen access, Shizuku) with status pills, try-it
    actions (read screen text, look at layout) with readable results (`MainUiState.assistResult`, never
    raw JSON), the approval-gated tool list with risk labels, Xiaomi/Redmi/Poco tip only on those phones.
*   **Settings** (`SettingsScreen.kt`): grouped sections — appearance and language (theme phone/light/
    dark persisted by `UiPreferences`; "Colors and style" opens `AppearanceSheet`; one-tap language
    segmented control via `AppLanguageController`), replies
    (opens `QuickSettingsSheet`), privacy and safety (action suggestions switch, audit integrity),
    folder (SAF workspace), help and support exports, advanced (Developer Mode details), about.
*   **Dialogs/sheets:** `ToolConfirmationDialog` renders a localized summary from
    `PendingToolProposal.reviewTarget` (sanitized by `BuiltInToolCatalog.reviewTarget`), warning colours
    for sensitive/elevated risk; `QuickSettingsSheet`; chat history sheet.
*   **Components** (`ui/components/LaiComponents.kt`): `PageHeader`, `SectionLabel`, `SettingsGroup`,
    `SettingRow`, `SwitchRow`, `StatusPill`, `InfoCard`, `Tone` (risk colours reserved for warning/danger).
*   **Theme engine** (`ui/theme/`): `Theme.kt` resolves `ThemeMode` + `Appearance` (palette source
    LAI / wallpaper / custom seed, surface tint, bubble style, corner scale, text scale applied as an
    extra font scale, chat picture and dim). `SeedScheme` derives a full Material 3 scheme from one
    colour and enforces 4.5:1 contrast for text on accent fills. `ThemeAssets` imports pictures from
    the photo picker (bounded, decoded, scaled to 2048 px, re-encoded JPEG so metadata is dropped,
    private `files/theme/`, names validated by pattern) and writes/reads `lai-theme` JSON files.
*   **Motion** (`ui/components/Motion.kt`): `TypingDots`, `PulseDot`, `ShimmerText`, `pressScale`.
    Animated values are read only in draw or graphics-layer lambdas, so frames redraw without
    recomposition; Compose follows the system animation scale.
*   **Language** (`ui/AppLanguage.kt`): Android 13+ `LocaleManager.applicationLocales`; older phones
    store the tag and wrap the application and activity contexts, then re-create the activity.

### Localization rule

Every visible string is a resource. `values/strings.xml` is English only; `values-bn/strings.xml` is
Bangla only (no Latin letters). `scripts/check_localization.py`, run by `scripts/validate_repo.sh`,
fails when keys, string-array items or placeholders differ, or when Bangla text contains Latin letters.
The ViewModel builds notices from resources; lower-layer technical error text is appended only in
Developer Mode. Developer-Mode runtime details intentionally keep technical identifiers.

## Future — Progressive, not dumping

**Potential areas:** `Home, Chat, Agent, Tools, Files, Documents, Projects, Developer, Terminal, Knowledge, Models, Automation, Device, Settings`.

**Not every area is a top-level tab.** Use:
*   `NavigationBar` for `Home/Chat/Agent/Tools` only (like NpuHub `features/home` + `features/models` + `features/rag` + `features/runtime` + `features/ocr/textgen`).
*   **Contextual navigation:** `Agent` → `Task` → `Pipeline` → `Verify`; `Files` → `Documents` → `RAG` tab; `Developer` → `Terminal` → `Linux`.
*   **Command palette** (`Ctrl+K` + search, like NpuHub `benchmark` search) → `model.load`, `tool.screen.snapshot`, `file.search`.
*   **Progressive disclosure:** `Developer` hidden behind `developer_mode` switch; `Advanced manual model` (today) → `Model Manager` (tomorrow `CycloneDX`); `Knowledge Graph` behind `RAG`.

## State

`MainUiState` `StateFlow` immutable aggregate (`mode`, `themeMode`, `assistResult`, `input`, `messages`, `operation`, `accessibilityConnected`, `shizukuState`, `installedModels`, `chatSessions`, `toolProposalCounters`, `workspace`, `thermalGovernorDetail`, …). `ChatMessage.id` keys `LazyColumn`. `WindowInsets.imeAnimationTarget` drives `NavigationBar` visibility.

## Navigation Principles

`imeAnimationTarget` for `NavigationBar`, `LazyColumn` stable keys for streaming, `SettingsGroup`/`InfoCard` components, `Adaptive` `little 7 idle` not visible, `install -r` keeps `chatSessions` (`noBackupFilesDir`).
