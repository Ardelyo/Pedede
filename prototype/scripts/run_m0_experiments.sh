#!/usr/bin/env bash
# Reproduce the M0 numbers in RESULTS.md: per config, tune on landmarks_gt then score landmarks_holdout.
set -euo pipefail
cd "$(dirname "$0")/.."
P=.venv/bin/pedede-proto
TRAIN=demo_data/landmarks_gt; HOLD=demo_data/landmarks_holdout
for cfg in "128 70" "256 70" "768 70" "256 280"; do
  set -- $cfg; dim=$1; tok=$2
  best=$($P tune $TRAIN --dim $dim --vision-tokens $tok --threads 4 \
         --taus 0.08 0.10 0.12 0.14 0.16 0.18 0.20 0.22 0.25 0.30 --betas 0.2 --min-sizes 2 3 2>/dev/null | tail -1)
  tau=$(sed -E 's/.*tau=([0-9.]+).*/\1/' <<<"$best"); ms=$(sed -E 's/.*min_size=([0-9]+).*/\1/' <<<"$best")
  hold=$($P evaluate $HOLD --dim $dim --vision-tokens $tok --threads 4 --tau $tau --min-size $ms 2>/dev/null \
         | python3 -c "import sys,json; r=json.load(sys.stdin); m=r['model']; print(f\"holdout F1={m['pairwise_f1']} ARI={m['ari']} folders={m['n_pred']}/{m['n_gt']} embed={r['timings_s']['embed']}s\")")
  echo "dim=$dim tokens=$tok | train $best | $hold"
done
echo "--- bench (32 images, 4 threads)"
$P bench $TRAIN -n 32 --threads 4 --budgets 70 140 280 2>/dev/null
