# Voice translation repair — acceptance receipt

Date: 2026-10-07 (Asia/Jakarta). Scope: natural speech segmentation, native Whisper status/cancellation, two-way language direction, offline Android TTS ownership, translation UI and regression tests. This receipt does not accept every ChatBuddy feature.

Baseline commit: `7d2ee18ed9fbfb35f35686e754ae9fcc21aa6265`. Remediation remains in the working tree; no commit/push or release publication was performed.

## Final software gates

Command: `./gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --max-workers=2 --console=plain`.

| Gate | Observed result |
| --- | --- |
| Kotlin unit tests | PASS: 17 suites, 85 tests, 0 failures/errors/skips; counted from JUnit XML |
| Native debug build | PASS: arm64-v8a and armeabi-v7a |
| App and instrumentation APK assembly | PASS |
| Android lint | PASS: 0 errors, 128 warnings; not a warning-free project |
| `git diff --check` | PASS |
| Scoped secret-pattern check | No matching private-key/token patterns in changed voice/runtime/translation sources and model/spec metadata; not a comprehensive history or dependency security audit |
| Bounded independent review | Fixed stale graceful-finish/session replacement race and stale playback after text editing; final read-only reviewers reported no further actionable findings in the reviewed scope |

JUnit report: `app/build/reports/tests/testDebugUnitTest/index.html`. Lint report: `app/build/reports/lint-results-debug.html`.

The lint warning set includes dependency-update notices, existing OCR modifier/EXIF issues, SAF checkpoint commit recommendations, a returned-stream resource warning, backup/target/ABI warnings, and three trust-manager warnings inside the transitive BouncyCastle JAR. The application's OkHttp setup has no custom trust manager/hostname verifier. These dependency warnings remain an audit item; they are not silently suppressed or certified safe.

## Final physical-device run

Samsung SM-G988B, Android 13. The final app/test APKs below were installed with `install -r`, without clearing data or uninstalling. The default SDK ADB client returned an empty device list, but the existing scrcpy ADB client reached the phone. The earlier connection blocker is resolved; this is not a claim that every ADB installation was repaired.

| Selected instrumentation | Observed result |
| --- | --- |
| `VoiceRuntimeTest` (4) | PASS: checksum-pinned native Whisper silence/error/cancel; actual bundled Silero on zero PCM; installed non-network English and Indonesian TTS callbacks, including stop |
| `ConversationPipelineTest` (2) | PASS: real AudioRecord + SAF/cache Whisper + Silero finish/restart/cancel; installed ML Kit EN↔ID packs translate without invoking model download |
| `TranslationScreenTest` + `LanguageDropdownTest` (12) | PASS: callbacks, searchable dropdown selection, microphone/manual/automatic controls, replay/copy/stop identities, setup/error states, history-last ordering and single-scroll layouts at logical 320/600/840 dp with enlarged font |
| Above four classes together | `OK (18 tests)`, 42.35 seconds, no failures/skips |
| Vector (3), persona (2), runtime cache (1) integration tests | `OK (6 tests)`, 0.392 seconds; in-memory Room tests and an isolated cache fixture, not ingestion of user documents |

The vector tests verify honest `ROOM_EXACT_DEGRADED` reporting and exact-search/delete behavior when the extension is absent; they do **not** accept the sqlite-vec extension as loaded. The cache test exercises the real implementation with a small test fixture, not LLM first-token performance. Installed-pack inference verifies non-empty/provider-backed results in both directions, not translation quality or a recorded airplane-mode session.

Additional actual-app smoke checks: Indonesian microphone reaches `Listening in Indonesian` and returns to idle after stop; automatic conversation reaches `Listening` and returns to idle after stop. Portrait and landscape navigation/scroll were inspected, including reachable microphone controls in landscape. Orientation and the original enabled auto-rotation setting were restored. No reference transcript was supplied, so these checks do not assess STT accuracy.

Actual-device PNGs: [portrait](../preview/chatbuddy-voice-portrait-20261007.png), [listening](../preview/chatbuddy-voice-listening-20261007.png), [landscape](../preview/chatbuddy-voice-landscape-20261007.png). These contain no visible dialogue content. Existing saved dialogue was not cleared or republished.

