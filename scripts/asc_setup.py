"""
Sets up VidCat's App Store Connect pricing through the App Store Connect API:
the app becomes free, and VidCat Pro is offered as
  - com.gursoft.vidcat.pro.monthly   auto-renewing, 1 month, $1.99
  - com.gursoft.vidcat.pro.yearly    auto-renewing, 1 year,  $19.99
  - com.gursoft.vidcat.pro.lifetime  non-consumable,         $99.99
Prices in other territories follow Apple's equalized prices for the US price.
Safe to run again: anything that already exists is left as it is.
Needs ASC_KEY_ID, ASC_ISSUER_ID, ASC_KEY_P8 in the environment.
"""
import hashlib
import io
import json
import os
import sys
import time

import jwt
import requests
from PIL import Image, ImageDraw, ImageFont

APP_ID = "6848691739"
API = "https://api.appstoreconnect.apple.com"
GROUP_NAME = "VidCat Pro"

SUBS = [
    dict(productId="com.gursoft.vidcat.pro.yearly", name="VidCat Pro Yearly", period="ONE_YEAR", level=1, usd="19.99",
         en=("VidCat Pro Yearly", "All Pro features, no watermark, billed yearly"),
         tr=("VidCat Pro Yıllık", "Tüm Pro özellikler, filigransız, yıllık ödeme")),
    dict(productId="com.gursoft.vidcat.pro.monthly", name="VidCat Pro Monthly", period="ONE_MONTH", level=2, usd="1.99",
         en=("VidCat Pro Monthly", "All Pro features, no watermark, billed monthly"),
         tr=("VidCat Pro Aylık", "Tüm Pro özellikler, filigransız, aylık ödeme")),
]
LIFETIME = dict(productId="com.gursoft.vidcat.pro.lifetime", name="VidCat Pro Lifetime", usd="99.99",
                en=("VidCat Pro Lifetime", "All Pro features forever, one-time payment"),
                tr=("VidCat Pro Ömür Boyu", "Tüm Pro özellikler, tek seferlik ödeme"))
REVIEW_NOTE = ("VidCat Pro removes the watermark from exported videos and unlocks green screen, 2K/4K and 60 fps export, "
               "highest quality, voice effects, premium filters and reverse playback. Open the app and tap 'Go Pro' "
               "on the home screen, or tap any feature marked with a crown.")

problems = []


def token():
    key = os.environ["ASC_KEY_P8"].replace("\\n", "\n").strip()
    now = int(time.time())
    return jwt.encode({"iss": os.environ["ASC_ISSUER_ID"].strip(), "iat": now, "exp": now + 1100, "aud": "appstoreconnect-v1"},
                      key, algorithm="ES256", headers={"kid": os.environ["ASC_KEY_ID"].strip(), "typ": "JWT"})


session = requests.Session()
_tok = {"value": None, "at": 0}


def call(method, path, body=None, ok=(200, 201, 204), quiet=False):
    if time.time() - _tok["at"] > 900:
        _tok["value"], _tok["at"] = token(), time.time()
    url = path if path.startswith("http") else API + path
    for attempt in range(4):
        r = session.request(method, url, json=body, headers={"Authorization": f"Bearer {_tok['value']}"}, timeout=60)
        if r.status_code == 429 or r.status_code >= 500:
            time.sleep(3 * (attempt + 1))
            continue
        break
    if r.status_code not in ok:
        msg = f"{method} {path} -> HTTP {r.status_code}: {r.text[:600]}"
        if not quiet:
            print("  !", msg)
            problems.append(msg)
        return None
    return r.json() if r.text else {}


def get_all(path):
    out, included = [], []
    while path:
        page = call("GET", path)
        if page is None:
            break
        out += page.get("data", [])
        included += page.get("included", [])
        path = page.get("links", {}).get("next")
    return out, included


def price_eq(a, b):
    return abs(float(a) - float(b)) < 0.001


