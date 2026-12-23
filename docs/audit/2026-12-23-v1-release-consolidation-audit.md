# LAI v1.0.0 release consolidation audit — 2026-12-23

Scope: 100% repository audit with **every open pull request and every remote branch**
reviewed, stale cleanup, documentation alignment, and the `v1.0.0` release gate.
Base: `main` @ `15986bc`. Consolidation branch: `arena/78815ae0-lai`.
Status vocabulary (repository standard): **PASS** verified, **FAIL** verified failure,
**INCONCLUSIVE** insufficient evidence, **BLOCKED** cannot proceed. No physical device
was available; every device statement is quoted from `docs/device-results/` evidence
or marked INCONCLUSIVE.

## 1. Repository baseline (verified 2026-12-23)

| Check | Result |
|---|---|
| `bash scripts/validate_repo.sh` on base `main` | **PASS** — architecture boundaries, native contract, model catalog (rev 6, 2 models), documentation policy, localization (pure Bangla/pure English), source-only 128 MB policy |
| Unit-test sources | 36 test files, 230 `@Test` methods (`core:*`, `platform:*`, `runtime:ocr`, `plugins:api`, `app`) |
| Android instrumentation tests | **none exist** (known gap P2-12 from the 2026-12-23 audit) |
| Local Android build | **BLOCKED locally** — no JDK/Android SDK in the audit environment; compilation is CI-only by design (`.github/workflows/android_build.yml`) |
| `main` CI at base | **PASS** (push runs for `64f0c8e` + repo-knowledge sync) |
| Git tags | `v0.1.0` … `v0.8.0`, `catalog-v1`. **No `v0.9.x` tag and no app GitHub Release exist** — README/STATUS claims of a “v0.9.7 production-signed release” refer to CI release builds, not repository tags. Corrected in this consolidation. |
| GitHub Releases | only `catalog-v1` (signed model catalog). No app APK release before v1.0.0. |
| Open issues | #17 (GPU qualification) — kept open, updated; it tracks real device work, it is not stale. |

## 2. Every open PR — disposition

