from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from staynest_intelligence.domain import ForecastEngine, synthetic_history


def main() -> None:
    parser = argparse.ArgumentParser(description="Evaluate on seeded synthetic booking history.")
    parser.add_argument("--days", type=int, default=1095)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--metadata", type=Path, default=Path("artifacts/forecast-evaluation.json"))
    args = parser.parse_args()
    engine = ForecastEngine(synthetic_history(args.days, args.seed), seed=args.seed)
    args.metadata.parent.mkdir(parents=True, exist_ok=True)
    args.metadata.write_text(json.dumps(engine.metrics, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(engine.metrics, indent=2))


if __name__ == "__main__":
    main()
