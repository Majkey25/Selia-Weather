#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
(
  cd blood
  blood check
  blood lint
  BLOOD_CPU=generic blood build radar --release --emit cdylib --target wasm32-unknown -o ../web/radar.wasm
)
node --test web/core.test.mjs web/radar.test.mjs
