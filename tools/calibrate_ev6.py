#!/usr/bin/env python3
"""Compare anonymous EV6 trips and DC charge sessions. Produces a review report only."""
import argparse
import csv
import json
import math
from collections import defaultdict
from pathlib import Path
from statistics import median

COLUMNS = "kind,run,capacity_kwh,start_soc,predicted_soc,actual_soc,dc_kw".split(",")
PROFILES = {58.0: 58000, 77.4: 77400, 84.0: 84000}


def number(value, low=0.0, high=100.0):
    n = float(value)
    if not low <= n <= high:
        raise ValueError
    return n


def reference_power(profile, capacity, soc):
    params = profile["capacity_profiles"][str(capacity)]["charging_contract"]["vehicle_parameters"]
    x = params["vehicle_energy_axis_wh"]
    y = params["vehicle_charge_axis_w"]
    if (len(x) != len(y) or len(x) < 2 or x[0] != 0 or x[-1] != capacity
            or any(b <= a for a, b in zip(x, x[1:]))
            or not all(math.isfinite(v) and 0 < v < 500000 for v in y)):
        raise ValueError("Invalid charging curve")
    energy = capacity * soc / 100
    for i in range(1, len(x)):
        if energy <= x[i]:
            t = (energy - x[i - 1]) / (x[i] - x[i - 1])
            return round((y[i-1] + t * (y[i] - y[i-1])) / 1000, 2)
    raise ValueError("Missing charging curve")


def analyze(stream, profile=None):
    rows = csv.DictReader(stream)
    if rows.fieldnames != COLUMNS:
        raise ValueError("Use the exact CSV header in the calibration template")
    if profile is not None and not profile["profile_id"].startswith("kia.ev6."):
        raise ValueError("Expected an EV6 reference profile")
    trips = defaultdict(dict)
    dc = defaultdict(lambda: defaultdict(lambda: defaultdict(list)))
    excluded = defaultdict(int)
    seen = set()
    for row in rows:
        try:
            if None in row or None in row.values():
                raise ValueError
            run = int(row["run"])
            if run < 1:
                raise ValueError
            cap = PROFILES[float(row["capacity_kwh"])]
            soc = number(row["actual_soc"])
            if row["kind"] == "trip" and row["dc_kw"] == "":
                if (cap, run) in seen:
                    raise ValueError
                seen.add((cap, run))
                start = number(row["start_soc"])
                prediction = number(row["predicted_soc"])
                if start - prediction < 10 or start <= soc:
                    excluded[cap] += 1
                    continue
                trips[cap][run] = (soc - prediction, (start - soc) / (start - prediction))
            elif row["kind"] == "dc" and not (row["start_soc"] or row["predicted_soc"]):
                # One vote per charge session per five-point band, regardless of sampling rate.
                band = min(95, int(soc // 5) * 5)
                dc[cap][band][run].append((soc, number(row["dc_kw"], 0.1, 350)))
            else:
                raise ValueError
        except (KeyError, ValueError, TypeError, OverflowError):
            raise ValueError(f"Invalid or repeated observation on line {rows.line_num}") from None
    result = {}
    for cap in sorted(set(dc) | set(trips) | set(excluded)):
        values = list(trips[cap].values())
        item = {"trips": len(values), "excluded": excluded[cap], "dc": [], "candidate_factor": None}
        result[str(cap)] = item
        if values:
            factor = median(r for _, r in values)
            mad = median(abs(r - factor) for _, r in values)
            item["median_actual_minus_predicted_pct_points"] = round(median(e for e, _ in values), 2)
            item["ratio_mad"] = round(mad, 4)
            if len(values) >= 5 and 0.8 <= factor <= 1.2 and mad <= 0.1:
                item["candidate_factor"] = round(factor, 4)
                if profile is not None:
                    base = profile["consumption_contract"]["vehicle_parameters"]["vehicle_consumption_values_wh_per_m"]
                    item["candidate_wh_per_m"] = [round(number(v, 0.001, 2) * factor, 6) for v in base]
        for band, sessions in sorted(dc[cap].items()):
            point = {"lower_soc": band, "runs": len(sessions)}
            item["dc"].append(point)
            if len(sessions) >= 3:
                point["median_kw"] = round(median(median(v for _, v in a) for a in sessions.values()), 2)
                if profile is not None:
                    ref = median(median(reference_power(profile, cap, s) for s, _ in a) for a in sessions.values())
                    point["reference_kw"] = round(ref, 2)
                    point["delta_kw"] = round(point["median_kw"] - ref, 2)
    return {"review_only": True, "profiles_wh": result}


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("csv", type=Path)
    cli.add_argument("--reference", type=Path, help="Optional EV6 profiles.json from the EV routing source")
    args = cli.parse_args()
    try:
        profile = json.loads(args.reference.read_text()) if args.reference else None
        with args.csv.open(encoding="utf-8-sig", newline="") as stream:
            print(json.dumps(analyze(stream, profile), indent=2, allow_nan=False))
    except (OSError, csv.Error, TypeError, ValueError, AttributeError, KeyError, OverflowError) as exc:
        cli.error(str(exc) if type(exc) is ValueError else "Cannot parse input or EV6 reference")


if __name__ == "__main__":
    main()
