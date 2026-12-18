import io
import json
import sys
from pathlib import Path
sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from calibrate_ev6 import analyze, COLUMNS

def check(ok, name):
    if not ok:
        raise AssertionError(name)
    print("ok " + name)

def report(rows, profile=None):
    return analyze(io.StringIO(",".join(COLUMNS) + "\n" + rows), profile)["profiles_wh"]

charged = {"vehicle_energy_axis_wh": [0, 77400], "vehicle_charge_axis_w": [200000, 100000]}
base = {"profile_id": "kia.ev6.test",
        "consumption_contract": {"vehicle_parameters": {"vehicle_consumption_values_wh_per_m": [.2]}},
        "capacity_profiles": {"77400": {"charging_contract": {"vehicle_parameters": charged}}}}
trips = "".join(f"trip,{i},77.4,90,70,68,\n" for i in range(1, 6))
p = report(trips + "trip,1,58,88,83,80,\ntrip,2,58,80,50,50,\n", base)
check(p["77400"]["candidate_wh_per_m"] == [0.22], "per-trim estimate from five trips")
check(p["58000"]["candidate_factor"] is None and p["58000"]["excluded"] == 1, "exclude short trips and isolate capacities")
check(report(trips.replace(",68,", ",40,"))["77400"]["candidate_factor"] is None, "suppress extreme changes")
check(report(trips.replace(",68,", ",60,", 2).replace(",68,", ",77,", 2))["77400"]["candidate_factor"] is None, "suppress noisy changes")
dc = "dc,1,77.4,,,50,240\n" * 10 + "dc,2,77.4,,,50,120\n"
check("median_kw" not in report(dc)["77400"]["dc"][0], "do not inflate sample counts")
r = report(dc+"dc,3,77.4,,,50,140\n", base)
check(r["77400"]["dc"][0]["delta_kw"] == -10, "session-balanced median against interpolated DC profile")
check('"run"' not in json.dumps(r), "no run IDs exported")
for invalid in [trips + trips, "trip,1,77.4,50,10,NaN,", "dc,1,77.4,,,20,75,location", "dc,2,60,,,50,90"]:
    try:
        report(invalid)
    except ValueError as err:
        check("location" not in str(err), "invalid observation rejected privately")
    else:
        raise AssertionError("bad CSV accepted")
