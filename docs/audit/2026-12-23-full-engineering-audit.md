# LAI full engineering audit and prioritized backlog — 2026-12-23

Scope: Phase 0 discovery, Phase 1 audit, Phase 2 backlog and the first Phase 3 implementation
slices, performed on branch `claude/lai-audit-improvements-bzo5uu` from `main` @ `1c7c3a4`.

Status vocabulary (repository standard): **PASS** verified, **FAIL** verified failure,
**INCONCLUSIVE** insufficient evidence, **BLOCKED** cannot proceed. No physical device was
available to this session; every device statement below is either quoted from existing
`docs/device-results/` evidence or marked INCONCLUSIVE.

## 1. Evidence-based implementation inventory (Phase 0)

| Area | Source | Tests | State (evidence) |
|---|---|---|---|
| App shell / Compose UI | `app/` (MainViewModel ~2.1k lines) | 2 JVM test classes | Implemented; build verified (CI). Redesigned in this branch (§4). |
| Tool contracts, parser, policy, audit ledger | `core/contracts`, `core/policy` | 118 + 25 JVM tests | Implemented; PASS locally (165 JVM tests) and in CI. |
| Scheduler, thermal governor, memory estimator | `core/scheduler` | 20 tests | Implemented; PASS. |
| Model catalog (signed, embedded fallback) | `core/model`, `catalog/` | 1 test + `validate_model_catalog.py` | PASS (revision 6, 2 models). |
| Downloads (only network module) | `platform/download` | 4 → 13 tests | Implemented; defects fixed in this branch (§3). |
| Hash-chained tool audit storage | `platform/audit` | 1 class | Implemented; capacity defect open (P1-7). |
| Accessibility authority | `platform/accessibility` | none | Implemented; no automated tests. |
| Shizuku elevated authority | `platform/shizuku` | none | Implemented; hardened in this branch (§3). |
| Chat history | `platform/history` | 1 class | Implemented. |
| Workspace (SAF folder, settings, discovery) | `platform/workspace` | 1 class | Implemented. |
| llama.cpp JNI runtime | `runtime/llama` (C++ ~1.6k lines) | `check_native_inference_contract.py` only | CPU: device-validated historically; latest CPU-pinned build (413) **not** device-tested (PROJECT_STATE 2026-10-04). |
| Vulkan / OpenCL / Hexagon adapters | `runtime/llama/src/main/cpp/*_backend.cpp` | none | Vulkan: device FAIL (driver crash). OpenCL: device FAIL (`clGetPlatformIDs()` never returns). Hexagon: experimental device PASS without reply-correctness record. None production-ready. |
| Bangla OCR | `runtime/ocr` (Tesseract 4 fast ben+eng) | 1 class | Implemented; **no real-image device result** (INCONCLUSIVE). |
| Orchestrator | `runtime/orchestrator` | none | Implemented; covered indirectly by policy tests. |
| Plugins API | `plugins/api` | 1 test | Contract only. |
| Android instrumentation tests | — | **none exist** | Gap (P2-12). |
| CI | `.github/workflows/android_build.yml` | — | Policy job + Kotlin/C++/APK compile, unit tests, `lintDebug`; PASS on this branch (run 51341888257). |