## Reproduce and remaining checks

Install both APKs with `adb install -r`. Grant the microphone permission before the microphone test, then run:

```powershell
$voiceAdb = 'C:\SCRCPY\scrscpy\scrcpy-win64-v3.1\adb.exe'
& $voiceAdb -s RRCN3008VYE shell pm grant com.chatbuddy android.permission.RECORD_AUDIO
& $voiceAdb -s RRCN3008VYE shell am instrument -w -r -e class "com.chatbuddy.ai.voice.VoiceRuntimeTest,com.chatbuddy.ai.voice.ConversationPipelineTest,com.chatbuddy.presentation.translate.TranslationScreenTest,com.chatbuddy.presentation.translate.LanguageDropdownTest" com.chatbuddy.test/androidx.test.runner.AndroidJUnitRunner
& $voiceAdb -s RRCN3008VYE shell am instrument -w -r -e class "com.chatbuddy.data.local.VectorStoreRepositoryTest,com.chatbuddy.data.repository.PersonaRepositoryTest,com.chatbuddy.data.download.ModelRuntimeCacheTest" com.chatbuddy.test/androidx.test.runner.AndroidJUnitRunner
```

Read the instrumentation summary, not just the shell exit code. Do not run UIAutomator concurrently with Compose instrumentation. An earlier run failed in the permission-rule/UiAutomation harness; the pipeline test now asserts an explicitly granted microphone permission instead of applying a class-wide UIAutomation permission rule to both tests. The final combined rerun above passed. The earlier ambiguous Indonesian dropdown selector was also corrected and passed the final rerun. See [ADB permissions/install](https://developer.android.com/tools/adb) and [GrantPermissionRule scope](https://developer.android.com/reference/androidx/test/rule/GrantPermissionRule).

TTS completion callbacks are runtime evidence, not a human audibility or intelligibility rating. Zero-frame VAD/STT tests are not a measurement of real-world noise immunity. All 24 selected device tests passed; other ChatBuddy device suites and all-feature acceptance were not run as part of this receipt.

Still PENDING: real bilingual recordings/reference transcripts (user requested automatic tests first), word error rate, pause/latency/noise measurements, airplane-mode end-to-end conversation, TTS audibility, playback-to-microphone isolation on actual audio, ordinary-TWS routes and accessibility/orientation acceptance on additional devices. Acoustic speaker identity/diarization and object detection/Moondream are not implemented. Bundled Indonesian Piper remains BLOCKED by unverified voice redistribution terms; Android offline TTS remains the actual playback provider.

## Final debug artifacts

| Artifact | Bytes | SHA-256 |
| --- | ---: | --- |
| `app/build/outputs/apk/debug/app-debug.apk` | 80786600 | `1ca494eb4052617770808b2983cb37fcb9d603bea1004acc5039db1f68819640` |
| `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` | 1064263 | `9824d48f20c39a248cf4c6b8cf3c51f162894996ee1be1c6172747e8d259c915` |

These are local debug artifacts, not a production release or GitHub upload.

## Selected source fingerprints

SHA-256 of final tested source files:

```text
924662a893403c21e5ac8ee48e226b39ea950f4c55a0d953e9f7cdac698dd302  app/src/main/java/com/chatbuddy/data/repository/AndroidVoiceRepository.kt
f14cbd53b7e4bb6d9f0284469be16595b9a7cb6f4b615e3ecfbf6508728e3503  app/src/main/java/com/chatbuddy/presentation/translate/TranslationViewModel.kt
debf123c9ef638944aff07294d07da0a5529fcb1c64de16cc0baf9f500553d26  app/src/main/cpp/chatbuddy_whisper.cpp
3ab22a2b2a01712218488e2c8f7f41c0ac059c280a8d3f68b10f3582e84793f5  app/src/main/java/com/chatbuddy/presentation/translate/TranslationScreen.kt
594245a5037f0b053cf219768df6b34810c7c319095aa50cb922f0b194d43a5e  app/src/main/java/com/chatbuddy/data/voice/AndroidOfflineTts.kt
bcf28adea4f78b0da111b92c7ed2395c8f0b865e2228e5bf4b11796204710870  app/src/main/assets/model-manifest.json
```
