# Security and safety model

## Assets

- private prompts and generated text;
- visible screen content and screenshots;
- downloaded model files;
- accessibility authority;
- Shizuku shell/root authority;
- release signing keys and proprietary SDK credentials.

## Threats and controls

| Threat | Control now | Follow-up |
|---|---|---|
| Model emits malicious tool call | exact 16 KiB JSON envelope, per-tool schemas, fixed registry, second dispatch validation, one-time trusted review, durable approval-before-execution | expand property fuzzing and foreground/result provenance before autonomy |
| Tool-call replay or audit corruption | exact-call fingerprint replay block, bounded app-private hash chain, fsync before authority, fail-closed verification; the ledger rotates into archived segments with a verified chain anchor instead of refusing all appends when full (replay blocking covers the active segment) | keyed integrity and reviewed archive/reset policy if threat model requires root resistance |
| Screen prompt injection | screen data has no authority | provenance labels in model context |
| Shell injection | no raw shell; validated argv; the shell-UID Shizuku service re-validates every argv with `ShellCommandPolicy.isApprovedArgv` and checks the calling app id (2026-12-23) | fuzz every argument compiler |
| Out-of-range or identifying settings | `settings.put` values range-checked per key; `settings.get` refuses `android_id`, Bluetooth address/name, input-method and accessibility-service lists | review the readable-key policy before autonomy |
| Password leakage in tree | password text/description omitted | screenshot redaction UX |
| Untrusted model file | reviewed-host policy, mandatory SHA-256, exact size and GGUF magic | signed multi-artifact manifests and broader format probes |
| Malicious workspace/config | planned explicit SAF root, bounded enumeration/schema, digest-based registration, `LOCAL_UNREVIEWED` state | parser fuzzing, provider/device tests and migration recovery |
| Oversized output/DoS | 400 nodes, depth 24, 64 KiB shell output, timeout | model allocation preflight |
| Accessibility service retention | weak service ref, fresh roots | lifecycle/instrumentation tests |
| Secret committed to Git | validation regex, ignored key formats | GitHub secret scanning/protection |
| False acceleration claim | unavailable backends report empty capability | runtime self-test and benchmark proof |

## Fail-closed behavior

- Missing accessibility service → tool failure, no fallback gesture.
- Missing Shizuku permission → elevated tool failure.
- Model proposal mode is off by default; every accepted model proposal still requires one-time trusted UI review.
- Mixed prose/JSON, unknown fields (including model-authored confirmation), wrong types, unsafe selectors and unsupported tools → rejection.
- Consequential call without trusted confirmation → failure.
- Unknown shell operation/setting/key code → failure.
- Missing OCR model → typed unavailable error, no network OCR.
- Missing concrete LLM backend → empty capability set and load failure.
- Non-HTTPS/non-Hugging Face/non-GGUF model → download/install rejection.

## Accessibility disclosure

The service can read visible interface content and control other apps. It is disabled by default and can only be enabled by the user in Android Settings. LAI must not socially engineer permission, obscure the disclosure, automatically enable itself through Shizuku, or prevent revocation.

## Shizuku disclosure

Shizuku may run as UID 2000 (ADB shell) or UID 0 (root/Sui). The app surfaces UID in Developer Mode. Root does not relax policy. Operations remain allowlisted at either identity.

## Data handling

- outbound user-derived data is denied by `LocalFirstPolicy`;
- only `platform:download` owns network transport and Android network permission;
- supported-model catalog updates require an explicit refresh and valid ECDSA signature;
- downloads require explicit user action, HTTPS, reviewed hosts, mandatory SHA-256 and expected size;
- after model/component installation, inference and automation require no network;
- app-private model storage;
- screenshots in memory and recycled after OCR;
- no analytics or remote inference dependency;
- no broad storage permission; the planned `/sdcard/LAI/` workspace uses an explicit SAF tree grant and bounded provider enumeration;
- external `settings.json`, model and tool files remain untrusted until schema/size/hash/format validation; unknown GGUF files never inherit reviewed claims;
- no logs of prompts, screen content, typed text, or command stdout by default;
- load/TTFT/token-rate/thermal samples remain in memory (maximum 20) and have no upload path;
- diagnostics leave app-private state only after an explicit Storage Access Framework export and exclude user content;
- model-tool audit storage is app-private/no-backup, content-free, bounded and hash-chained; approval is fsynced before execution;
- Android critical-memory callbacks destroy the native session and notify UI state.

## Release supply chain

- pin toolchain/dependency versions;
- Dependabot proposes reviewed updates;
- compile only in GitHub Actions;
- signing secrets are environment-only and runner-temporary;
- future third-party action tags should be replaced by immutable commit SHAs before production;
- future releases should add SBOM, dependency verification, artifact attestations, and reproducible build comparison.

## Known Phase 1 gaps

- manual Developer Mode URLs still rely on user-supplied digest metadata rather than signed catalog provenance;
- the confirmation dialog supports one model-proposed action only; there is no autonomous result-feedback loop;
- the persistent audit uses an unkeyed hash chain and is not resistant to a root attacker who can rewrite and rehash app-private files;
- no reviewed audit archive/reset UX exists when the bounded ledger reaches its limit;
- OCR screenshot redaction is not implemented;
- dependency verification metadata and SBOM are not present;
- native adapters have not undergone memory-safety fuzzing.

These gaps prevent a production/autonomous designation.
