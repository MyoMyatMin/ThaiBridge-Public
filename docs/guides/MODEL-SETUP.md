# Offline Model Setup (Bring Your Own Model)

ThaiBridge public installers do **not** bundle Typhoon ASR model weights. Prepare verified four-file model exports locally on your computer from the official pinned upstream checkpoints using [`tools/prepare-models.py`](../../tools/README.md), then import those folders into macOS and/or Android.

Both platforms verify exact byte sizes and SHA-256 digests before installing any model, reject missing, corrupted, or swapped folders with an actionable error, and preserve imported models across upgrades.

## Recommended: Prepare Locally with `tools/prepare-models.py`

See [`tools/README.md`](../../tools/README.md) for full options (including `--local-checkpoint` for already downloaded `.nemo` files and `--verify-only` for offline manifest checks). The tool calls the pinned upstream `engine/tools/export_weights.py` from `pongib/typhoon-asr-inference@0974c697eea4070981d3eb13adced1e06113a1d3` and never downloads anything silently.

```sh
# Print pinned upstream URLs, revisions, and accepted SHA-256 manifests (offline)
python3 tools/prepare-models.py manifest

# Prepare batch Edge from an already downloaded official checkpoint (offline)
python3 tools/prepare-models.py batch \
  --local-checkpoint /path/to/typhoon_asr_edge.nemo \
  --exporter-repo /path/to/typhoon-asr-inference \
  --python /path/to/exporter-venv/bin/python \
  --output ./thaibridge-models

# Prepare optional streaming Edge from an already downloaded official checkpoint (offline)
python3 tools/prepare-models.py streaming \
  --local-checkpoint /path/to/typhoon_asr_edge_streaming.nemo \
  --exporter-repo /path/to/typhoon-asr-inference \
  --python /path/to/exporter-venv/bin/python \
  --output ./thaibridge-models
```

To let the tool fetch official checkpoints directly after showing upstream URLs, checksums, CC BY-SA 4.0 license, and [OpenTyphoon Terms and Conditions](https://opentyphoon.ai/tac) for confirmation, pass `--download` instead of `--local-checkpoint`.

## Typhoon ASR Edge (Batch — Default)

- **Official upstream checkpoint:** [`typhoon-ai/typhoon-asr-edge@da33d5b3ddb219e9151baf2b4429dfe50cfdc0f8`](https://huggingface.co/typhoon-ai/typhoon-asr-edge/resolve/da33d5b3ddb219e9151baf2b4429dfe50cfdc0f8/typhoon_asr_edge.nemo) (`133,335,040` bytes, SHA-256 `5a66e44bf6467c91ca01898cd166c7c57dc1482f5da66026fc87102fd78aa3b9`)
- **Upstream terms:** Weights CC BY-SA 4.0; model card also links [OpenTyphoon Terms and Conditions](https://opentyphoon.ai/tac).
- **Import folder:** `edge-export/` (keep `ATTRIBUTION.txt`, `LICENSE-CC-BY-SA-4.0.txt`, `INSTALL.txt`, and `SHA256SUMS.txt` outside this folder).

| Export file | Bytes | SHA-256 |
| --- | ---: | --- |
| `config.json` | 1,330 | `b4db5767e8d2b81215966e0676901c3c0c0ca3b3f27a33072b136ea36b627419` |
| `model.safetensors` | 132,748,060 | `b8c0092a3bc1a9f900614ca077f8dcd625c1649949f48cfe739498ee91c13306` |
| `tokenizer.json` | 46,585 | `2468eed7cc48d209e2d1afb5c8a18a234321107766a6893d538672091e5f46ea` |
| `vocab.json` | 29,149 | `c524fa728033dd2c1d88dbecda90706582eabbb28b4370a41381cd2705c7dfdc` |

*(Optional for macOS BYOM keyword boosting: pass `--with-keyword-verifiers` to `tools/prepare-models.py batch` to copy and verify `kws_verifier.json` and `kws_verifier_stage1.json` locally from your pinned `typhoon-asr-inference` checkout into `edge-export/`.)*

## Typhoon ASR Edge Streaming (Optional — Quick Conversation & Floating Live Captions)

- **Official upstream checkpoint:** [`typhoon-ai/typhoon-asr-edge-streaming@caca4873fdc8348e9cc6cac89d1090358510f2fb`](https://huggingface.co/typhoon-ai/typhoon-asr-edge-streaming/resolve/caca4873fdc8348e9cc6cac89d1090358510f2fb/typhoon_asr_edge_streaming.nemo) (`133,601,280` bytes, SHA-256 `a774f657929f1ddc014f2b66ac310ccdadfef09a01a6fbbb4c229f76d2daedc2`)
- **Upstream terms:** Weights CC BY-SA 4.0 / code Apache 2.0; model card also links [OpenTyphoon Terms and Conditions](https://opentyphoon.ai/tac).
- **Import folder:** `edge-streaming-f32/` (seeded with pinned `models/typhoon-asr-edge-streaming/config.json` from `typhoon-asr-inference@0974c697` before export so `global_stats` match byte-for-byte).

| Export file | Bytes | SHA-256 |
| --- | ---: | --- |
| `config.json` | 5,383 | `0acb316e4b331b68b524df9c1317d16cac98c64a61e44e9e94993df6abf85791` |
| `model.safetensors` | 133,010,220 | `0cd47396198fd854df9e51dae7e9bdab4fb5f0de9686c870f842f13dfa8c04e7` |
| `tokenizer.json` | 46,585 | `2468eed7cc48d209e2d1afb5c8a18a234321107766a6893d538672091e5f46ea` |
| `vocab.json` | 29,149 | `c524fa728033dd2c1d88dbecda90706582eabbb28b4370a41381cd2705c7dfdc` |

## Whisper Base Q5_1 (Optional — Experimental Batch on Android)

Licensed under **MIT** (available as a separate verified release archive `whisper-base-q5_1-android-0.3.0-preview.1.zip` or directly from [pinned whisper.cpp](https://huggingface.co/ggerganov/whisper.cpp/resolve/3e251d613ae82c33b1dcca9f0406c697c3f9d083/ggml-base-q5_1.bin), SHA-256 `422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898`). [Whisper notices](../../licenses/ANDROID-NOTICES.txt)
