# Voice model provenance

## Bundled Silero

The existing `app/src/main/assets/silero_vad.onnx` is upstream **v6.2**, not v5 as previously documented. Its Git blob matches upstream `80c5592ef1f4c9ede3e357bbd02eb863358a6a9d`. No binary was replaced in this repair.

- Source revision: `bfdc0193023f121ea5b3cc7b176dbed570a68a59` ([upstream update](https://github.com/snakers4/silero-vad/commit/bfdc0193023f121ea5b3cc7b176dbed570a68a59)).
- [Pinned source](https://github.com/snakers4/silero-vad/blob/bfdc0193023f121ea5b3cc7b176dbed570a68a59/src/silero_vad/data/silero_vad.onnx).
- Size: 2,327,524 bytes. SHA-256: `1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3`.
- License: upstream [MIT](https://github.com/snakers4/silero-vad/blob/bfdc0193023f121ea5b3cc7b176dbed570a68a59/LICENSE).
- Storage: APK_BUNDLED; not an uninstall-persistent SAF model.
- Contract: 16 kHz, 512 samples, 64 samples of context, scalar sample-rate tensor, recurrent state `[2, 1, 128]`. Runtime validates checksum and names and reports inference failure explicitly.

## Whisper

Base Q5_1 remains the mobile baseline. An optional multilingual Small Q5_1 download is exposed through the existing SAF downloader; it is preferred only when its file exists and then passes the same size/SHA verification. No English-only `.en` model is used for Indonesian. Base/Small identity, size, revision, checksum and license are stored in `model-manifest.json`.

- [Pinned Small artifact](https://huggingface.co/ggerganov/whisper.cpp/blob/f281eb45af861ab5e5297d23694b7d46e090c02c/ggml-small-q5_1.bin): 190,085,487 bytes; SHA-256 `ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb`.
- LFS metadata was checked through the official Hugging Face tree API. This verifies provenance, not recognition accuracy or latency on Android.
- [Whisper model/runtime license and model tradeoffs](https://github.com/openai/whisper/blob/main/README.md). The larger option is not claimed to be universally best; bilingual recordings and phone latency must be compared.

## Other requested providers: not silently substituted

- Offline Android TTS supports installed local engines, including an independently installed [Sherpa Android TTS engine](https://k2-fsa.github.io/sherpa/onnx/tts/apk-engine.html). Network or not-installed voices are rejected before synthesis. Such engine-managed voices are not claimed to persist in SAF.
- A bundled Indonesian Piper voice is **BLOCKED on license provenance**: the [news_tts model card](https://huggingface.co/rhasspy/piper-voices/blob/main/id/id_ID/news_tts/medium/MODEL_CARD) redirects dataset licensing to another URL rather than providing an unambiguous redistributable voice license. The repository's general license is not sufficient proof for that voice.
- Acoustic speaker identification/diarization is **PENDING**. [Sherpa](https://k2-fsa.github.io/sherpa/onnx/speaker-identification/index.html) supports actual speaker embeddings; language-based direction is not their substitute. The [official WeSpeaker model](https://huggingface.co/Wespeaker/wespeaker-voxceleb-resnet34-LM) has its own CC-BY-4.0 license. A matching Android feature extractor/runtime, model checksum and real two-speaker acceptance must be integrated before presenting acoustic identity.
- YOLO/MediaPipe object detection and Moondream scene description are **PENDING**, distinct from already implemented OCR. [Moondream's current local quickstart](https://docs.moondream.ai/quickstart/) is not evidence of a verified Android-local runtime. No image upload, invented object detection, or fabricated description is added.
