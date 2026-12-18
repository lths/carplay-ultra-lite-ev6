# EV6 arrival and charging calibration

Use this offline tool to compare Apple Maps predictions with your own observations. It has no vehicle,
network or routing-provider access. Keep the working CSV private. The JSON contains aggregate results
only. No trip data is collected automatically.

Copy [the blank CSV](ev6-calibration-template.csv) outside the repository. Use a new positive integer
for each trip or charging session. Don't include names, coordinates, timestamps or phone identifiers.
Record data only when parked. Keep separate files for distinct trims or driving conditions.

The following rows illustrate the format using fictional numbers.

```csv
kind,run,capacity_kwh,start_soc,predicted_soc,actual_soc,dc_kw
trip,1,77.4,80,55,53,
dc,2,77.4,,,48,150
dc,2,77.4,,,49,148
```

For a trip without an intermediate charge, note departure charge, the prediction **at departure** and
the actual arrival charge. Use percentages from 0 to 100. For DC charging, enter the actual charge
percentage and the power in kW at the same moment. Repeat a run number only for readings during
one charging session. Check the capacity against the trim before using 58, 77.4 or 84 kWh.

```sh
python3 tools/calibrate_ev6.py ~/ev6.csv
python3 tools/calibrate_ev6.py ~/ev6.csv --reference /path/to/kia/ev6/profiles.json > ~/ev6-review.json
```

The optional reference is the EV6 file from the
[EV routing project](https://github.com/isaacwisdom/egmp-carplay-ev-routing) v0.5.2 source.
No reference file is overwritten. Each capacity has a separate result. Negative arrival error means
the actual arrival charge was lower than predicted.

The report excludes trips with a predicted drop below ten percentage points or no actual drop.
The correction factor is the median actual drop divided by the predicted drop **per trip**.
A candidate requires at least five trips, a median ratio between 0.8 and 1.2 and median absolute
deviation at most 0.1. Those are review thresholds chosen for this tool. A reference file adds a
candidate consumption array for that capacity. Check it against independent trips before proposing
any change to the provider’s shared model.

The DC section groups five-point charge bands and takes the median of each run’s median power.
Three sessions per band are required for a power comparison. Reference power uses linear interpolation
at the measured charge levels. Temperature and charger limits affect the comparison. The report cannot
determine a pack’s charging limit or change Apple Maps.
