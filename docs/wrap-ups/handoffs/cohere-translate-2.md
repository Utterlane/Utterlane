# Cohere Transcribe 2 feature handoff

**Verdict:** Implementation, catalog/onboarding parity, native pin and documentation are complete and locally verified on `feat/cohere-translate-2`; the candidate is ready for lead review and classic merge. Runtime download and inference on an Android target remain untested because no compatible target was connected. No version bump, merge, push, tag or release was performed.

Upstream naming uses **Cohere Transcribe 2** (2.15B) and **Cohere Transcribe 2 Nano** (0.45B), with CrispASR backend `cohere_v2` and GGUF architecture `cohere-transcribe-v2`; the request's "Cohere Translate 2" refers to these artifacts.

## Candidate and commits

Base: `90cdb6ebca20b7dafe293cafc35fe5f37171b7d0` (`main`, version 2.8.0 / 244). Product commits:

- `a188cea4` — `feat(native): pin CrispASR cohere_v2 runtime support`
- `f586faa5` — `feat(asr): add Cohere Transcribe 2 models and onboarding parity`
- `fe5339df` — `docs(models): document Cohere Transcribe 2 onboarding and quantizations`

The handoff file is committed after these commits; the final branch tip is the handoff commit reported in the parent handoff message.

## Delivered scope

- Added all eight pinned variants for both 2B and Nano — Q8_0, Q6_K, Q5_K and Q4_K — to `ModelCatalog.kt`, Settings family cards and onboarding.
- Stored onboarding labels, explanations and RAM tiers on `ModelDefinition`, removed the separate hand-maintained onboarding featured list, and added `ModelFamilies.settingsCards`, `settingsStandalone` and `settingsModels` as the Settings-side derivation.
- Routed built-in Cohere entries through `CrispGenericBackend` with explicit backend `cohere_v2`; existing built-in Parakeet entries keep the direct CrispASR Parakeet wrapper and user-added models keep auto-detection.
- Marked Cohere as owned-audio/raw-text for windowing so overlap cannot duplicate text, while preserving its model word timestamps for optional speaker alignment.
- Added `cohere-transcribe-v2` to the custom-import GGUF architecture allowlist.
- Preserved the existing RAM recommendations and defaults: up to 1 GiB Redux Q2_0, above 1 GiB through 2 GiB Ultra Q4, above 2 GiB Ultra Q8; all Cohere variants have no recommendation tier and the 2B model is not selected silently.
- Updated `tools/crispasr-revisions.txt`, `tools/prepare_native.py`, native notices, diagnostic source pins and model documentation.

## Verification evidence

### Commands and results

