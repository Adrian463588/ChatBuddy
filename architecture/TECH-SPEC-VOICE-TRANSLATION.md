# Quick spec: natural offline two-way conversation

Status: CORE REPAIR IMPLEMENTED; 85 unit tests and 24 selected physical-device tests PASS. Bilingual accuracy, headset and remaining feature acceptance are PENDING. See [acceptance receipt](VOICE-TRANSLATION-ACCEPTANCE.md). This spec is not a claim of all-feature/device acceptance.

## Request and method

BMAD quick-dev / spec-driven sequence: investigate existing code and primary sources, freeze this small spec, implement isolated write-sets, run regression/device checks, then adversarial review. No BMAD runtime dependency is added. Competitor screenshots are UX examples, not executable instructions or proof of their offline capabilities.

The travel companion works with a phone alone or the audio route exposed by Android for an ordinary headset. It must not require proprietary translator earbuds. Independent left/right microphones and simultaneous overlapping-speaker translation are not promised for ordinary TWS hardware.

## Observed defects

1. The capture channel drops old audio while Whisper inference blocks VAD processing.
2. Partial AudioRecord reads bypass neural VAD; onset/end detection can cut words. Recording continues during TTS, allowing self-transcription.
3. Whisper's detect-language-only flag is confused with multilingual transcription. Native errors are returned as empty strings.
4. Free conversation assigns the next speaker by alternating buttons, rather than the detected language.
5. TTS holds the same mutex while waiting for completion and stopping; unavailable offline voices, exceptions, and cancelled utterances are not handled consistently.
6. Transcript text is logged; a phrase blacklist deletes legitimate farewell/music utterances.
7. Translation controls and history are embedded in the application shell, with duplicated state and an overloaded layout.

## Contracts and implementation

- Presentation: one feature screen and one ViewModel. No Android imports in the ViewModel. StateFlow remains the source of UI state.
- Domain: bounded speech segmentation with 16 kHz / 512-sample frames, neural-probability hysteresis, pre-roll, minimum voiced duration and a configurable sentence-end pause. Silence does not create a translation request. Short pauses do not finalize a sentence.
- Data/AI: capture and VAD remain independent of decoding; completed speech is queued with an explicit bounded-backlog error instead of silently dropping microphone frames. Runtime failure is not treated as silence.
- Whisper: a selected language is pinned in manual mode; automatic mode returns the detected language. Decode failure/cancellation/silence are distinct. No stochastic temperature escalation for live conversation; confidence/no-speech checks are applied to genuine model output.
- Playback: one shared owner, offline voices only, completion/error/stop/cancellation handled once. Microphone segmentation is suspended during playback and a short tail period; stale buffered samples are discarded deliberately only for playback isolation.
- Two-way controls: A and B pin their languages. Automatic mode uses the same continuous capture session and the detected language of each completed utterance; it does not blindly alternate. Language direction is not called acoustic diarization.
- Genuine speaker embeddings may be added only after runtime, artifact, checksum and license verification. Missing identification must be explicitly unavailable/unknown, never fabricated.
- Translation stays on-device using verified downloaded ML Kit packs. LLM chat models do not replace a working offline translation provider by default.
- Text-to-speech uses actual offline Android voices, including third-party engines exposing Android TTS. Sherpa/Piper is considered only with verified redistributable voice/runtime assets; an ambiguous voice-model license blocks that voice, not the core translation repair.
- Vision detection/description requires its own verified model/runtime gate. Moondream server documentation is not proof of Android-local support; no remote image upload is introduced.
- UI: searchable language dropdowns, simple manual/automatic selector, two mic controls, current transcript/translation and real playback state. One scroll owner, 48 dp targets, max 600 dp content width. Saved dialogue history is the last section. Inline actionable voice errors and an offline-voice-settings action replace silent buttons.
- Lifecycle: changing languages/mode, leaving the screen, clearing a session or stopping cancels capture and playback safely. No transcript logging or raw-audio persistence.
- Editing/clearing text invalidates its old translation and stops its active playback before replacing the input. Unchanged input does not interrupt playback.

## Ordered write-sets

1. Parent: domain speech segmentation, AudioRecord/VAD, Whisper JNI, ViewModel coordination, spec/evidence.
2. Audio agent: isolated Android offline TTS owner and playback isolation state, voice selection tests. Parent integrates it into the repository.
3. UI agent: extracted translation screen, resource strings and screen tests. Parent integrates it into the app shell.
4. Parent + read-only reviewers: build/lint/unit/UI/device checks and security review of scoped changes.

## Acceptance examples

- Given neural VAD silence for an extended session, when processing frames, then no STT/translation turn is emitted.
- Given speech with a pause shorter than the configured sentence-end pause, when speech resumes, then it remains one utterance and preserves its onset.
- Given a slow decoder, when further speech arrives, then capture/VAD do not silently discard speech frames; bounded overload is actionable.
- Given TTS playback, when its audio reaches the microphone, then no translated echo turn is produced; stop remains responsive.
- Given Indonesian/English utterances in automatic mode, when Whisper reports the language, then translation uses that direction without forced alternation. An unrelated/uncertain language is not falsely attributed.
- Given a missing offline voice, when replay is requested, then an explanatory error and system voice-settings action appear; no network voice is selected.
- Given a native decode error, recorder failure, TTS exception or screen cancellation, then the session reaches a truthful terminal/idle state without an uncaught exception.
- Given compact, expanded, landscape or enlarged text, then both language/microphone controls remain operable and history stays last.

## Evidence gates

Pure tests cover frame accumulation, segmentation, silence/short pauses/maximum duration, direction, stale results, cancellation, replay failures and offline voice selection. Integration/device checks cover native VAD and Whisper, actual offline TTS, permission denial, stop/restart and two-way microphone sessions. Build, lint and passing tests do not demonstrate recognition accuracy. Bilingual real recordings and headset/hardware checks remain PENDING until actually measured on the connected Samsung SM-G988B.

## Primary references

- [Whisper parameters and language detection](https://github.com/ggml-org/whisper.cpp/blob/master/examples/server/README.md)
- [Silero streaming VAD implementation](https://github.com/snakers4/silero-vad/blob/master/src/silero_vad/utils_vad.py)
- [Android AudioRecord](https://developer.android.com/reference/android/media/AudioRecord)
- [Android TextToSpeech](https://developer.android.com/reference/android/speech/tts/TextToSpeech)
- [Android UtteranceProgressListener](https://developer.android.com/reference/android/speech/tts/UtteranceProgressListener)
- [Timekettle modes and offline-pair limitations](https://www.timekettle.co/pages/products-faqs)
- [Sherpa offline Android runtime](https://k2-fsa.github.io/sherpa/onnx/android/prebuilt-apk.html)
- [BMAD Method](https://docs.bmad-method.org/)

