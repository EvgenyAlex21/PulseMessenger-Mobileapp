#!/usr/bin/env python3
"""Train/evaluate a small auditable Pulse ranking model from privacy-screened CSV.

This is an offline pipeline, not a production recommender or a claim that a model
has been trained for Pulse. It deliberately accepts a fixed feature allowlist and
keeps user keys only for group splitting/evaluation; raw user identifiers are not
written into the artifact.

CSV columns:
  user_key, post_id, author_id, label, moderation_eligible, fraud_reviewed,
  freshness_hours, creator_followed, topic_interaction_score,
  estimated_watch_completion_rate, content_quality_score,
  creator_recent_engagement, post_format_match

Values for moderation_eligible and fraud_reviewed must be 1 for every row.
Rows should already be pseudonymized and must not contain direct identifiers.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
import random
import statistics
import sys
from collections import defaultdict
from pathlib import Path
from typing import Any

FEATURES = (
    "freshness_hours",
    "creator_followed",
    "topic_interaction_score",
    "estimated_watch_completion_rate",
    "content_quality_score",
    "creator_recent_engagement",
    "post_format_match",
)
REQUIRED = {
    "user_key", "post_id", "author_id", "label", "moderation_eligible", "fraud_reviewed", *FEATURES
}
SENSITIVE_NAMES = {
    "race", "ethnicity", "religion", "health", "medical_condition", "disability",
    "sexual_orientation", "political_opinion", "union_membership", "biometric",
    "precise_location", "financial_distress", "immigration_status", "credit_score",
}


def sigmoid(value: float) -> float:
    if value >= 35:
        return 1.0
    if value <= -35:
        return 0.0
    return 1.0 / (1.0 + math.exp(-value))


def deterministic_split(user_key: str) -> str:
    digest = hashlib.sha256(user_key.encode("utf-8")).digest()
    return "test" if int.from_bytes(digest[:4], "big") % 5 == 0 else "train"


def read_rows(path: Path) -> list[dict[str, Any]]:
    with path.open("r", encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle)
        headers = set(reader.fieldnames or [])
        missing = REQUIRED - headers
        if missing:
            raise ValueError(f"missing columns: {', '.join(sorted(missing))}")
        forbidden = sorted({h.lower() for h in headers} & SENSITIVE_NAMES)
        if forbidden:
            raise ValueError(f"sensitive feature columns are prohibited: {', '.join(forbidden)}")
        extra_features = sorted(h for h in headers if h not in REQUIRED)
        if extra_features:
            raise ValueError(f"unreviewed columns are not accepted: {', '.join(extra_features)}")
        rows: list[dict[str, Any]] = []
        for line_no, source in enumerate(reader, start=2):
            if source["moderation_eligible"].strip() != "1":
                raise ValueError(f"row {line_no}: dataset must exclude non-visible/unmoderated content")
            if source["fraud_reviewed"].strip() != "1":
                raise ValueError(f"row {line_no}: training row has not passed telemetry fraud review")
            if source["label"].strip() not in {"0", "1"}:
                raise ValueError(f"row {line_no}: label must be 0 or 1")
            user_key = source["user_key"].strip()
            post_id = source["post_id"].strip()
            author_id = source["author_id"].strip()
            if not user_key or len(user_key) > 128 or not post_id or len(post_id) > 128 or not author_id or len(author_id) > 128:
                raise ValueError(f"row {line_no}: grouping keys must be non-empty pseudonyms")
            features: list[float] = []
            for name in FEATURES:
                try:
                    value = float(source[name])
                except (TypeError, ValueError) as exc:
                    raise ValueError(f"row {line_no}: invalid numeric feature {name}") from exc
                if not math.isfinite(value):
                    raise ValueError(f"row {line_no}: non-finite value in {name}")
                if name in {"creator_followed", "post_format_match"} and value not in (0.0, 1.0):
                    raise ValueError(f"row {line_no}: {name} must be 0 or 1")
                if name in {"estimated_watch_completion_rate", "content_quality_score", "topic_interaction_score", "post_format_match", "creator_followed"} and not 0 <= value <= 1:
                    raise ValueError(f"row {line_no}: {name} must be in [0,1]")
                if name in {"freshness_hours", "creator_recent_engagement"} and value < 0:
                    raise ValueError(f"row {line_no}: {name} cannot be negative")
                features.append(value)
            rows.append({"user": user_key, "post": post_id, "author": author_id, "y": int(source["label"]), "x": features})
    if not rows:
        raise ValueError("dataset is empty")
    return rows


def fit_scaler(rows: list[dict[str, Any]]) -> tuple[list[float], list[float]]:
    means = [statistics.fmean(row["x"][i] for row in rows) for i in range(len(FEATURES))]
    stds = []
    for i, mean in enumerate(means):
        std = statistics.pstdev(row["x"][i] for row in rows)
        stds.append(std if std > 1e-9 else 1.0)
    return means, stds


def transform(row: dict[str, Any], means: list[float], stds: list[float]) -> list[float]:
    return [(v - means[i]) / stds[i] for i, v in enumerate(row["x"])]


def train(rows: list[dict[str, Any]], means: list[float], stds: list[float], seed: int) -> tuple[float, list[float]]:
    rng = random.Random(seed)
    weights = [0.0] * len(FEATURES)
    bias = 0.0
    lr, l2, epochs = 0.035, 0.002, 160
    normalized = [(transform(r, means, stds), r["y"]) for r in rows]
    for epoch in range(epochs):
        rng.shuffle(normalized)
        rate = lr / (1.0 + epoch * 0.012)
        for x, y in normalized:
            prediction = sigmoid(bias + sum(w * v for w, v in zip(weights, x)))
            error = prediction - y
            bias -= rate * error
            for i, value in enumerate(x):
                weights[i] -= rate * (error * value + l2 * weights[i])
    return bias, weights


def ranked_groups(rows: list[dict[str, Any]], bias: float, weights: list[float], means: list[float], stds: list[float]) -> dict[str, list[dict[str, Any]]]:
    grouped: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for row in rows:
        score = sigmoid(bias + sum(w * v for w, v in zip(weights, transform(row, means, stds))))
        grouped[row["user"]].append({**row, "score": score})
    for user_key, items in list(grouped.items()):
        items.sort(key=lambda item: (-item["score"], item["post"]))
        # Mirror the serving-side maximum of three posts per author.
        selected: list[dict[str, Any]] = []
        author_counts: dict[str, int] = defaultdict(int)
        for item in items:
            if author_counts[item["author"]] >= 3:
                continue
            selected.append(item)
            author_counts[item["author"]] += 1
        grouped[user_key] = selected
    return grouped


def evaluate(rows: list[dict[str, Any]], bias: float, weights: list[float], means: list[float], stds: list[float]) -> dict[str, float]:
    groups = ranked_groups(rows, bias, weights, means, stds)
    ndcgs, recalls, author_diversities = [], [], []
    recommended_posts: set[str] = set()
    for items in groups.values():
        positives = sum(item["y"] for item in items)
        top10 = items[:10]
        dcg = sum((1.0 / math.log2(rank + 2)) for rank, item in enumerate(top10) if item["y"] == 1)
        ideal = sum(1.0 / math.log2(rank + 2) for rank in range(min(positives, 10)))
        ndcgs.append(dcg / ideal if ideal else 0.0)
        recalls.append(sum(item["y"] for item in items[:20]) / positives if positives else 0.0)
        authors = {item["author"] for item in top10}
        author_diversities.append(len(authors) / max(1, len(top10)))
        recommended_posts.update(item["post"] for item in items[:20])
    catalog = {row["post"] for row in rows}
    return {
        "ndcg_at_10": statistics.fmean(ndcgs) if ndcgs else 0.0,
        "recall_at_20": statistics.fmean(recalls) if recalls else 0.0,
        "catalog_coverage": len(recommended_posts) / max(1, len(catalog)),
        "author_diversity": statistics.fmean(author_diversities) if author_diversities else 0.0,
        "users_evaluated": float(len(groups)),
        "rows_evaluated": float(len(rows)),
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dataset", type=Path, help="privacy-screened CSV dataset")
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--seed", type=int, default=20261227)
    parser.add_argument("--minimum-rows", type=int, default=500)
    args = parser.parse_args()
    try:
        rows = read_rows(args.dataset)
        if len(rows) < args.minimum_rows:
            raise ValueError(f"need at least {args.minimum_rows} reviewed rows; received {len(rows)}")
        train_rows = [r for r in rows if deterministic_split(r["user"]) == "train"]
        test_rows = [r for r in rows if deterministic_split(r["user"]) == "test"]
        if len(train_rows) < 100 or len(test_rows) < 50 or len({r["y"] for r in train_rows}) < 2 or len({r["y"] for r in test_rows}) < 2:
            raise ValueError("grouped split is too small or lacks both labels; collect a broader reviewed dataset")
        means, stds = fit_scaler(train_rows)
        bias, weights = train(train_rows, means, stds, args.seed)
        metrics = evaluate(test_rows, bias, weights, means, stds)
        # Exposure caps are applied by the serving query; test output verifies the
        # same rule instead of assuming ranker output is sufficient by itself.
        groups = ranked_groups(test_rows, bias, weights, means, stds)
        author_cap_violations = sum(1 for items in groups.values() if any(sum(x["author"] == a for x in items[:10]) > 3 for a in {x["author"] for x in items[:10]}))
        safety = {
            "sensitive_feature_scan_passed": True,
            "moderation_filter_passed": True,
            "exposure_caps_passed": author_cap_violations == 0,
            "anti_gaming_passed": False,
            "anti_gaming_note": "Requires independent fraud/abuse red-team evaluation; not inferred from offline ranking metrics.",
            "author_cap_violations": author_cap_violations,
        }
        artifact = {
            "model_name": "pulse_logistic_ranker",
            "model_version": "1.0.0-candidate",
            "feature_schema_version": 1,
            "algorithm": "standardized_logistic_regression_sgd",
            "features": list(FEATURES),
            "normalization": {"mean": means, "std": stds},
            "bias": bias,
            "weights": weights,
            "training": {"rows": len(train_rows), "users": len({r['user'] for r in train_rows}), "seed": args.seed},
            "limitations": ["not production validated", "no online serving integration", "no anti-gaming approval", "no user identity or sensitive features"],
        }
        artifact_bytes = json.dumps(artifact, sort_keys=True, separators=(",", ":")).encode("utf-8")
        artifact_sha = hashlib.sha256(artifact_bytes).hexdigest()
        report = {
            "artifact_sha256": artifact_sha,
            "dataset_sha256": hashlib.sha256(args.dataset.read_bytes()).hexdigest(),
            "feature_schema_version": 1,
            "offline_metrics": metrics,
            "safety_metrics": safety,
            "promotion_ready": False,
            "promotion_blockers": ["anti_gaming_passed=false", "independent review required", "online shadow evaluation not run"],
        }
        args.output_dir.mkdir(parents=True, exist_ok=True)
        (args.output_dir / "model-candidate.json").write_bytes(artifact_bytes)
        (args.output_dir / "evaluation-report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        print(json.dumps({"artifact_sha256": artifact_sha, "offline_metrics": metrics, "safety_metrics": safety, "promotion_ready": False}, indent=2))
        return 0
    except (OSError, ValueError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
