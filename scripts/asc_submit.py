"""
Prepares VidCat 1.0 for App Review through the App Store Connect API and, with SUBMIT=1, sends it.
Check mode (default) attaches the newest processed build, fills in the declarations that have only
one true answer for VidCat (no objectionable content, no third-party content), and lists anything
still missing. Submit mode also queues the Pro purchases with the version and submits it.
"""
import os
import sys
import time

sys.path.insert(0, os.path.dirname(__file__))
import asc_api as api  # noqa: E402

APP = "6848691739"
BUILD = os.environ.get("BUILD_NUMBER", "29")
SUBMIT = os.environ.get("SUBMIT") == "1"
call, get_all = api.call, api.get_all
missing = []

# Version
versions = call("GET", f"/v1/apps/{APP}/appStoreVersions?filter[platform]=IOS&limit=10")["data"]
for v in versions:
    print("version", v["attributes"]["versionString"], v["attributes"].get("appVersionState") or v["attributes"].get("appStoreState"))
ver = next((v for v in versions if (v["attributes"].get("appVersionState") or v["attributes"].get("appStoreState"))
            in ("PREPARE_FOR_SUBMISSION", "DEVELOPER_REJECTED", "REJECTED", "METADATA_REJECTED", "INVALID_BINARY")), None)
if not ver:
    print("No editable version; nothing to do.")
    sys.exit(0)
vid = ver["id"]

# Build
for _ in range(20):
    builds = call("GET", f"/v1/builds?filter[app]={APP}&filter[version]={BUILD}&filter[preReleaseVersion.platform]=IOS")["data"]
    if builds and builds[0]["attributes"]["processingState"] == "VALID":
        break
    print("waiting for build", BUILD, builds[0]["attributes"]["processingState"] if builds else "not found")
    time.sleep(30)
if builds and builds[0]["attributes"]["processingState"] == "VALID":
    b = builds[0]
    if b["attributes"].get("usesNonExemptEncryption") is None:
        call("PATCH", f"/v1/builds/{b['id']}", {"data": {"type": "builds", "id": b["id"], "attributes": {"usesNonExemptEncryption": False}}})
    call("PATCH", f"/v1/appStoreVersions/{vid}/relationships/build", {"data": {"type": "builds", "id": b["id"]}})
    print("build", BUILD, "attached")
else:
    missing.append(f"build {BUILD} not processed yet")

# App info: category, age rating, privacy policy URL
infos = call("GET", f"/v1/apps/{APP}/appInfos")["data"]
info = next((i for i in infos if i["attributes"].get("appStoreState") != "READY_FOR_SALE" and i["attributes"].get("state") != "READY_FOR_DISTRIBUTION"), infos[0])
aid = info["id"]
cat = call("GET", f"/v1/appInfos/{aid}/primaryCategory", quiet=True)
if not cat or not cat.get("data"):
    call("PATCH", f"/v1/appInfos/{aid}", {"data": {"type": "appInfos", "id": aid, "relationships": {
        "primaryCategory": {"data": {"type": "appCategories", "id": "PHOTO_AND_VIDEO"}}}}})
    print("category set: Photo & Video")
else:
    print("category", cat["data"]["id"])

ENUMS = {"alcoholTobaccoOrDrugUseOrReferences", "contests", "gamblingSimulated", "gunsOrOtherWeapons", "horrorOrFearThemes",
         "matureOrSuggestiveThemes", "medicalOrTreatmentInformation", "profanityOrCrudeHumor", "sexualContentGraphicAndNudity",
         "sexualContentOrNudity", "violenceCartoonOrFantasy", "violenceRealistic", "violenceRealisticProlongedGraphicOrSadistic"}
BOOLS = {"gambling", "unrestrictedWebAccess", "lootBox", "messagingAndChat", "parentalControls", "ageAssurance",
         "userGeneratedContent", "advertising", "healthOrWellnessTopics", "seventeenPlus",
         "socialMedia", "datingAndRelationships", "sharedLocation"}
