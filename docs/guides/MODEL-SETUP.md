# Offline model setup

## Android

Use **Model setup** on Home or **Settings → Import model files**. Transfer files to local phone storage first. For **Import Edge**, select the folder containing exactly the four files below. For **Import Whisper**, select the single `ggml-base-q5_1.bin` file. ThaiBridge checks sizes and hashes before installing either model. The global default is Typhoon ASR Edge on a fresh install. Existing settings and per-session overrides continue to apply. Whisper Base is Experimental.

## Typhoon ASR Edge

Use a verified four-file export. If the Android model ZIP is included with your release, extract it, verify its SHA256SUMS.txt, and select its edge-export folder during import. To prepare the files yourself, obtain the [pinned Typhoon Team / SCB 10X checkpoint](https://huggingface.co/typhoon-ai/typhoon-asr-edge/resolve/da33d5b3ddb219e9151baf2b4429dfe50cfdc0f8/typhoon_asr_edge.nemo). Verify the checkpoint SHA-256 `5a66e44bf6467c91ca01898cd166c7c57dc1482f5da66026fc87102fd78aa3b9`. Use `engine/tools/export_weights.py` from [Typhoon Rust revision 0974c697eea4070981d3eb13adced1e06113a1d3](https://github.com/pongib/typhoon-asr-inference/tree/0974c697eea4070981d3eb13adced1e06113a1d3), with the verified exporter environment (PyTorch 2.8.0, NumPy 2.2.6, Safetensors 0.6.2, SentencePiece 0.2.1 and PyYAML 6.0.3).

```sh
python engine/tools/export_weights.py /path/to/typhoon_asr_edge.nemo /path/to/edge-export
```

Verify the output before copying or importing it. The preview accepts the exact hashes below. If the conversion produces different hashes, use a verified export. The conversion changes the checkpoint format. The weights and export are covered by CC BY-SA 4.0. Keep the author attribution, pinned source and conversion notice with any approved distribution. [Attribution and notices](../../licenses/THIRD-PARTY-NOTICES.txt)

| Export file | Bytes | SHA-256 |
| --- | ---: | --- |
| `config.json` | 1,330 | `b4db5767e8d2b81215966e0676901c3c0c0ca3b3f27a33072b136ea36b627419` |
| `model.safetensors` | 132,748,060 | `b8c0092a3bc1a9f900614ca077f8dcd625c1649949f48cfe739498ee91c13306` |
| `tokenizer.json` | 46,585 | `2468eed7cc48d209e2d1afb5c8a18a234321107766a6893d538672091e5f46ea` |
| `vocab.json` | 29,149 | `c524fa728033dd2c1d88dbecda90706582eabbb28b4370a41381cd2705c7dfdc` |

The prepared Android model package is a separate archive containing a four-file model folder, with attribution, license and checksums beside it. The extra notice files belong outside the four-file import folder. macOS bundles this exact export for the local acceptance candidate.

## Whisper Base Q5_1

Download the [pinned whisper.cpp model file](https://huggingface.co/ggerganov/whisper.cpp/resolve/3e251d613ae82c33b1dcca9f0406c697c3f9d083/ggml-base-q5_1.bin). SHA-256 is `422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898`. [Whisper notices](../../licenses/ANDROID-NOTICES.txt)
