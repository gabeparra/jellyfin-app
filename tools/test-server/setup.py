import json, sys, time, urllib.error, urllib.request, urllib.parse
BASE = "http://127.0.0.1:8097"
MEDIA = sys.argv[1] + "/media"
STATE = sys.argv[2] if len(sys.argv) > 2 else sys.argv[1]
AUTH = 'MediaBrowser Client="Shieldfin Test", Device="dev-machine", DeviceId="shieldfin-test-setup", Version="0.1"'
def call(method, path, body=None, token=None):
    h = {"Content-Type": "application/json", "Authorization": AUTH + (f', Token="{token}"' if token else "")}
    for attempt in range(30):
        req = urllib.request.Request(BASE + path, method=method, data=json.dumps(body).encode() if body is not None else None, headers=h)
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                raw = r.read()
                return json.loads(raw) if raw else None
        except urllib.error.HTTPError as e:
            # Jellyfin answers 503 for a few seconds while it finishes starting up.
            if e.code != 503 or attempt == 29: raise
            time.sleep(2)
for _ in range(60):
    try:
        info = call("GET", "/System/Info/Public")
        if isinstance(info, dict): break
    except Exception:
        pass
    time.sleep(2)
print("server:", info.get("Version"), "wizard done:", info.get("StartupWizardCompleted"))
if not info.get("StartupWizardCompleted"):
    call("POST", "/Startup/Configuration", {"UICulture": "en-US", "MetadataCountryCode": "US", "PreferredMetadataLanguage": "en"})
    call("GET", "/Startup/User")
    call("POST", "/Startup/User", {"Name": "tester", "Password": "test"})
    call("POST", "/Startup/RemoteAccess", {"EnableRemoteAccess": False, "EnableAutomaticPortMapping": False})
    call("POST", "/Startup/Complete")
auth = call("POST", "/Users/AuthenticateByName", {"Username": "tester", "Pw": "test"})
token = auth["AccessToken"]
existing = [v["Name"] for v in call("GET", "/Library/VirtualFolders", token=token)]
added = False
for name, ctype, path in [("Movies", "movies", MEDIA + "/movies"), ("Shows", "tvshows", MEDIA + "/shows")]:
    if name in existing: continue
    q = urllib.parse.urlencode({"name": name, "collectionType": ctype, "refreshLibrary": "true"})
    call("POST", f"/Library/VirtualFolders?{q}", {"LibraryOptions": {
        "PathInfos": [{"Path": path}],
        "EnableTrickplayImageExtraction": True,
        "ExtractTrickplayImagesDuringLibraryScan": True,
        "EnableChapterImageExtraction": False,
        "EnableInternetProviders": False,
    }}, token=token)
    print("added library", name)
    added = True
# Live TV: the fake IPTV provider's channels and its XMLTV guide (iptv.py).
lt = call("GET", "/System/Configuration/livetv", token=token)
if not any("127.0.0.1:8098" in (h.get("Url") or "") for h in lt.get("TunerHosts", [])):
    call("POST", "/LiveTv/TunerHosts", {"Type": "m3u", "Url": "http://127.0.0.1:8098/channels.m3u",
         "FriendlyName": "Test IPTV", "ImportFavoritesOnly": False, "AllowHWTranscoding": False,
         "AllowStreamSharing": True, "EnableStreamLooping": False, "TunerCount": 0}, token=token)
    call("POST", "/LiveTv/ListingProviders?validateListings=false&validateLogin=false",
         {"Type": "xmltv", "Path": "http://127.0.0.1:8098/guide.xml", "EnableAllTuners": True}, token=token)
    print("added live TV tuner and guide")
    guide_task = next(t for t in call("GET", "/ScheduledTasks", token=token) if t.get("Key") == "RefreshGuide")
    call("POST", f"/ScheduledTasks/Running/{guide_task['Id']}", token=token)
    print("guide refresh started")
if added:
    # 12.x doesn't scan a library just because it was added with refreshLibrary=true.
    call("POST", "/Library/Refresh", token=token)
    print("library scan started")
json.dump({"server": BASE, "token": token, "userId": auth["User"]["Id"]}, open(STATE + "/session.json", "w"))
print("token saved")
