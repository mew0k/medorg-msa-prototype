#!/usr/bin/env bash
# Полное воспроизведение: сборка, модульные тесты, серии экспериментов Э1–Э4, обработка результатов.
# Требуется: JDK 21+, Maven 3.9+, Python 3.11+ с пакетами из requirements.txt.
# Полный прогон занимает около 50 минут. Быстрая проверка: QUICK=1 ./run_all.sh
set -euo pipefail
cd "$(dirname "$0")"

mvn -B -q -DskipTests package
mvn -B test | grep -E "Tests run|BUILD" | tee results/tests_report.txt

rm -f results/runs.jsonl results/journal.log results/timeline_*.json
if [ "${QUICK:-0}" = "1" ]; then
  python3 experiments/run_experiments.py --quick
else
  python3 experiments/run_experiments.py
fi
python3 experiments/analyze.py
