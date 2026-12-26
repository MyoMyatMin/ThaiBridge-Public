# ThaiBridge Local Model Preparation Tool (BYOM)

`tools/prepare-models.py` prepares verified offline **Typhoon ASR Edge** (batch) and **Typhoon ASR Edge Streaming** model folders locally on your machine from official pinned upstream sources.

- **Reuses upstream conversion:** Calls `engine/tools/export_weights.py` from pinned `pongib/typhoon-asr-inference@0974c697eea4070981d3eb13adced1e06113a1d3` rather than implementing a second converter.
- **No silent downloads:** Refuses any network request unless you explicitly pass `--download` and confirm the upstream URL, SHA-256, CC BY-SA 4.0 license, and [OpenTyphoon Terms and Conditions](https://opentyphoon.ai/tac).
- **Zero uploads:** Never uploads audio, transcripts, or telemetry. Runtime transcription stays 100% offline.

## Requirements

- Python 3.10+ with the verified exporter packages (`torch==2.8.0`, `numpy==2.2.6`, `safetensors==0.6.2`, `sentencepiece==0.2.1`, `pyyaml==6.0.3`, `packaging`), e.g. in a dedicated virtual environment.
- Git (if cloning the pinned upstream exporter).

## Usage

### 1. Inspect pinned revisions and SHA-256 manifests (offline)

```sh
python3 tools/prepare-models.py manifest
```

### 2. Prepare from an already downloaded official `.nemo` checkpoint (offline)

```sh
# Batch Typhoon ASR Edge
python3 tools/prepare-models.py batch \
  --local-checkpoint /path/to/typhoon_asr_edge.nemo \
  --exporter-repo /path/to/typhoon-asr-inference \
  --python /path/to/exporter-venv/bin/python \
  --output ./thaibridge-models

# Streaming Typhoon ASR Edge (Quick Conversation & Floating Live Captions)
python3 tools/prepare-models.py streaming \
  --local-checkpoint /path/to/typhoon_asr_edge_streaming.nemo \
  --exporter-repo /path/to/typhoon-asr-inference \
  --python /path/to/exporter-venv/bin/python \
  --output ./thaibridge-models
```

### 3. Prepare with explicit user-confirmed download from official upstream sources

```sh
python3 tools/prepare-models.py batch \
  --download \
  --python /path/to/exporter-venv/bin/python \
  --output ./thaibridge-models
```

The tool prints the exact upstream URL, byte size, SHA-256, CC BY-SA 4.0 license, and `https://opentyphoon.ai/tac` notice and waits for `YES` before downloading.

### 4. Verify an already converted folder (offline)

```sh
python3 tools/prepare-models.py batch --verify-only ./thaibridge-models/typhoon-asr-edge/edge-export
python3 tools/prepare-models.py streaming --verify-only ./thaibridge-models/typhoon-asr-edge-streaming/edge-streaming-f32
```

### 5. Optional acoustic keyword verifiers (macOS BYOM batch boosting)

To enable verified acoustic keyword boosting in the macOS BYOM build, add `--with-keyword-verifiers` when preparing `batch`. This copies and SHA-256-verifies `kws_verifier.json` and `kws_verifier_stage1.json` locally from your pinned `typhoon-asr-inference` checkout into `edge-export/`.

## Output Layout

Each prepared model creates a folder containing the 4-file import directory plus attribution, license, install instructions, and `SHA256SUMS.txt` **outside** the import folder:

- `typhoon-asr-edge/edge-export/` (`config.json`, `model.safetensors`, `tokenizer.json`, `vocab.json`)
- `typhoon-asr-edge/{ATTRIBUTION.txt,LICENSE-CC-BY-SA-4.0.txt,INSTALL.txt,SHA256SUMS.txt}`
- `typhoon-asr-edge-streaming/edge-streaming-f32/` (`config.json`, `model.safetensors`, `tokenizer.json`, `vocab.json`)
- `typhoon-asr-edge-streaming/{ATTRIBUTION.txt,LICENSE-CC-BY-SA-4.0.txt,INSTALL.txt,SHA256SUMS.txt}`