Git: 60 commits visible (shallow history), only `main` and this branch, no app release tags
(`catalog-v1` only; README's "v0.9.7 production-signed release" is not a tag in this repository).
Open PRs are all dependency bumps (#44, #46, #54, #55, #57) plus older draft PRs (#16–#39); #57
(androidx group) fails CI on `main`.

## 2. Audit findings by domain (Phase 1)

### A. Architecture
- Module boundaries are clean and enforced by `scripts/check_architecture_boundaries.py` (network
  only in `platform:download`, JNI only in `runtime:llama`, Shizuku only in `platform:shizuku`). PASS.
- `MainViewModel` is a 2.1k-line god object mixing chat, models, downloads, assist, diagnostics and
  qualification hooks (P2-10).
- Dead presentation scaffolding (`ui/AppShell.kt`, `ui/screens/*`, a second `LaiTheme`) was never
  wired in. Removed in this branch.

### B. AI runtime
- Session: KV-prefix reuse, chunked prefill, cancellable decode, sampler guard, KV reset on any
  exception — correct by inspection.
- JNI `generate()` could call back into Java with an exception pending (undefined behaviour / CheckJNI
  abort). Fixed (P1-5).
- `g_last_error` is a single global shared by all sessions and threads (P2-13).
- Prefill batch is fixed at 32 tokens to bound cancel latency; prefill throughput impact needs
  device measurement (P2-14, INCONCLUSIVE).
- Generation blocks a `Dispatchers.Default` worker for the whole reply (P2-15).

### C. Hardware acceleration
- CPU arm64 is the only acceptable default; `VALIDATED_ACCELERATORS` is empty by default. PASS
  (fail-closed).
- Vulkan, OpenCL, QNN/Hexagon: see inventory. No change made; none may be marked ready.

### D. Android integration
- Model downloads run in WorkManager **without foreground execution**: Android stops ordinary
  workers after ~10 minutes, so multi-GB downloads only progress through repeated stop/retry
  cycles (P1-8).
- Accessibility config requests screenshots, gestures and interactive windows — consistent with
  the declared features; every interaction tool requires approval except scroll/read-only.

### E. Security and privacy (threat-model driven)
| Threat | Before | Now |
|---|---|---|
| Compromised/abused app process uses the shell-UID Shizuku service as a general command runner | Service executed **any argv** it received (policy only on the app side) | Service re-validates argv against the allowlist and checks the calling app id (P0-1, fixed) |
| Model asks to write out-of-range system settings | Any ≤80-char value accepted for allowlisted keys | Per-key value ranges (P1-6, fixed) |
| Model reads device identifiers via `settings.get` | Allowed without confirmation | `android_id`, Bluetooth address/name, input methods, accessibility list refused (P1-6, fixed) |
| Prompt injection approves its own action | Blocked: confirmation is app-side only, model-authored `confirmed` rejected | Unchanged (PASS) |
| Replay of an approved call | Blocked by fingerprint ledger | Unchanged (PASS) |
| Zero egress | `INTERNET` only in `platform:download`, inbound public artifacts only | Unchanged (PASS) |
| Audit ledger exhaustion | After ~1.3k approved actions or 2 MB the ledger refuses every append → tools permanently disabled | Fixed: anchored segment rotation (P1-7) |

### F. UI/UX
- Before: mixed Bangla/English text (≈200 hard-coded English strings in Kotlin, raw JSON shown as
  OCR "results", English exception messages in Bangla mode), glyph icons ("●◉◆", "⚙"), settings as
  one long unstructured list, no theme choice, no in-app language choice.
- Owner requirement (2026-12-23): full redesign with ideas from leading international apps (no
  copying); simple, well-organized settings with accurate explanations; Bangla locale 100% Bangla,
  English locale 100% English. Implemented in this branch (§4).

### G. Documentation and governance
- README "Current status" overstates the CPU state: it reports coherent Bangla output and ~20 tok/s
  as current, while `PROJECT_STATE.md` (2026-10-03/04) records incoherent replies on release 411 and
  an unverified CPU-pin fix (413). Version claims (v0.9.7 vs build 0.1.4xx vs default `0.2.0`) are
  inconsistent (P1-9).
- SKB (`soobujmiah/skb`) is outside this session's repository scope: **BLOCKED** for the Knowledge
  Return Review; candidate facts are listed in §6.
- Third-party registers exist (`THIRD_PARTY_*`, `MODEL_LICENSES.md`); CI produces a dependency
  listing (`sbom-*` artifact) but not a standard SBOM format (P2-16).

## 3. Prioritized backlog (Phase 2)

Each item: evidence → root cause → impact → risk → solution → acceptance → tests.

### P0
**P0-1 Privileged service accepts arbitrary argv — FIXED (PASS: unit tests, CI compile).**
`platform/shizuku/.../PrivilegedUserService.kt` ran `ProcessBuilder(argv)` for any caller-supplied
argv as the shell/root UID. Root cause: policy enforced only in the app process. Impact: any code
able to reach the binder could run arbitrary shell commands. Solution: `ShellCommandPolicy.isApprovedArgv`
(recognize + recompile, exact match) enforced inside the service, plus `Binder.getCallingUid()` app-id
check; user-service version bumped to reload. Acceptance: only compiler-producible argv runs.
Tests: `ShellCommandPolicyTest` (approved shapes, smuggled/extra/raw argv rejected).
Device check (INCONCLUSIVE): run an allowlisted Shizuku operation and confirm it still succeeds.

### P1
**P1-2 Pause/cancel left an orphaned download writer — FIXED.** `copyBounded` never checked
cancellation and `runCatching` swallowed `CancellationException`, so a paused/stopped worker kept
writing the `.part` file while a resumed worker could write the same file. Solution: cooperative
`stillWanted` check per buffer, socket `call.cancel()`, `runCatchingCancellable`. Tests:
`ResumeDecisionTest` (stops promptly; cancellation rethrown).

**P1-3 Corrupt staging file blocked downloads forever — FIXED.** After a SHA/size/magic failure the
`.part` file was kept, so every retry resumed onto bad bytes (or got HTTP 416 at full size). 206
responses were appended without checking `Content-Range`. Solution: discard staging on any integrity
failure; append only when `Content-Range` starts at the staged offset; verify a full-size staging
file without a Range request. Tests: `ResumeDecisionTest` (7 decision cases).

**P1-4 Hot phone froze the chat — FIXED.** In `sendMessage()` the SEVERE-thermal check ran after the
transcript entered `GENERATING`: the prompt was appended twice, an empty reply bubble stayed and the
app stayed busy until restart. Solution: check before changing state; persist the note. Acceptance:
SEVERE state shows one prompt + one note and the composer stays usable. Device check INCONCLUSIVE
(needs a hot device or thermal injection).

**P1-5 JNI upcall with a pending exception — FIXED (PASS: native contract script, `g++
-fsyntax-only`, CI C++ compile).**

**P1-6 Unbounded setting values and identifier reads — FIXED (unit tests).**

**P1-7 Tool audit ledger capacity — FIXED (PASS: 3 new ledger tests, 2 new repository tests).** `ToolAuditRepository` caps the ledger at 4,000 records /
2 MB and then refuses all appends, so approvals fail and proposals are disabled permanently.
Solution: segmented ledger — archive the full segment read-only and start a new segment whose genesis
is the archived tail hash (chain continuity), verify the newest segment fully and archived segments
by tail hash. Acceptance: >4,000 events keep working; tampering in the active segment is still
detected. Tests: JVM ledger tests for rotation and cross-segment continuity.

**P1-8 Long downloads without foreground execution — IMPLEMENTED (CI PASS; device
validation INCONCLUSIVE).** The worker now calls `setForeground` (falls back to ordinary background work
if Android refuses), declares the `dataSync` service type, and the Models screen asks for notification
permission on Android 13+ before a download (refusal only hides the notification). Original plan: `setForeground` with a
`dataSync` foreground-service notification (manifest `FOREGROUND_SERVICE_DATA_SYNC`,
`POST_NOTIFICATIONS` runtime request on Android 13+, localized notification). Acceptance: a 1+ GB
download completes without restarts while the app is closed. Device validation required.

**P1-9 Documentation overstates CPU state and versions (OPEN, docs-only).** Align README status with
`PROJECT_STATE.md` and state the real version source (`-Plai.versionName`).

### P2
- **P2-10** Split `MainViewModel` into chat, model, assist and diagnostics controllers behind the same
  `MainUiState` (no behaviour change; unit tests per controller).
- **P2-11 — FIXED (CI PASS, run 51348265546).** `ModelRepository.readRegistry()` returned an empty
  list on a corrupt registry and `writeRegistry()` deleted the file before renaming, hiding installed
  models after a crash. Now: fsync'd temp file, atomic rename, last-good backup used on read failure.
- **P2-12** No Android instrumentation/UI tests; add Compose UI tests for the four screens and the
  approval dialog (run in CI on an emulator when available).
- **P2-13 — FIXED (CI PASS).** `g_last_error` is now `thread_local`; Kotlin
  reads it on the same thread immediately after the failing call.
- **P2-14** Prefill batch size: benchmark 32/64/128 on the Snapdragon 8s Gen 4 (INCONCLUSIVE).
- **P2-15 — FIXED (CI PASS).** Native generation runs on a dedicated `lai-generate` thread
  instead of occupying a shared `Dispatchers.Default` worker for the whole reply.
- **P2-16** Emit a CycloneDX/SPDX SBOM in CI next to the existing dependency listing.
- **P2-17** Add zero-test modules to the coverage ratchet: `platform:accessibility` (selector
  matching), `runtime:orchestrator` (dispatch mapping), `platform:shizuku` (client JSON parsing).

### P3 (roadmap, architecture first)
Provider-independent AI gateway (contract exists in `core:contracts`), OpenAI-compatible localhost
API (must bind to loopback, require a per-session token and stay off by default), multi-model routing,
local RAG, Bangla OCR quality work, multimodal input, bounded agent execution
(Goal → Plan → Context → Step → Policy → Permission → Execute → Observe → Verify, each step through
the existing parser, policy, approval and audit ledger). None is started in this branch.

## 4. UI/UX redesign (implemented in this branch)

- Bottom navigation with four destinations: **Chat**, **Models**, **Assist**, **Settings**.
- Chat: model status line in the top bar, a readiness banner that names the single next step,
  welcome state with suggestion chips, asymmetric bubbles, a thinking indicator instead of an empty
  bubble, selectable replies, send/stop icon buttons, history sheet with delete.
- Models: download progress card, installed models (start/stop, keep a copy, delete with
  confirmation), verified catalog with "Recommended" badge and memory need; catalog identifiers only
  in developer mode.
- Assist: permissions first (screen access, Shizuku) with status pills; try-it actions with readable
  results; tool list with risk and approval requirement; Xiaomi/Redmi/Poco tip only on those phones.
- Settings: appearance and language (theme: phone/light/dark, persisted; per-app language via
  `locales_config`), replies, privacy and safety (action suggestions, audit record state), folder,
  help and support exports, advanced (developer mode with runtime details), about.
- Localization: every visible string is a resource; `values/` is English, `values-bn/` is Bangla.
  `scripts/check_localization.py` (run by `validate_repo.sh`) fails the build if keys or
  placeholders differ or if any Latin letter appears in Bangla text. Developer-mode runtime details
  intentionally keep technical identifiers (backend names, model ids).

Device validation (owner-operated, INCONCLUSIVE until done): install the CI debug APK, switch phone
language Bangla↔English and App language in Settings, check every screen for clipped or mixed text,
dark/light themes, TalkBack labels on navigation and icon buttons.

## 5. Verification log

| Check | Result |
|---|---|
| Local pure-JVM tests (contracts, policy, scheduler, model, plugins) | PASS — 165 before, 170 after this branch's additions (0 failures) |
| Local download policy tests (`BoundedStreamCopyTest`, `ResumeDecisionTest`) | PASS — 13 |
| `bash scripts/validate_repo.sh` (boundaries, native contract, catalog, docs, localization, source) | PASS |
| Native `native_inference.cpp` syntax check (`g++ -fsyntax-only` with JDK JNI headers) | PASS |
| CI run 51341888257 (P0/P1 fixes): policy, Kotlin/C++/APK, unit tests, lint, debug APK | PASS |
| CI run 51344375289 (UI redesign): policy, Kotlin/C++/APK, unit tests, lint, debug + release APK | PASS |
| CI run 51345762564 (foreground downloads): full pipeline incl. release APK | PASS |
| CI run 51348265546 (head `5c76fb2`: registry backup, thread-local native error, generation thread): tests, lint, debug + release APK (`lai-release-471`, `lai-debug-471`) | PASS |
| Any physical-device measurement (speed, memory, thermal, battery, offline) | INCONCLUSIVE — no device access |

## 6. Release readiness (Phase 5)

Verdict: **not ready for a stable release** — build quality is good, but the gates that matter to
users are unverified on hardware.

| Check | Status | Note |
|---|---|---|
| Build reproducibility | PASS | Pinned toolchain (Gradle 9.6.0, NDK 27.0.12077973, CMake, llama.cpp `ad1de39e`) built twice from this branch. |
| Dependency integrity | PASS (with caveat) | Versions pinned in the catalog; OCR data and SDK fetches pinned by SHA; no Gradle dependency verification metadata (P2-16). Dependabot PR #57 fails CI on `main`. |
| Version consistency | PASS (by design) | `versionCode` = CI run number (monotonic); release `versionName` = tag or `0.1.<run>`; debug `0.6.<run>`. README no longer claims a different current version. |
| Security posture | PASS for reviewed scope | P0/P1 fixes above; zero-egress boundary intact. |
| Documentation accuracy | PASS for touched areas | README status corrected; older narrative docs still contain historical claims marked as history. |
| Feature completeness | FAIL | CPU reply correctness on the current build is unverified since the October incoherent-reply report; OCR quality has no real-image result; accelerators not qualified. |
| Installation / upgrade | INCONCLUSIVE | Release APKs from non-tag builds use the deterministic test key (install over earlier test builds, not over production-signed v0.9.x). |
| Crash and recovery | INCONCLUSIVE | Fixed code paths (thermal stuck state, JNI callback, registry backup) need device confirmation. |
| Regression coverage | PARTIAL | JVM tests strong for policy/ledger/download rules; no instrumentation or UI tests (P2-12). |
| Licensing | PASS with open item | Registers include llama.cpp, Tesseract4Android, models; Tesseract transitive notices (Leptonica, libjpeg, libpng) still flagged for review before production distribution. |

Owner-operated validation steps (one at a time, in order):
1. Install the release APK from the latest green Actions run of this branch (`lai-release-<run>`).
2. Models → download or import the recommended Qwen model → Start. Expect "Ready" in Chat.
3. Chat → send "হাই" and "আজকের আবহাওয়া কেমন হতে পারে, সহজভাবে বলো". Expect a coherent Bangla reply
   (this closes the 2026-10-04 CPU acceptance gate if it passes).
4. Settings → App language → switch Bangla/English; check every screen for mixed or clipped text.
5. Settings → Theme → Light and Dark.
6. Assist → turn on screen access → Read the screen; confirm readable text appears.
7. Models → start a download, press Home, wait; confirm the progress notification and completion.

## 7. Knowledge Return Review (for SKB — BLOCKED, not written)

Candidate durable facts: privileged service now re-validates argv; download resume rules (exact
Content-Range offset, staging discarded on integrity failure); thermal SEVERE stuck-state root cause;
localization gate and pure-Bangla rule; audit ledger capacity limit (open).