- `python tools/prepare_native.py` — exit 0; prepared CrispASR `c6f65f1146d8`, ggml `b2c04a757044`, c2pa-audio `e40329b83f16` and transcribe.cpp `ba949120d60f`.
- `.\gradlew.bat --console=plain testDebugUnitTest assembleDebug assembleDebugAndroidTest` — **BUILD SUCCESSFUL** on the final product tree; 179 test classes, **1,359 tests passed, 0 failures, 0 errors, 0 skipped**.
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`, 80,278,635 bytes, SHA-256 `88826ea594435d4382669c8f9ce300e98adafefad3ad3898b4f9d71e5f19de86`.
- Instrumentation test APK: `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`, 1,412,753 bytes, SHA-256 `60fb18f70b3d95175dae712ce8cfb02407423ae5d6686655085e9bd0b7bf47e3`.
- `python tools/run_python_tests.py` — 66 Python tests passed.
- `git diff --check` — exit 0.
- `llvm-nm` and `llvm-strings` on the built `libutterlane_crisp.so` confirmed the `cohere_v2` symbol set (`cohere_v2_init_from_file`, `cohere_v2_transcribe_with_timestamps`), the `cohere_v2` backend name/architecture string, and `Java_io_github_lrq3000_utterlane_asr_CrispGenericBackend_openNative`.

### Catalog, onboarding parity and coverage test locators

- `app/src/test/java/io/github/lrq3000/utterlane/asr/ModelCatalogTest.kt`: `cohereTranscribe2AndNanoExposeAllFourPinnedQuantizations` checks all eight IDs, exact URLs, byte sizes, SHA-256 digests, `cohere_v2`, owned-audio and speaker-alignment flags; `onlyCohereAndCustomModelsUseTheGenericCrispSessionBackend` checks dispatch; `settingsFamiliesAndStandaloneRowsCoverEveryCatalogEntry` checks Settings coverage.
- `app/src/test/java/io/github/lrq3000/utterlane/onboarding/OnboardingCatalogParityTest.kt`: `onboardingAndSettingsExposeTheSameNativeCatalog` checks parity; `allEightCohereVariantsReachBothSurfaces` checks 2B/Nano × four quants; `addingACatalogEntryFlowsToOnboardingAndSettings` injects a synthetic catalog entry and proves it reaches both pure builders used by the surfaces; `ramRecommendationsStayOnTheExistingSafeDefaults` locks the RAM defaults.
- `app/src/test/java/io/github/lrq3000/utterlane/onboarding/OnboardingModelSelectionTest.kt`: `allCatalogModelsIncludingEveryCohereQuantAppearInOnboarding` exercises `AppOnboardingServices` state and onboarding names/sizes; `freshSetupPreselectsTheModelForReportedRam` keeps the 1/2 GiB boundary defaults.
- `app/src/test/java/io/github/lrq3000/utterlane/asr/GgufHeaderTest.kt`: `acceptsTheArchitecturesThisAppShipsBackendsFor` includes `cohere-transcribe-v2`.
- `app/src/test/java/io/github/lrq3000/utterlane/asr/ReduxSelectionTest.kt`, `History*Test`, and the remaining JVM suite passed without changes to existing storage or selection behavior.

### Upstream artifacts checked on 2026-12-20

Sources inspected: Hugging Face API/tree metadata and HEAD responses for `cstr/cohere-transcribe-2.0-GGUF` revision `22225efed010d41d55c7b6e188111088fab07be4` and `cstr/cohere-transcribe-2.0-nano-GGUF` revision `e6ea048e799a67d0d41085ccb48d72f34a6aaecb`; model cards `CohereLabs/cohere-transcribe-2.0` (`e7a14c47621a0b2f905fe22e42f601ac0e218201`, Apache-2.0) and `CohereLabs/cohere-transcribe-2.0-nano` (`d99838e261282b5198596c33d7a106ca66230ff0`, Apache-2.0); CrispASR commit `c6f65f1146d8f15b048b9ad1db02d5889ce4f7f9` (including `src/cohere_v2.h`, `src/cohere_v2.cpp`, `include/crispasr_session.h`, `src/crispasr_c_api.cpp`, `src/core/arch_backend_map.h`, `tools/cohere_v2_parity.py`, `docs/validation/cohere-frontend-parity.md`, and the two `hf_readmes/cohere-transcribe-2*.md` cards); ggml submodule `b2c04a757044b418009c9ec7b36485429f0b714e`; c2pa-audio `e40329b83f16f67bb5ddc7bb13ae18de0a9376fc`.

| Variant | File | Bytes | SHA-256 (LFS / X-Linked-ETag) |
| --- | --- | --- | --- |
| 2B Q8_0 | `cohere-transcribe-2-q8_0.gguf` | 2,313,732,064 | `4f9e7fa9b5af1f4f993d6984f2218ffa38502a8578dc821f99aecefbea561820` |
| 2B Q6_K | `cohere-transcribe-2-q6_k.gguf` | 1,799,415,776 | `ec82474c15aaa0b071b58fdb94fb989224fd4d44b1916dbcd0038b8d11a35fc9` |
| 2B Q5_K | `cohere-transcribe-2-q5_k.gguf` | 1,517,371,360 | `f13ebce25f139a2cff7055b185a54238bc63f47f849ca41cedc5592a9761bb41` |
| 2B Q4_K | `cohere-transcribe-2-q4_k.gguf` | 1,251,917,792 | `1d20179c4e6a1025b88be8b688e0fd3889064d81e78ba035c5dc9d1e1a722960` |
| Nano Q8_0 | `cohere-transcribe-2-nano-q8_0.gguf` | 504,498,240 | `190d17c4cc5eb57cea55d4b8dae41ec1c033c6f7e8a7bd1efcd526d0cc4e9037` |
| Nano Q6_K | `cohere-transcribe-2-nano-q6_k.gguf` | 397,520,960 | `77919e89a45e898e34c73c91a2cecf1d7376ff7aed42422776596a3b3753a968` |
| Nano Q5_K | `cohere-transcribe-2-nano-q5_k.gguf` | 338,856,000 | `3382370e11f8bc6bf69e98873af20fc8fdb04f30bdc57521640f740405f5acbe` |
| Nano Q4_K | `cohere-transcribe-2-nano-q4_k.gguf` | 283,641,920 | `8371a9b6f043166d2775094de78bf070f949959abb5739be247c5300b8deb3b6` |

Not checked: full byte-for-byte download and local SHA-256 computation of the eight multi-hundred-MB/GB files; live download through the app; on-device load, warm-up, inference, speaker alignment or timings. The digest values are the upstream LFS object IDs and HEAD `X-Linked-ETag` values, also encoded in the pinned catalog and unit tests.

## Journey and failure matrix

| ID / journey | Start to action | Expected outcome and invariants | Observed state | Evidence | Status and limits |
| --- | --- | --- | --- | --- | --- |
| J1 onboarding catalog | Fresh setup or replay opens Models | Every native catalog model is selectable, with correct names/sizes; RAM recommendation unchanged | Pass in JVM/Robolectric state tests | `OnboardingModelSelectionTest.allCatalogModelsIncludingEveryCohereQuantAppearInOnboarding`, `OnboardingCatalogParityTest` | Pass for state/catalog mapping; device UI not run |
| J2 Settings catalog | Open Settings speech model cards/general picker | Same native model IDs as onboarding; 2B and Nano each show four quants | Pass in unit tests and compiled UI | `ModelCatalogTest`, `OnboardingCatalogParityTest`, `assembleDebug` | Pass for logic/compile; device UI not run |
| J3 catalog extension | Add a `ModelDefinition` to the catalog | New ID appears in both Settings builder and onboarding builder without editing a second list | Pass | `OnboardingCatalogParityTest.addingACatalogEntryFlowsToOnboardingAndSettings` | Pass |
| J4 default/recommendation | Fresh setup at each RAM boundary | Up to 1 GiB Redux Q2_0, 1–2 GiB Ultra Q4, above 2 GiB Ultra Q8; Cohere not auto-selected | Pass | `OnboardingModelSelectionTest.freshSetupPreselectsTheModelForReportedRam`, `OnboardingCatalogParityTest.ramRecommendationsStayOnTheExistingSafeDefaults` | Pass |
| J5 Cohere dispatch | Select any of the eight Cohere entries in Settings/onboarding | Worker opens `CrispGenericBackend` with explicit `cohere_v2`; Parakeet/custom dispatch unchanged | Pass in selection logic and compiled library | `ModelCatalogTest.onlyCohereAndCustomModelsUseTheGenericCrispSessionBackend`, `llvm-nm`/`llvm-strings`, `assembleDebug` | Runtime inference not run |
| J6 download/verification | Download or import one of eight Cohere files | URL/name/size/SHA-256 match pinned catalog and verify before publish | Metadata/digest checks pass; live transfer not run | `ModelCatalogTest.cohereTranscribe2AndNanoExposeAllFourPinnedQuantizations`, upstream HEAD check | Limited to metadata; target/network required for live check |
| J7 existing behavior | Reopen existing selections/downloads; run full JVM suite | Existing Parakeet/Whistle/custom selections and storage paths remain intact | Pass | Full 1,359-test suite, including `ReduxSelectionTest` and catalog storage assertions | Pass; device behavior unchanged by construction but not re-run on hardware |

## Confirmed defects and open unknowns

**Confirmed defects:** none identified in the tested scope.

**Open unknowns / untested paths:**

1. **Cohere runtime on Android** — Loading and transcribing any of the eight variants through `CrispGenericBackend`/`cohere_v2`, including owned-audio windowing, word timestamps, optional speaker alignment and download/resume on device, was not exercised because `adb devices` had no connected target; dormant AVD directories were not assigned to this worktree. User effect if broken: Cohere selection fails to load or transcribe; existing Parakeet/Whistle/default paths remain available because Cohere is not the default. Return trigger: an assigned Android device or emulator with a verified fixture (Nano Q4_K is the smallest at 283,641,920 bytes) or network access; run the worker load/transcribe and onboarding download checks. Cost/priority: medium-high before claiming Cohere runtime support; requires a device/emulator and fixture transfer.
2. **Onboarding UI rendering with 16 model cards** — State/catalog coverage is tested and the page is scrollable, but no device/emulator screenshot or scroll interaction was run. User effect: possible layout/copy issue on small screens. Return trigger: device/emulator UI pass. Cost: low.
3. **Custom Cohere import runtime** — The allowlist accepts `cohere-transcribe-v2`, but importing and loading a user-supplied Cohere GGUF was not exercised on a target. Return trigger: same device/emulator run with a Cohere GGUF. Cost: low after device is available.
4. **Release/F-Droid build** — Only debug APK and instrumentation-test APK were assembled; release/F-Droid verification is deferred to the lead's release process per project rules.

## Notes

- New onboarding copy is English fallback per `onboarding_strings.xml`; translations remain batched before release per project workflow.
- The shared handoff remains under `docs/wrap-ups/handoffs/`; raw build outputs remain ignored under `app/build`, `app/.cxx`, `.native-cache` and `transcribe-native/.cxx`.