age = call("GET", f"/v1/appInfos/{aid}/ageRatingDeclaration", quiet=True)
if age and age.get("data"):
    a = age["data"]
    fill = {}
    for k, val in a["attributes"].items():
        if val is None and k in ENUMS:
            fill[k] = "NONE"
        elif val is None and k in BOOLS:
            fill[k] = False
    unknown = [k for k, val in a["attributes"].items() if val is None and k not in ENUMS and k not in BOOLS]
    if fill:
        if call("PATCH", f"/v1/ageRatingDeclarations/{a['id']}", {"data": {"type": "ageRatingDeclarations", "id": a["id"], "attributes": fill}}):
            print("age rating answered:", ", ".join(sorted(fill)))
    print("age rating fields left empty (optional):", unknown)

locs = get_all(f"/v1/appInfos/{aid}/appInfoLocalizations")[0]
for l in locs:
    at = l["attributes"]
    print("app info", at["locale"], "name:", at.get("name"), "privacy:", at.get("privacyPolicyUrl"))
    if not at.get("privacyPolicyUrl"):
        call("PATCH", f"/v1/appInfoLocalizations/{l['id']}", {"data": {"type": "appInfoLocalizations", "id": l["id"],
             "attributes": {"privacyPolicyUrl": "https://www.gursoft.com"}}})
        print("  privacy policy URL set")

# Content rights
app = call("GET", f"/v1/apps/{APP}")["data"]
if not app["attributes"].get("contentRightsDeclaration"):
    call("PATCH", f"/v1/apps/{APP}", {"data": {"type": "apps", "id": APP, "attributes": {"contentRightsDeclaration": "DOES_NOT_USE_THIRD_PARTY_CONTENT"}}})
    print("content rights: no third-party content")

# Availability
avail = call("GET", f"/v1/apps/{APP}/appAvailabilityV2", quiet=True)
print("availability:", "set" if avail and avail.get("data") else "NOT SET")
if not (avail and avail.get("data")):
    terr = [t["id"] for t in get_all("/v1/territories?limit=200")[0]]
    res = call("POST", "/v2/appAvailabilities", {
        "data": {"type": "appAvailabilities", "attributes": {"availableInNewTerritories": True},
                 "relationships": {"app": {"data": {"type": "apps", "id": APP}},
                                   "territoryAvailabilities": {"data": [{"type": "territoryAvailabilities", "id": f"${{{t}}}"} for t in terr]}}},
        "included": [{"type": "territoryAvailabilities", "id": f"${{{t}}}", "attributes": {"available": True},
                      "relationships": {"territory": {"data": {"type": "territories", "id": t}}}} for t in terr]})
    if res:
        print(f"available in all {len(terr)} countries")
    else:
        missing.append("app availability (countries) not set")

# Version metadata and screenshots
for l in get_all(f"/v1/appStoreVersions/{vid}/appStoreVersionLocalizations")[0]:
    at = l["attributes"]
    sets = get_all(f"/v1/appStoreVersionLocalizations/{l['id']}/appScreenshotSets?include=appScreenshots")[0]
    print("version", at["locale"], "description:", bool(at.get("description")), "keywords:", bool(at.get("keywords")),
          "support:", at.get("supportUrl"), "screenshot sets:", [s["attributes"]["screenshotDisplayType"] for s in sets])
    if not at.get("description"):
        missing.append(f"{at['locale']} description")
    if not at.get("supportUrl"):
        missing.append(f"{at['locale']} support URL")

# Review contact
rd = call("GET", f"/v1/appStoreVersions/{vid}/appStoreReviewDetail", quiet=True)
rda = (rd or {}).get("data") or {}
attrs = rda.get("attributes", {}) if rda else {}
print("review contact:", {k: bool(attrs.get(k)) for k in ("contactFirstName", "contactLastName", "contactPhone", "contactEmail")})
want = {"contactFirstName": "Hüseyin", "contactLastName": "GÜRBUNAR", "contactEmail": "info@gursoft.com",
        "demoAccountRequired": False,
        "notes": "VidCat is a video editor. No account is needed. Pro (subscriptions and a lifetime purchase) removes the "
                 "export watermark and unlocks the features marked with a crown; open it from 'Go Pro' on the home screen."}
