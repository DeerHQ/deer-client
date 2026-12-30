#!/usr/bin/env bash
# Mette sopra il commit di main già in cartella le pull request di un lotto della
# coda, nell'ordine in cui entreranno: è ciò che main diventa se il lotto è verde.
#
#   LOTTO="#12@<sha> #15@<sha>" scripts/lotto.sh
#
# Il lotto lo decide auto_merge.py, che lo scrive nella corsa di build.yml. Se due
# pull request sono in conflitto lo script fallisce, e il bot dimezza il lotto.
set -euo pipefail

forma='^#[0-9]+@[0-9a-f]{40}$'
read -ra voci <<< "${LOTTO:?manca LOTTO}"
for voce in "${voci[@]}"; do
  if ! [[ "$voce" =~ $forma ]]; then
    echo "voce del lotto non valida: $voce" >&2
    exit 2
  fi
  commit=${voce#*@}
  git fetch --quiet --no-tags origin "$commit"
  # Lo stesso messaggio che GitHub scrive, più corto. Non va da nessuna parte.
  git -c user.name="deer bot" -c user.email="bot@deer.invalid" \
    merge --quiet --no-ff -m "Coda: ${voce%@*}" "$commit"
done
git log --oneline --first-parent -n "$((${#voci[@]} + 1))"