def screenshot_png():
    """A plain picture of the Pro offer for App Review (1290x2796)."""
    W, H = 1290, 2796
    im = Image.new("RGB", (W, H), (255, 246, 222))
    d = ImageDraw.Draw(im)
    bold = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
    reg = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
    f = lambda path, size: ImageFont.truetype(path, size)
    d.text((W / 2, 330), "VidCat Pro", font=f(bold, 120), fill=(29, 42, 38), anchor="mm")
    d.text((W / 2, 470), "No watermark, no limits.", font=f(reg, 52), fill=(122, 127, 120), anchor="mm")
    d.rounded_rectangle((70, 580, W - 70, 1640), 60, fill="white")
    perks = ["Export without watermark", "Green screen", "2K and 4K, 60 fps export", "Highest quality",
             "Voice effects", "Premium filters", "Play in reverse"]
    for i, p in enumerate(perks):
        y = 680 + i * 140
        d.ellipse((130, y - 45, 220, y + 45), fill=(252, 239, 203))
        d.text((270, y), p, font=f(reg, 50), fill=(29, 42, 38), anchor="lm")
        d.text((W - 150, y), "✓", font=f(bold, 64), fill=(30, 145, 80), anchor="mm")
    plans = [("Yearly", "Save 16%", "$19.99 / year", True), ("Monthly", "Cancel anytime", "$1.99 / month", False),
             ("Lifetime", "Pay once", "$99.99", False)]
    for i, (t, n, pr, sel) in enumerate(plans):
        top = 1720 + i * 250
        d.rounded_rectangle((70, top, W - 70, top + 210), 56, fill="white", outline=(240, 169, 58) if sel else (233, 225, 204), width=9 if sel else 4)
        d.ellipse((130, top + 70, 200, top + 140), outline=(240, 169, 58) if sel else (207, 198, 174), width=7)
        if sel:
            d.ellipse((150, top + 90, 180, top + 120), fill=(240, 169, 58))
        d.text((250, top + 75), t, font=f(bold, 58), fill=(29, 42, 38), anchor="lm")
        d.text((250, top + 145), n, font=f(bold, 40), fill=(30, 145, 80) if sel else (122, 127, 120), anchor="lm")
        d.text((W - 130, top + 105), pr, font=f(bold, 54), fill=(201, 138, 22), anchor="rm")
    d.rounded_rectangle((70, 2520, W - 70, 2680), 80, fill=(244, 190, 80))
    d.text((W / 2, 2600), "Go Pro", font=f(bold, 68), fill=(28, 107, 74), anchor="mm")
    buf = io.BytesIO()
    im.save(buf, "PNG")
    return buf.getvalue()


SHOT = screenshot_png()


def upload_screenshot(kind, rel_name, rel_type, owner_id):
    body = {"data": {"type": kind, "attributes": {"fileName": "vidcat-pro.png", "fileSize": len(SHOT)},
                     "relationships": {rel_name: {"data": {"type": rel_type, "id": owner_id}}}}}
    res = call("POST", f"/v1/{kind}", body)
    if not res:
        return
    shot = res["data"]
    for op in shot["attributes"].get("uploadOperations") or []:
        chunk = SHOT[op["offset"]: op["offset"] + op["length"]]
        headers = {h["name"]: h["value"] for h in op.get("requestHeaders") or []}
        r = requests.request(op["method"], op["url"], data=chunk, headers=headers, timeout=120)
        if r.status_code >= 300:
            problems.append(f"screenshot upload part -> HTTP {r.status_code}")
    call("PATCH", f"/v1/{kind}/{shot['id']}", {"data": {"type": kind, "id": shot["id"], "attributes": {
        "uploaded": True, "sourceFileChecksum": hashlib.md5(SHOT).hexdigest()}}})
    print("  review screenshot uploaded")


territories = [t["id"] for t in get_all("/v1/territories?limit=200")[0]]
print(f"{len(territories)} territories")

# 1. The app itself becomes free.
print("App price -> free")
points, _ = get_all(f"/v1/apps/{APP_ID}/appPricePoints?filter[territory]=USA&limit=200")
free = next((p for p in points if price_eq(p["attributes"]["customerPrice"], "0")), None)
if free:
    call("POST", "/v1/appPriceSchedules", {
        "data": {"type": "appPriceSchedules", "relationships": {
            "app": {"data": {"type": "apps", "id": APP_ID}},
            "baseTerritory": {"data": {"type": "territories", "id": "USA"}},
            "manualPrices": {"data": [{"type": "appPrices", "id": "${free}"}]}}},
        "included": [{"type": "appPrices", "id": "${free}", "attributes": {"startDate": None},
                      "relationships": {"appPricePoint": {"data": {"type": "appPricePoints", "id": free["id"]}}}}]})
    print("  done")
