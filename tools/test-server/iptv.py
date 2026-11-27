"""A fake IPTV provider for the test server's Live TV, shaped like the home
server's real sources: MPEG-TS channels (like ErsatzTV), a live HLS channel
(like Tubi and most FIFA streams), and an XMLTV guide that only covers some
channels (the internet lists have no guide data).

Streams loop short clips made by make-livetv.sh and are paced in real time, so
Jellyfin and the player see a never-ending live stream.

Usage: python3 -I iptv.py <test-server dir>     (listens on 127.0.0.1:8098)
The TV emulator reaches it through `adb reverse tcp:8098 tcp:8098`.
"""
import datetime as dt
import os
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ROOT = os.path.join(sys.argv[1], "livetv")
PORT = 8098
BASE = f"http://127.0.0.1:{PORT}"
SEG = 4.0  # seconds per HLS segment

# id, number, name, kind, file, has guide
CHANNELS = [
    ("harbor-news", "2", "Harbor News", "ts", "news.ts", True),
    ("glacier-sports", "3", "Glacier Sports", "hls", "sports", True),
    ("neon-247", "4", "Neon Harbor 24/7", "ts", "neon51.ts", True),
    ("lantern-classics", "5", "Lantern Classics", "ts", "classics.ts", False),
]

SHOWS = {
    "harbor-news": [("Harbor News at Noon", "News", "Headlines from the waterfront."),
                    ("Weather Watch", "News", "The week ahead, coast by coast.")],
    "glacier-sports": [("Copa Glacier: Final", "Sports", "Live from the ice stadium."),
                       ("Highlights Tonight", "Sports", "Every goal from the weekend.")],
    "neon-247": [("Neon Harbor", "Movie", "A harbor pilot discovers the city's lights are signalling."),
                 ("Neon Harbor: Behind the Lights", "Documentary", "How the signal scenes were made.")],
}


def m3u():
    lines = [f'#EXTM3U url-tvg="{BASE}/guide.xml"']
    for cid, num, name, kind, f, _ in CHANNELS:
        url = f"{BASE}/hls/{cid}/live.m3u8" if kind == "hls" else f"{BASE}/ts/{cid}.ts"
        lines.append(f'#EXTINF:-1 tvg-id="{cid}" tvg-chno="{num}" tvg-name="{name}" '
                     f'tvg-logo="{BASE}/logo/{cid}.png" group-title="Test",{name}')
        lines.append(url)
    return "\n".join(lines) + "\n"


def guide():
    # Half-hour programmes from 6 hours ago to 24 hours ahead, alternating titles.
    now = dt.datetime.now(dt.timezone.utc).replace(second=0, microsecond=0)
    start = now.replace(minute=0 if now.minute < 30 else 30) - dt.timedelta(hours=6)
    fmt = lambda t: t.strftime("%Y%m%d%H%M%S +0000")
    out = ['<?xml version="1.0" encoding="UTF-8"?>', '<tv generator-info-name="shieldfin-test">']
    for cid, num, name, *_ in CHANNELS:
        out.append(f'<channel id="{cid}"><display-name>{name}</display-name>'
                   f'<display-name>{num}</display-name><icon src="{BASE}/logo/{cid}.png"/></channel>')
    for cid, _, _, _, _, has_guide in CHANNELS:
        if not has_guide:
            continue
        shows = SHOWS[cid]
        for i in range(60):
            a = start + dt.timedelta(minutes=30 * i)
            b = a + dt.timedelta(minutes=30)
            title, cat, desc = shows[i % len(shows)]
            out.append(f'<programme start="{fmt(a)}" stop="{fmt(b)}" channel="{cid}">'
                       f'<title>{title}</title><desc>{desc}</desc><category>{cat}</category></programme>')
    out.append("</tv>")
    return "\n".join(out) + "\n"


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def send(self, body, ctype):
        data = body.encode() if isinstance(body, str) else body
        self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        p = self.path.split("?")[0]
        try:
            if p == "/channels.m3u":
                return self.send(m3u(), "audio/x-mpegurl")
            if p == "/guide.xml":
                return self.send(guide(), "application/xml")
            if p.startswith("/logo/"):
                return self.send(open(os.path.join(ROOT, "logos", os.path.basename(p)), "rb").read(), "image/png")
            if p.startswith("/ts/"):
                cid = os.path.basename(p)[:-3]
                f = next(c[4] for c in CHANNELS if c[0] == cid)
                return self.stream_ts(os.path.join(ROOT, f))
            if p.startswith("/hls/"):
                _, _, cid, name = p.split("/", 3)
                folder = os.path.join(ROOT, next(c[4] for c in CHANNELS if c[0] == cid))
                if name == "live.m3u8":
                    return self.send(self.live_playlist(folder), "application/vnd.apple.mpegurl")
                return self.send(open(os.path.join(folder, os.path.basename(name)), "rb").read(), "video/mp2t")
        except (StopIteration, FileNotFoundError):
            pass
        except (BrokenPipeError, ConnectionResetError):
            return
        self.send_error(404)

    def stream_ts(self, path):
        """Loops the clip forever at its own bitrate, like a tuner would."""
        size = os.path.getsize(path)
        rate = size / float(open(path + ".duration").read())  # bytes per second
        self.send_response(200)
        self.send_header("Content-Type", "video/mp2t")
        self.send_header("Connection", "close")
        self.end_headers()
        chunk = 188 * 350
        sent, t0 = 0, time.monotonic()
        try:
            while True:
                with open(path, "rb") as f:
                    while block := f.read(chunk):
                        self.wfile.write(block)
                        sent += len(block)
                        ahead = sent / rate - (time.monotonic() - t0)
                        if ahead > 2:  # keep about 2 seconds of buffer ahead of real time
                            time.sleep(ahead - 2)
        except (BrokenPipeError, ConnectionResetError):
            return

    def live_playlist(self, folder):
        """A sliding live window over the looped segments."""
        segs = sorted(x for x in os.listdir(folder) if x.endswith(".ts"))
        n = len(segs)
        seq = int(time.time() // SEG)
        lines = ["#EXTM3U", "#EXT-X-VERSION:3", f"#EXT-X-TARGETDURATION:{int(SEG)}",
                 f"#EXT-X-MEDIA-SEQUENCE:{seq}", f"#EXT-X-DISCONTINUITY-SEQUENCE:{seq // n}"]
        for i in range(seq, seq + 6):
            if i % n == 0 and i != seq:
                lines.append("#EXT-X-DISCONTINUITY")
            lines.append(f"#EXTINF:{SEG:.3f},")
            lines.append(f"{segs[i % n]}?n={i}")
        return "\n".join(lines) + "\n"


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
