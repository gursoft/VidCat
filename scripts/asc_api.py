"""App Store Connect API helpers shared by the scripts here."""
import os
import time

import jwt
import requests

API = "https://api.appstoreconnect.apple.com"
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