else:
    problems.append("free app price point not found")

# 2. Subscription group and its two subscriptions.
groups, _ = get_all(f"/v1/apps/{APP_ID}/subscriptionGroups?limit=50")
group = next((g for g in groups if g["attributes"]["referenceName"] == GROUP_NAME), None)
if not group:
    group = call("POST", "/v1/subscriptionGroups", {"data": {"type": "subscriptionGroups", "attributes": {"referenceName": GROUP_NAME},
                                                             "relationships": {"app": {"data": {"type": "apps", "id": APP_ID}}}}})["data"]
    print("Created subscription group")
gid = group["id"]
have = {l["attributes"]["locale"] for l in get_all(f"/v1/subscriptionGroups/{gid}/subscriptionGroupLocalizations")[0]}
for loc in ("en-US", "tr"):
    if loc not in have:
        call("POST", "/v1/subscriptionGroupLocalizations", {"data": {"type": "subscriptionGroupLocalizations",
             "attributes": {"name": "VidCat Pro", "locale": loc},
             "relationships": {"subscriptionGroup": {"data": {"type": "subscriptionGroups", "id": gid}}}}})

existing = {s["attributes"]["productId"]: s for s in get_all(f"/v1/subscriptionGroups/{gid}/subscriptions?limit=50")[0]}
for spec in SUBS:
    print(f"Subscription {spec['productId']}")
    sub = existing.get(spec["productId"])
    if not sub:
        res = call("POST", "/v1/subscriptions", {"data": {"type": "subscriptions", "attributes": {
            "name": spec["name"], "productId": spec["productId"], "subscriptionPeriod": spec["period"],
            "familySharable": False, "reviewNote": REVIEW_NOTE, "groupLevel": spec["level"]},
            "relationships": {"group": {"data": {"type": "subscriptionGroups", "id": gid}}}}})
        if not res:
            continue
        sub = res["data"]
        print("  created")
    sid = sub["id"]

    have = {l["attributes"]["locale"] for l in get_all(f"/v1/subscriptions/{sid}/subscriptionLocalizations")[0]}
    for loc, (name, desc) in (("en-US", spec["en"]), ("tr", spec["tr"])):
        if loc not in have:
            call("POST", "/v1/subscriptionLocalizations", {"data": {"type": "subscriptionLocalizations",
                 "attributes": {"name": name, "locale": loc, "description": desc},
                 "relationships": {"subscription": {"data": {"type": "subscriptions", "id": sid}}}}})

    if not call("GET", f"/v1/subscriptions/{sid}/subscriptionAvailability", quiet=True):
        call("POST", "/v1/subscriptionAvailabilities", {"data": {"type": "subscriptionAvailabilities",
             "attributes": {"availableInNewTerritories": True},
             "relationships": {"subscription": {"data": {"type": "subscriptions", "id": sid}},
                               "availableTerritories": {"data": [{"type": "territories", "id": t} for t in territories]}}}})
        print("  available in all territories")

    prices = call("GET", f"/v1/subscriptions/{sid}/prices?limit=1")
    if prices is not None and not prices.get("data"):
        pts, _ = get_all(f"/v1/subscriptions/{sid}/pricePoints?filter[territory]=USA&limit=200")
        us = next((p for p in pts if price_eq(p["attributes"]["customerPrice"], spec["usd"])), None)
        if not us:
            problems.append(f"{spec['productId']}: no ${spec['usd']} price point")
            continue
        targets = [("USA", us["id"])]
        eq, _ = get_all(f"/v1/subscriptionPricePoints/{us['id']}/equalizations?include=territory&limit=200")
        for p in eq:
            terr = p.get("relationships", {}).get("territory", {}).get("data", {}).get("id")
            if terr and terr != "USA":
                targets.append((terr, p["id"]))
        n = 0
        for terr, pp in targets:
            if call("POST", "/v1/subscriptionPrices", {"data": {"type": "subscriptionPrices",
                    "attributes": {"preserveCurrentPrice": False},
                    "relationships": {"subscription": {"data": {"type": "subscriptions", "id": sid}},
                                      "subscriptionPricePoint": {"data": {"type": "subscriptionPricePoints", "id": pp}},
                                      "territory": {"data": {"type": "territories", "id": terr}}}}}):
                n += 1
        print(f"  prices set in {n} territories (US ${spec['usd']})")

    shot = call("GET", f"/v1/subscriptions/{sid}/appStoreReviewScreenshot", quiet=True)
    if not shot or not shot.get("data"):
        upload_screenshot("subscriptionAppStoreReviewScreenshots", "subscription", "subscriptions", sid)

