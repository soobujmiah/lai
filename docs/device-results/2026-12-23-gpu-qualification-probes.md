# GPU qualification probes (issue #17, steps 1–3) — implementation & runbook

**Date:** 2026-12-23 · **Status:** IMPLEMENTED, NOT YET RUN ON A DEVICE.
No device result is claimed by this note. The first owner-device run sets the
evidence level; until then the baseline from
`2026-08-21-redmi-turbo-4-pro-kgsl-app-access.md` stands (LAI app identity can
`open()` `/dev/kgsl-3d0`; compute unproven).

## What shipped (PR #61, v1.1.0)

`runtime/llama/src/main/cpp/gpu_probes.cpp` is compiled into `lai_runtime` and
exposes two JNI entry points on `NativeBindings`:

- `probeKgsl()` — opens `/dev/kgsl-3d0` (`O_RDWR`, falling back to
  `O_RDONLY`), records `fstat` (mode/uid/gid/rdev), then issues **read-only**
  `KGSL_IOCTL_DEVICE_GETPROPERTY` queries (device version, name, vendor,
  memory free/used). Returns one JSON object.
- `probeOpenCl()` — `dlopen()`s the vendor OpenCL library (`libOpenCL.so`,
  `/vendor/lib64/libOpenCL.so`, `/system/vendor/lib64/libOpenCL.so`,
  `/vendor/lib64/libOpenCL_adreno.so`), resolves symbols with `dlsym`,
  enumerates platforms and GPU devices (name/vendor/version/driver/extensions
  prefix), and — only if a GPU device is returned — runs a 4 KiB
  host-pattern buffer write/read-back through a real command queue.
  Returns one JSON object.

Kotlin wrappers (`NativeInferenceEngine.probeKgsl/probeOpenCl`) run both on a
dedicated single daemon thread named `lai-gpu-probe`, so a wedged vendor call
cannot stall chat generation and the two probes never overlap. The UI entry
point is **Settings → Advanced → Developer mode → "Run GPU qualification
probes"** (explicit tap only; also logs both JSON results, tag `LAI-GPU-Probe`).

Safety boundaries, unchanged from the evidence policy:

- Probes never run at startup, never on the inference path, and never change
  which backend is selected. ggml-opencl and the Vulkan qualification path
  stay dormant until evidence reaches SUPPORTED.
- Known risk: `clGetPlatformIDs()` previously hung on the Redmi Turbo 4 Pro
  via the static ICD-loader path (see
  `2026-09-03-redmi-turbo-4-pro-opencl-namespace-hang.md`). This probe uses
  the `dlopen` vendor-library path instead and runs only on explicit request;
  worst case the app must be restarted. CPU inference is unaffected.
- No SELinux disabling, no targetSdk change, no vendor modification.

## Status vocabulary in the JSON results

KGSL: `OPEN_OK` (node opened; check `properties` + `propertyIoctlsOk`),
`OPEN_FAILED` (with `errno`).

OpenCL: `UNAVAILABLE` (no library could be dlopened; see `dlerror`),
`NO_PLATFORM`, `NO_GPU_DEVICE`, `PLATFORM_ENUM_FAILED`,
`GPU_DEVICE_FOUND_BUT_IO_FAILED` (device enumerated but the compute
round-trip failed — the failing stage is named per device as `computeIo`),
`COMPUTE_IO_VALIDATED` (enumeration **and** 4 KiB round-trip succeeded).

## Evidence ladder — what a result may (not) claim

`AVAILABLE -> SUPPORTED -> ACTIVE -> MEASURED`. A successful probe run is at
most **SUPPORTED evidence for the probe path itself** (Adreno compute is
reachable from the app's process/namespace). It does **not** make
llama.cpp Vulkan/OpenCL ACTIVE: that still needs a qualification build
(`enable_opencl`, `validated_accelerators`) loading a model and generating
tokens on the device, and MEASURED needs captured perf numbers. Library
presence or node access alone never grants support.

## Owner runbook (Redmi Turbo 4 Pro / SM8735, Adreno 825)

1. Install the v1.1.0 APK (or the GPU-enabled qualification build below).
2. Settings → Advanced → enable **Developer mode**.
3. Tap **Run GPU qualification probes**. Wait for the notice; the JSON appears
   under "GPU qualification result" and in logcat (tag `LAI-GPU-Probe`).
4. Record: device + Android build, app version, full JSON for both probes,
   whether the app stayed responsive afterwards. Save as
   `docs/device-results/<date>-<device>-gpu-probe-run.md` and link from
   issue #17.
5. If OpenCL reports `COMPUTE_IO_VALIDATED`, the next step is the separate
   qualification build (step 6 of issue #17): one
   `validated_accelerators=llama-vulkan` build capturing subgroup size and
   generation outcome (prior result: SIGSEGV in
   `vkCmdBindPipeline+0x4` — see
   `2026-09-03-redmi-turbo-4-pro-vulkan-warptile-clamp-crash.md`).

GPU-enabled qualification build (manual dispatch of `android_build.yml`):
`enable_opencl=true`, `validated_accelerators=llama-vulkan,llama-opencl`.
Experimental only; not evidence of support.

**Dispatch must be manual:** on 2026-12-23 the release-automation token's
dispatch attempt failed with HTTP 403 (`Resource not accessible by
integration` — the token lacks `actions:write`). The repo owner starts it from
the Actions tab → *Android build* → *Run workflow* (branch `main`,
`build_type=release`, `enable_opencl=true`,
`validated_accelerators=llama-vulkan,llama-opencl`), then downloads the APK
from that run's artifacts.

## Superseded

The preserved-but-never-compiled `diagnostics/opencl_qualification_probe.cpp`
from PR #18 is removed; `gpu_probes.cpp` supersedes it (same dlopen approach,
plus KGSL, structured per-device stages, and the Developer-mode entry point).