12 PRs were open. “Merged” below means the PR’s content is on `main` after this
consolidation (by merge, cherry-pick, identical-change inclusion, or documented
salvage); PRs whose unique content was already superseded by newer `main` work were
closed with a per-PR explanation rather than merged blindly, because a blind merge
would have regressed the 2026-12-23 security/UI audit fixes (PR #58).

| PR | Title / head | State at audit | Unique content vs `main` | Disposition in v1.0.0 |
|---|---|---|---|---|
| #58 | Full audit fixes + UI redesign (`claude/lai-audit-improvements-bzo5uu`) | MERGED (already) | — | Base already contains it. Its branch then gained **7 further commits with no PR** (§3). |
| #57 | androidx group: core-ktx 1.20.0, compose-bom 2026.12.00, work 2.12.0 | OPEN, CI **FAIL** (old base) | 3 version lines | **Partially merged:** work 2.12.0 verified on compileSdk 36 and included. core-ktx 1.20.0 (and compose-bom 2026.12.00, blocked behind it) **deferred** — CI annotation: `androidx.core:core:1.20.0 requires a newer compileSdk` (`checkDebugAarMetadata` FAILED, run 51432586541). Needs the compileSdk-37 migration. PR closed; deferred part tracked in §7. |
| #55 | agp 9.5.0 → 9.5.3 | OPEN, CI PASS (old) | 1 line | Included identically; closed as superseded. |
| #54 | lukka/get-cmake 4.4.5 → 4.5.1 | OPEN, CI PASS (old) | 1 line (SHA-pinned) | Included identically; closed as superseded. |
| #46 | kotlin 2.4.21 + serialization 1.12.0 | OPEN, CI PASS (old) | 2 lines | Included identically; closed as superseded. |
| #44 | okhttp 5.4.0 → 5.5.1 | OPEN, CI FAIL (old base, pre-#58) | 1 line | **Deferred:** CI annotation (run 51431974500): `okhttp-android:5.5.1 requires a newer compileSdk` than this project's 36 (`:app:checkDebugAarMetadata` FAILED). Needs the compileSdk-37 migration (§7). PR closed. |
| #24 | actions/setup-java 5 → 6 | OPEN, CI FAIL (old) | 1 line | Included identically; closed as superseded. |
| #39 | Pin CPU inference to CPU device only (`fix/cpu-only-device-20261003`) | OPEN, CONFLICTING | Code commits `e2fe6c7` (CPU device pin) + `19250c1` (chat-template guard) are **already ancestors of `main`**; only 2 docs commits were missing | Docs commits cherry-picked (`9ea0d9c`, `e3775ed`); conflicts resolved keeping `main`’s newer wording + the Local Dream recheck record. PR closed. |
| #23 | GGEN capability boundary + tool mapping | OPEN, MERGEABLE (old) | `GGEN_TOOL_CAPABILITY_MAP.md` missing from `main` | File consolidated with provenance banner. PR closed. |
| #22 | Capability benchmark + GGEN-LAI boundary | OPEN, CONFLICTING | `docs/product/capability-tool-benchmark.md` missing; its `ggen-lai-boundary.md` draft is superseded by `main`’s canonical version | Missing file consolidated; canonical `main` boundary kept. PR closed. |
| #21 | GGEN provider integration contract (draft) | OPEN draft, CONFLICTING | `GGEN_INTEGRATION_CONTRACT.md` + `GGEN_PROVIDER_CONFORMANCE.md` missing; its `docs/README.md` rewrite deletes newer index content | Two missing files consolidated (still marked *Proposed*); `docs/README.md` rewrite **not** taken. PR closed. |
| #18 | Qualcomm OpenCL qualification probe (draft) | OPEN draft, CONFLICTING | Probe source + runbook missing; the rest is Aug-era `NativeInferenceEngine`/CI code superseded by #58 architecture | Runbook consolidated; probe source preserved **diagnostic-only, not compiled/called** at `runtime/llama/src/main/cpp/diagnostics/` (see §4). PR closed. |
| #16 | Phase 2 Material 3 integration | OPEN, CONFLICTING | UI code superseded by the Dec redesign (#58 removed `AppShell`/`ui/screens`); warptile patch already in `main` as `ggml-vulkan-clamp-warptile.patch` | Handoff doc consolidated (historical banner) + 2026-08-21 warptile qualification result appended to the GPU/NPU audit doc. UI code **not** merged (would resurrect deleted scaffolding). PR closed. |

All six Dependabot PRs were applied together on the consolidation branch so the
combined configuration (not each bump against a months-old base) is what CI verifies.
Result (CI runs 51428775003 → 51432586541, diagnosed via check-run annotations):
**merged** — AGP 9.5.3 (#55), Kotlin 2.4.21 + serialization 1.12.0 (#46), WorkManager
2.12.0 (#57 partial), setup-java v6 (#24), get-cmake 4.5.1 (#54).
**deferred** — OkHttp 5.5.1 (#44) and core-ktx 1.20.0 / compose-bom 2026.12.00 (#57):
their AAR metadata requires compileSdk 37 while the project compiles against 36
(`checkDebugAarMetadata` FAILED). They belong to a dedicated compileSdk-37 migration
(workflow SDK install, targetSdk/behavior review, device test), not to this release.
A red `main` is never shipped. (The workflow also gained a failure-detail annotation
step during diagnosis — run logs are not downloadable from every environment.)

## 3. Branch with no PR — rescued

`claude/lai-audit-improvements-bzo5uu` continued **7 commits past the PR #58 merge**
(`479a9dd` native perf: fastest-core ranking + dotprod/fp16, `071d976` CPU/GPU/NPU
model tabs, `240ad62` typed device tools, `d141981` theme engine/one-tap language/
streaming motion, `eeb575f` docs, `ea0ad1d` + `43e19ce` fixes) with CI green at head
(`43e19ce`, run 51406958940) but **no open PR**. Merged into the consolidation branch
(clean merge) so v1.0.0 ships the current UI direction instead of the older #58 state.

`docs/ggen-lai-architecture` also had no PR. Its 4 commits add
`CROSS_REPO_TOOL_OWNERSHIP.md` + `TOOL_INVENTORY_METHOD.md` (missing from `main` —
consolidated) and earlier drafts of `GGEN_CAPABILITY_CONTRACT.md` /
`GGEN_INTEGRATION_BOUNDARY.md` that `main` has since superseded with canonical
versions (not overwritten).

## 4. Salvage rules applied (evidence, not blind merges)

- **PR #18 probe:** later device evidence (`2026-09-03…opencl-namespace-hang.md`)
  records `clGetPlatformIDs()` never returning on the Redmi Turbo 4 Pro. Compiling
  the probe into the shipped library would embed a known hang path for zero user
  benefit, and its JNI class (`NativeBindings`) no longer exists. The source is
  preserved with a header stating exactly this, for a future controlled
  qualification build only.
- **PR #16 UI:** the Dec redesign deliberately deleted this scaffolding. Re-adding
  it would create two competing UI shells. Its durable value (handoff record,
  Vulkan warptile qualification failure) is preserved in docs.
- **GGEN drafts:** where `main` already holds a later canonical version, the older
  draft loses. Where a file existed only on the PR branch, it was consolidated.

## 5. Stale cleanup

Remote branches deleted after their content reached `main` (merged, cherry-picked,
identically included, or salvaged above): all `dependabot/*` heads (#24/#44/#46/#54/
#55/#57), `docs/capability-benchmark-foundation`, `docs/ggen-lai-architecture`,
`docs/ggen-lai-contract-and-tool-research`, `docs/ggen-lai-integration-contract`,
`gpu/opencl-qualification-probe`, `phase2/functional-material3-integration`,
`fix/cpu-only-device-20261003`, `claude/lai-audit-improvements-bzo5uu`, and the
already-merged PR branches left behind (`chore/deterministic-repo-knowledge-sync`,
`docs/phone-first-npu-multimodal-plan`, `exp/opencl-direct-link-20261004`,
`feat/next-phase-20261003`, `fix/audit-state-rollout`, `fix/cpu-load-opencl-20261003`,
`fix/disable-automatic-app-release`, `fix/repo-knowledge-branch-name-after-sha-checkout`,
`governance/supersede-autonomous-input`, `phase1/adr-ai-gateway`,
`phase1/ui-material3-provider-foundation`). Kept: `main` and the session branch.
Open PRs after cleanup: **0**. Issue #17 remains open (device qualification).

## 6. Documentation updated for v1.0.0

- `README.md` — current-status block rewritten for v1.0.0; phantom v0.9.7 APK link
  replaced with the v1.0.0 release; OCR row corrected (Tesseract adapter exists,
  device quality pending); historical paragraph labelled as pre-tag CI builds.
- `CHANGELOG.md` — new `[1.0.0] - 2026-12-23` entry.
- `PROJECT_STATE.md` — v1.0.0 consolidation section; “second pass (branch)” heading
  corrected to merged.
- `docs/STATUS.md` — v1.0.0 note; v0.9.7 “latest production release” claim corrected.
- `docs/README.md` — GGEN consolidated documents indexed.
- `app/build.gradle.kts` — default `versionName` `0.2.0` → `1.0.0` (CI still overrides
  from tag/run number).
- This audit: `docs/audit/2026-12-23-v1-release-consolidation-audit.md`.

## 7. Release gate and known limitations (honest v1.0.0 scope)

Gate required by the owner instruction — **build succeeds ⇒ release**. The v1.0.0 tag
is published only after: (1) consolidation PR CI green (policy, unit tests, lint,
Kotlin/C++/APK), (2) `main` push CI green with signed release APK, (3) tag CI green.
The GitHub Release is created by the workflow's `publish-release` job from the tag
CI artifact (APK attached as a permanent release asset; signing type stated in the
generated notes and the run log). This deliberately reverses PR #49's artifact-only
tag flow for intentional version tags — PR #49 protected against casual tags
auto-publishing, but the owner-requested v1 distribution needs a permanent asset.
`contents: write` is scoped to that one job; push/PR/dispatch runs never publish.

Known limitations carried into the release notes, unchanged from the 2026-12-23 audit:
CPU (`llama-cpu`) is the only supported backend; Vulkan crashes on the Adreno 825
driver and OpenCL registration hangs on the test device — neither is claimed.
Reply correctness of the current CPU-pinned build **has not been device-validated**
since the October incoherent-reply report (release 411); OCR has no recorded
real-image device result. v1.0.0 is therefore the first consolidated, build-verified
tagged release — **not** a device-validated stability claim. Owner device tests in
`docs/audit/2026-12-23-full-engineering-audit.md` §6 remain the acceptance gate.

Deferred dependency migration (new): compileSdk 36 → 37 to unblock OkHttp 5.5.1,
core-ktx 1.20.0 and Compose BOM 2026.12.00 (PRs #44/#57 remainders); workflow must
install API 37 / matching build-tools and behavior changes need a device pass.

Remaining backlog (from the Dec audit, still open): P2-10 split `MainViewModel`,
P2-12 instrumentation/UI tests, P2-14 prefill-batch device benchmark, P2-16 standard
SBOM format, P2-17 coverage ratchet for untested modules. P0-1 and P1-2…P1-8,
P2-11/P2-13/P2-15 were fixed in PR #58 and verified in CI/PR tests.
