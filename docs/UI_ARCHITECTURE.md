# UI Architecture

LAI shall provide **one system with progressive disclosure** — not 15 top-level tabs.

## Current — Four-destination shell (redesign 2026-12-23)

`LaiApp` `Scaffold` (`imePadding()` once on the `Scaffold`, `contentWindowInsets` = `safeDrawing`
horizontal + top, `SnackbarHost` for one-shot notices, bottom `NavigationBar` hidden while
`imeAnimationTarget` reports the keyboard opening). Destinations (`UiMode`):

*   **Chat** (`ChatScreen.kt`): top bar with the model status line and icon actions (reply settings,
    history, new chat); `ModelReadinessBanner` naming the single next step (choose a model / start
    the installed model); welcome state with localized suggestion chips; asymmetric bubbles with a
    thinking indicator in place of an empty reply; LAI-authored notes (tool results, hints) render as
    quiet centered text so they are never mistaken for model output; rounded composer with send/stop
    icon buttons; history sheet.
*   **Models** (`ModelsScreen.kt`): download progress card (pause/cancel), installed models
    (start/stop, keep a copy, delete with confirmation), verified catalog with a Recommended badge and
    memory need; catalog identifiers and manual URL/SHA entry only in Developer Mode.
*   **Assist** (`AssistScreen.kt`): permissions first (screen access, Shizuku) with status pills, try-it
    actions (read screen text, look at layout) with readable results (`MainUiState.assistResult`, never
    raw JSON), the approval-gated tool list with risk labels, Xiaomi/Redmi/Poco tip only on those phones.
*   **Settings** (`SettingsScreen.kt`): grouped sections — appearance and language (theme phone/light/
    dark persisted by `UiPreferences`; per-app language via `res/xml/locales_config.xml`), replies
    (opens `QuickSettingsSheet`), privacy and safety (action suggestions switch, audit integrity),
    folder (SAF workspace), help and support exports, advanced (Developer Mode details), about.
*   **Dialogs/sheets:** `ToolConfirmationDialog` renders a localized summary from
    `PendingToolProposal.reviewTarget` (sanitized by `BuiltInToolCatalog.reviewTarget`), warning colours
    for sensitive/elevated risk; `QuickSettingsSheet`; chat history sheet.
*   **Components** (`ui/components/LaiComponents.kt`): `PageHeader`, `SectionLabel`, `SettingsGroup`,
    `SettingRow`, `SwitchRow`, `StatusPill`, `InfoCard`, `Tone` (risk colours reserved for warning/danger).
*   **Theme** (`ui/theme/Theme.kt`): custom teal/indigo light and dark schemes, Bangla-friendly line
    heights, rounded shapes; `ThemeMode` = SYSTEM/LIGHT/DARK.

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
