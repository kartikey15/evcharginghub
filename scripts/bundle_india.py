import re
S = r'''
import csv
import io
import json
import os
import re
import urllib.request
from datetime import datetime, timezone
CSV_URL = "https://raw.githubusercontent.com/reclaimchennai/india-ev-charging-dataset/main/data/charging_stations.csv"
JS_OUT = "app/src/main/assets/india_stations.js"
JSON_OUT = "app/src/main/assets/india_stations.json"
os.makedirs("app/src/main/assets", exist_ok=True)
def pick(row, *names):
@for n in names:
@@val = row.get(n)
@@if val is not None and str(val).strip() != "":
@@@return str(val).strip()
@return ""
def to_float(v, default=None):
@if v is None or v == "":
@@return default
@m = re.search(r"-?\d+(?:\.\d+)?", str(v))
@return float(m.group(0)) if m else default
def to_int(v, default=0):
@f = to_float(v, None)
@return int(round(f)) if f is not None else default
TWO_WHEELER_RE = re.compile(r"\b(ather|bolt\.?earth|boltearth|ola\s*electric|hero\s*vida|\bvida\b|yulu|river|bounce|simple\s*energy|chetak)\b", re.I)
try:
@req = urllib.request.Request(CSV_URL, headers={"User-Agent": "EVChargeHub-Builder/1.0"})
@with urllib.request.urlopen(req, timeout=60) as resp:
@@raw = resp.read().decode("utf-8-sig", errors="replace")
except Exception as e:
@print(f"::warning::Failed to download India dataset: {e}")
@if not os.path.exists(JS_OUT):
@@with open(JS_OUT, "w", encoding="utf-8") as f:
@@@f.write("window.INDIA_EV_META=null;window.INDIA_STATIONS=[];\n")
@if not os.path.exists(JSON_OUT):
@@with open(JSON_OUT, "w", encoding="utf-8") as f:
@@@f.write("[]")
@raise SystemExit(0)
reader = csv.DictReader(io.StringIO(raw))
print("CSV headers:", reader.fieldnames)
rows = []
states = set()
total = 0
dc_count = 0
skipped_2w = 0
skipped_slow = 0
for rec in reader:
@total += 1
@r = {k.strip().lower(): (v.strip() if isinstance(v, str) else v) for k, v in rec.items() if k}
@lat = to_float(pick(r, "lat", "latitude"))
@lng = to_float(pick(r, "lng", "lon", "longitude"))
@if lat is None or lng is None:
@@continue
@if not (6.0 <= lat <= 37.8 and 68.0 <= lng <= 97.6):
@@continue
@name = pick(r, "name", "station_name", "title", "location_name") or "EV Charging Station"
@operator = pick(r, "operator", "network", "brand", "cpo", "operator_name") or "Public Network"
@connectors = pick(r, "connectors", "connector_types", "plugs")
@conn_low = connectors.lower()
@max_kw = to_float(pick(r, "max_power_kw", "power_kw", "max_kw", "peak_power_kw"), 0.0) or 0.0
@if max_kw <= 0 and connectors:
@@kw_hits = [float(x) for x in re.findall(r"(\d+(?:\.\d+)?)\s*kw", conn_low)]
@@if kw_hits:
@@@max_kw = max(kw_hits)
@dc_pts = to_int(pick(r, "dc_points", "dc_guns", "dc_count"), 0)
@ac_pts = to_int(pick(r, "ac_points", "ac_guns", "ac_count"), 0)
@has_ccs = ("ccs" in conn_low) or ("type2_combo" in conn_low) or ("combo" in conn_low)
@mask = 0
@if has_ccs:
@@mask |= 1
@if ("type 2" in conn_low) or ("type2" in conn_low) or bool(re.search(r"\bt2\b", conn_low)):
@@mask |= 2
@if ("chademo" in conn_low) or ("gb/t" in conn_low) or ("gbt" in conn_low) or ("dc001" in conn_low):
@@mask |= 4
@is_dc = has_ccs or ((mask & 4) != 0) or (dc_pts > 0) or (max_kw >= 20.0)
@is_2w = bool(TWO_WHEELER_RE.search(f"{operator} {name}"))
@if is_2w and not has_ccs:
@@skipped_2w += 1
@@continue
@if 0 < max_kw < 6.0 and not is_dc:
@@skipped_slow += 1
@@continue
@state = pick(r, "state")
@city = pick(r, "city", "district", "state")
@if state:
@@states.add(state.lower())
@tariff = to_float(pick(r, "pricing", "tariff_inr_kwh", "tariff", "price_inr_kwh", "price", "cost_per_kwh", "tariff_rs"), 0.0) or 0.0
@if tariff > 200 or tariff < 0:
@@tariff = 0.0
@if is_dc:
@@dc_count += 1
@rows.append([round(lat, 4), round(lng, 4), int(round(max_kw)), name[:52], operator[:32], mask, city[:28], round(tariff, 1) if tariff > 0 else 0, dc_pts, ac_pts])
meta = {"generated": datetime.now(timezone.utc).strftime("%Y-%m-%d"), "count": len(rows), "dc": dc_count, "states": len(states), "source": "reclaimchennai/india-ev-charging-dataset (ODbL 1.0)"}
compact_json = json.dumps(rows, ensure_ascii=False, separators=(",", ":"))
meta_json = json.dumps(meta, ensure_ascii=False, separators=(",", ":"))
with open(JS_OUT, "w", encoding="utf-8") as f:
@f.write(f"window.INDIA_EV_META={meta_json};\nwindow.INDIA_STATIONS={compact_json};\n")
with open(JSON_OUT, "w", encoding="utf-8") as f:
@f.write(compact_json)
print(f"CSV total: {total} | Skipped 2W: {skipped_2w} | Skipped slow (<6kW): {skipped_slow} | Kept car stations: {len(rows)} ({dc_count} DC) | States/UTs: {len(states)}")
print(f"Asset sizes: JS={os.path.getsize(JS_OUT)/1024:.1f} KB | JSON={os.path.getsize(JSON_OUT)/1024:.1f} KB")
'''
exec("\n".join(re.sub(r"^\s*(@*)", lambda m: "    " * len(m.group(1)), x) for x in S.splitlines()))
