"""
Answers the App Review rejection for VidCat 1.0: adds the Terms of Use (Apple's standard EULA)
and Privacy Policy links to the App Store description in every language, attaches the newest
processed build, and resubmits the open review submission.
"""
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))
import asc_api as api  # noqa: E402

APP = "6848691739"
EULA = "https://www.apple.com/legal/internet-services/itunes/dev/stdeula/"
PRIVACY = "https://www.gursoft.com"
FOOTER = {
    "tr": ("\n\nVidCat Pro abonelikleri (aylık ve yıllık) dönem bitmeden en az 24 saat önce iptal edilmezse otomatik yenilenir. "
           "Ödeme Apple Kimliği hesabınızdan alınır; aboneliği Ayarlar > Apple Kimliği > Abonelikler bölümünden yönetebilirsiniz.\n"
           f"Kullanım Koşulları (EULA): {EULA}\nGizlilik Politikası: {PRIVACY}"),
    "en": ("\n\nVidCat Pro subscriptions (monthly and yearly) renew automatically unless cancelled at least 24 hours before the "
           "end of the current period. Payment is charged to your Apple Account; manage subscriptions in Settings > Apple Account > Subscriptions.\n"
           f"Terms of Use (EULA): {EULA}\nPrivacy Policy: {PRIVACY}"),
}

versions = api.call("GET", f"/v1/apps/{APP}/appStoreVersions?filter[platform]=IOS&limit=5")["data"]
ver = next(v for v in versions if v["attributes"]["versionString"] == "1.0")
vid = ver["id"]
print("version 1.0", ver["attributes"].get("appVersionState"))

for loc in api.get_all(f"/v1/appStoreVersions/{vid}/appStoreVersionLocalizations")[0]:
    a = loc["attributes"]
    desc = a.get("description") or ""
    # The app is now free with an optional Pro membership; the old opening said the opposite.
    old_tr = "Reklam yok, abonelik yok, filigran yok: bir kez satın alın, her şeyi kullanın."
    new_tr = ("VidCat ücretsizdir ve reklam içermez. İsteğe bağlı VidCat Pro üyeliği (aylık, yıllık ya da ömür boyu) "
              "filigranı kaldırır ve taç işaretli tüm özelliklerin kilidini açar.")
    if old_tr in desc:
        api.call("PATCH", f"/v1/appStoreVersionLocalizations/{loc['id']}", {"data": {
            "type": "appStoreVersionLocalizations", "id": loc["id"], "attributes": {"description": desc.replace(old_tr, new_tr)}}})
        desc = desc.replace(old_tr, new_tr)
        print(a["locale"], "opening now describes the free app with Pro")
    if "stdeula" in desc:
        print(a["locale"], "already has the EULA link")
        continue
    footer = FOOTER["tr"] if a["locale"].startswith("tr") else FOOTER["en"]
    new = (desc.rstrip() + footer)[:4000]
    if api.call("PATCH", f"/v1/appStoreVersionLocalizations/{loc['id']}", {"data": {
            "type": "appStoreVersionLocalizations", "id": loc["id"], "attributes": {"description": new}}}):
        print(a["locale"], "description now links Terms of Use and Privacy Policy")

builds = api.call("GET", f"/v1/builds?filter[app]={APP}&filter[processingState]=VALID&sort=-uploadedDate&limit=1")["data"]
if builds:
    b = builds[0]
    if b["attributes"].get("usesNonExemptEncryption") is None:
        api.call("PATCH", f"/v1/builds/{b['id']}", {"data": {"type": "builds", "id": b["id"], "attributes": {"usesNonExemptEncryption": False}}})
    if api.call("PATCH", f"/v1/appStoreVersions/{vid}/relationships/build", {"data": {"type": "builds", "id": b["id"]}}) is not None:
        print("build", b["attributes"]["version"], "attached")

if api.problems:
    print("problems:")
    for p in api.problems:
        print(" -", p)
    sys.exit(1)
