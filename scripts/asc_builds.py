"""Lists VidCat's newest builds and their processing state in App Store Connect."""
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))
import asc_api as api  # noqa: E402

res = api.call("GET", "/v1/builds?filter[app]=6848691739&sort=-uploadedDate&limit=6")
for b in (res or {}).get("data", []):
    a = b["attributes"]
    print(a["version"], a["processingState"], a.get("uploadedDate"), "expired" if a.get("expired") else "")
