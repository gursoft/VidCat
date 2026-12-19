"""Shows VidCat's newest builds, the review submission and the state of each item in it."""
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))
import asc_api as api  # noqa: E402

APP = "6848691739"
res = api.call("GET", f"/v1/builds?filter[app]={APP}&sort=-uploadedDate&limit=4")
for b in (res or {}).get("data", []):
    a = b["attributes"]
    print("build", a["version"], a["processingState"])
for v in (api.call("GET", f"/v1/apps/{APP}/appStoreVersions?limit=3") or {}).get("data", []):
    print("version", v["attributes"]["versionString"], v["attributes"].get("appVersionState"), v["attributes"].get("appStoreState"))
subs = api.call("GET", f"/v1/reviewSubmissions?filter[app]={APP}&limit=5") or {}
for s in subs.get("data", []):
    print("submission", s["id"], s["attributes"].get("state"), s["attributes"].get("submittedDate"))
    items = api.call("GET", f"/v1/reviewSubmissions/{s['id']}/items?include=appStoreVersion,subscription,subscriptionGroup,inAppPurchaseV2") or {}
    for it in items.get("data", []):
        rel = {k: v["data"]["id"] for k, v in it.get("relationships", {}).items() if isinstance(v, dict) and v.get("data")}
        print("  item", it["attributes"].get("state"), rel)
for g in (api.call("GET", f"/v1/apps/{APP}/subscriptionGroups") or {}).get("data", []):
    for s in (api.call("GET", f"/v1/subscriptionGroups/{g['id']}/subscriptions") or {}).get("data", []):
        print("subscription", s["attributes"]["productId"], s["attributes"]["state"])
for i in (api.call("GET", f"/v1/apps/{APP}/inAppPurchasesV2") or {}).get("data", []):
    print("iap", i["attributes"]["productId"], i["attributes"]["state"])
