#!/bin/bash
# Extract model-specific acoustic classifiers from the pinned upstream revision.
set -euo pipefail
runtime=${1:?Pinned runtime checkout required}
output=${2:?Output directory required}
revision=0974c697eea4070981d3eb13adced1e06113a1d3
mkdir -p "$output"
for file in kws_verifier.json kws_verifier_stage1.json; do
  git -C "$runtime" show "$revision:models/typhoon-asr-edge/$file" > "$output/$file"
done
(
  cd "$output"
  shasum -a 256 -c <<'SUMS'
22b68627adc75ccf83ff733207ee148157691cd431fd9befbca1a81e939da9c8  kws_verifier.json
da6fdacba778683f2686534b48d2394e6bb455def9b8dfb8ce7d629abfcc5d41  kws_verifier_stage1.json
SUMS
)
