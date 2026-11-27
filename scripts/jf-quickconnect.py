#!/usr/bin/env python3
"""Dev helper: sign this machine into Jellyfin via Quick Connect (no password).

  jf-quickconnect.py start   -> prints a code to approve in Jellyfin
  jf-quickconnect.py finish  -> exits 0 and saves .dev/jellyfin-session.json once approved
"""
import json, os, sys, urllib.request

SERVER = os.environ.get("JF_SERVER")
if not SERVER:
    sys.exit("set JF_SERVER to your Jellyfin server, e.g. JF_SERVER=http://192.0.2.10:8096")
DEV = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".dev")
AUTH = 'MediaBrowser Client="Shieldfin Dev", Device="dev-machine", DeviceId="shieldfin-dev", Version="0.1.0"'

def call(method, path, body=None):
    req = urllib.request.Request(SERVER + path, method=method,
        data=json.dumps(body).encode() if body is not None else None,
        headers={"Authorization": AUTH, "Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=10) as r:
        return json.loads(r.read() or "null")

def save(name, obj):
    path = os.path.join(DEV, name)
    with open(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as f:
        json.dump(obj, f, indent=2)

if sys.argv[1:] == ["start"]:
    r = call("POST", "/QuickConnect/Initiate")
    save("quickconnect.json", {"Secret": r["Secret"]})
    print(r["Code"])
elif sys.argv[1:] == ["finish"]:
    secret = json.load(open(os.path.join(DEV, "quickconnect.json")))["Secret"]
    if not call("GET", "/QuickConnect/Connect?secret=" + secret).get("Authenticated"):
        sys.exit(1)
    r = call("POST", "/Users/AuthenticateWithQuickConnect", {"Secret": secret})
    save("jellyfin-session.json", {"server": SERVER, "token": r["AccessToken"],
                                   "userId": r["User"]["Id"], "userName": r["User"]["Name"]})
    print("signed in as", r["User"]["Name"])
else:
    sys.exit(__doc__)
