from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import pandas as pd


def save_results(
    per_fiber: pd.DataFrame,
    summary: dict[str, Any],
    output_dir: str | Path,
    stem: str = "cape_rfq",
) -> dict[str, Path]:
    out = Path(output_dir)
    out.mkdir(parents=True, exist_ok=True)
    per_fiber_path = out / f"{stem}_per_fiber.csv"
    summary_path = out / f"{stem}_summary.json"
    per_fiber.to_csv(per_fiber_path, index=False)
    summary_path.write_text(json.dumps(summary, indent=2), encoding="utf-8")
    return {"per_fiber": per_fiber_path, "summary": summary_path}


def load_parameters(path: str | Path) -> dict[str, Any]:
    return json.loads(Path(path).read_text(encoding="utf-8"))


def write_parameters(parameters: dict[str, Any], path: str | Path) -> Path:
    target = Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps(parameters, indent=2), encoding="utf-8")
    return target