# 3. Lifetime, a one-time purchase.
print(f"In-app purchase {LIFETIME['productId']}")
iaps, _ = get_all(f"/v1/apps/{APP_ID}/inAppPurchasesV2?filter[productId]={LIFETIME['productId']}&limit=10")
iap = iaps[0] if iaps else None
if not iap:
    res = call("POST", "/v2/inAppPurchases", {"data": {"type": "inAppPurchases", "attributes": {
        "name": LIFETIME["name"], "productId": LIFETIME["productId"], "inAppPurchaseType": "NON_CONSUMABLE",
        "reviewNote": REVIEW_NOTE, "familySharable": False},
        "relationships": {"app": {"data": {"type": "apps", "id": APP_ID}}}}})
    iap = res["data"] if res else None
    if iap:
        print("  created")
if iap:
    iid = iap["id"]
    have = {l["attributes"]["locale"] for l in get_all(f"/v2/inAppPurchases/{iid}/inAppPurchaseLocalizations")[0]}
    for loc, (name, desc) in (("en-US", LIFETIME["en"]), ("tr", LIFETIME["tr"])):
        if loc not in have:
            call("POST", "/v1/inAppPurchaseLocalizations", {"data": {"type": "inAppPurchaseLocalizations",
                 "attributes": {"name": name, "locale": loc, "description": desc},
                 "relationships": {"inAppPurchaseV2": {"data": {"type": "inAppPurchases", "id": iid}}}}})

    if not call("GET", f"/v2/inAppPurchases/{iid}/inAppPurchaseAvailability", quiet=True):
        call("POST", "/v1/inAppPurchaseAvailabilities", {"data": {"type": "inAppPurchaseAvailabilities",
             "attributes": {"availableInNewTerritories": True},
             "relationships": {"inAppPurchase": {"data": {"type": "inAppPurchases", "id": iid}},
                               "availableTerritories": {"data": [{"type": "territories", "id": t} for t in territories]}}}})
        print("  available in all territories")

    schedule = call("GET", f"/v2/inAppPurchases/{iid}/iapPriceSchedule", quiet=True)
    manual = call("GET", f"/v1/inAppPurchasePriceSchedules/{schedule['data']['id']}/manualPrices?limit=1", quiet=True) if schedule and schedule.get("data") else None
    if not manual or not manual.get("data"):
        pts, _ = get_all(f"/v2/inAppPurchases/{iid}/pricePoints?filter[territory]=USA&limit=200")
        us = next((p for p in pts if price_eq(p["attributes"]["customerPrice"], LIFETIME["usd"])), None)
        if us:
            call("POST", "/v1/inAppPurchasePriceSchedules", {
                "data": {"type": "inAppPurchasePriceSchedules", "relationships": {
                    "inAppPurchase": {"data": {"type": "inAppPurchases", "id": iid}},
                    "baseTerritory": {"data": {"type": "territories", "id": "USA"}},
                    "manualPrices": {"data": [{"type": "inAppPurchasePrices", "id": "${p1}"}]}}},
                "included": [{"type": "inAppPurchasePrices", "id": "${p1}", "attributes": {"startDate": None},
                              "relationships": {"inAppPurchaseV2": {"data": {"type": "inAppPurchases", "id": iid}},
                                                "inAppPurchasePricePoint": {"data": {"type": "inAppPurchasePricePoints", "id": us["id"]}}}}]})
            print(f"  price ${LIFETIME['usd']}")
        else:
            problems.append(f"lifetime: no ${LIFETIME['usd']} price point")

    shot = call("GET", f"/v2/inAppPurchases/{iid}/appStoreReviewScreenshot", quiet=True)
    if not shot or not shot.get("data"):
        upload_screenshot("inAppPurchaseAppStoreReviewScreenshots", "inAppPurchaseV2", "inAppPurchases", iid)

print()
if problems:
    print(f"{len(problems)} problem(s):")
    for p in problems:
        print(" -", p)
    sys.exit(1)
print("All set.")