phone = os.environ.get("REVIEW_PHONE", "").strip()
if phone:
    want["contactPhone"] = phone
fill = {k: v for k, v in want.items() if not attrs.get(k)}
if rda:
    if fill:
        call("PATCH", f"/v1/appStoreReviewDetails/{rda['id']}", {"data": {"type": "appStoreReviewDetails", "id": rda["id"], "attributes": fill}})
else:
    call("POST", "/v1/appStoreReviewDetails", {"data": {"type": "appStoreReviewDetails", "attributes": want,
         "relationships": {"appStoreVersion": {"data": {"type": "appStoreVersions", "id": vid}}}}})
if not attrs.get("contactPhone") and not phone:
    missing.append("review contact phone number")

# Purchases
subs = []
for g in get_all(f"/v1/apps/{APP}/subscriptionGroups")[0]:
    subs += get_all(f"/v1/subscriptionGroups/{g['id']}/subscriptions")[0]
iaps = get_all(f"/v1/apps/{APP}/inAppPurchasesV2")[0]
for s in subs:
    print("subscription", s["attributes"]["productId"], s["attributes"]["state"])
for i in iaps:
    print("in-app purchase", i["attributes"]["productId"], i["attributes"]["state"])

print()
if missing:
    print("Still missing:")
    for m in missing:
        print(" -", m)
if api.problems:
    print("API problems:")
    for p in api.problems:
        print(" -", p)
if not SUBMIT:
    print("Check mode: nothing submitted.")
    sys.exit(0)
if missing:
    print("Not submitting while something is missing.")
    sys.exit(1)

# Queue the purchases with this version, then submit.
for s in subs:
    if s["attributes"]["state"] == "READY_TO_SUBMIT":
        call("POST", "/v1/subscriptionSubmissions", {"data": {"type": "subscriptionSubmissions",
             "relationships": {"subscription": {"data": {"type": "subscriptions", "id": s["id"]}}}}})
for i in iaps:
    if i["attributes"]["state"] == "READY_TO_SUBMIT":
        call("POST", "/v1/inAppPurchaseSubmissions", {"data": {"type": "inAppPurchaseSubmissions",
             "relationships": {"inAppPurchaseV2": {"data": {"type": "inAppPurchases", "id": i["id"]}}}}})

open_subs = call("GET", f"/v1/reviewSubmissions?filter[app]={APP}&filter[platform]=IOS&filter[state]=READY_FOR_REVIEW,UNRESOLVED_ISSUES")["data"]
if open_subs:
    rs = open_subs[0]
else:
    rs = call("POST", "/v1/reviewSubmissions", {"data": {"type": "reviewSubmissions", "attributes": {"platform": "IOS"},
              "relationships": {"app": {"data": {"type": "apps", "id": APP}}}}})["data"]
items = call("GET", f"/v1/reviewSubmissions/{rs['id']}/items")["data"]
if not items:
    call("POST", "/v1/reviewSubmissionItems", {"data": {"type": "reviewSubmissionItems", "relationships": {
        "reviewSubmission": {"data": {"type": "reviewSubmissions", "id": rs["id"]}},
        "appStoreVersion": {"data": {"type": "appStoreVersions", "id": vid}}}}})
res = call("PATCH", f"/v1/reviewSubmissions/{rs['id']}", {"data": {"type": "reviewSubmissions", "id": rs["id"], "attributes": {"submitted": True}}})
if res:
    print("SUBMITTED for review:", res["data"]["attributes"].get("state"))
if api.problems:
    print("API problems:")
    for p in api.problems:
        print(" -", p)
    sys.exit(1)
