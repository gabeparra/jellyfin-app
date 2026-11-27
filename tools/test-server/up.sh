#!/usr/bin/env bash
# A throwaway Jellyfin with generated test titles, for testing Shieldfin
# without touching a real server. Localhost only (127.0.0.1:8097), network
# discovery off. The TV emulator reaches it at 10.0.2.2:8097.
# User: tester / test.   Stop with tools/test-server/down.sh
# JF_VERSION picks the server (default 12.2, the current Jellyfin release; 10.11.11 also
# works). Each version keeps its own database; the test media is shared.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
T="${SHIELDFIN_TEST_SERVER:-$HOME/.cache/shieldfin-test-server}"
JF_VERSION="${JF_VERSION:-12.2}"
case "$JF_VERSION" in
  10.*) FF=7.x; FF_FILE=jellyfin-ffmpeg_7.1.4-3_portable_linux64-gpl.tar.xz ;;
  *)    FF=8.x; FF_FILE=jellyfin-ffmpeg_8.1.3-1_portable_linux64-gpl.tar.xz ;;
esac
V="$T/v$JF_VERSION"
mkdir -p "$T"/{dl,media/movies,media/shows} "$V"/{server,data,cache,config,log} "$T/ffmpeg-$FF"
B=https://repo.jellyfin.org/files
if [ ! -x "$V/server/jellyfin/jellyfin" ]; then
  curl -sfL -o "$T/dl/jellyfin-$JF_VERSION.tar.gz" "$B/server/linux/stable/v$JF_VERSION/amd64/jellyfin_$JF_VERSION-amd64.tar.gz"
  tar -xzf "$T/dl/jellyfin-$JF_VERSION.tar.gz" -C "$V/server"
fi
if [ ! -x "$T/ffmpeg-$FF/ffmpeg" ]; then
  curl -sfL -o "$T/dl/$FF_FILE" "$B/ffmpeg/linux/latest-$FF/amd64/$FF_FILE"
  tar -xJf "$T/dl/$FF_FILE" -C "$T/ffmpeg-$FF"
fi
[ -f "$V/config/network.xml" ] || cat > "$V/config/network.xml" <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<NetworkConfiguration xmlns:xsd="http://www.w3.org/2001/XMLSchema" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
  <InternalHttpPort>8097</InternalHttpPort>
  <InternalHttpsPort>8921</InternalHttpsPort>
  <PublicHttpPort>8097</PublicHttpPort>
  <PublicHttpsPort>8921</PublicHttpsPort>
  <AutoDiscovery>false</AutoDiscovery>
  <EnableUPnP>false</EnableUPnP>
  <EnableIPv6>false</EnableIPv6>
  <EnableRemoteAccess>false</EnableRemoteAccess>
  <LocalNetworkAddresses><string>127.0.0.1</string></LocalNetworkAddresses>
</NetworkConfiguration>
XML
[ -n "$(ls -A "$T/media/movies")" ] || { "$HERE/make-media.sh" "$T"; python3 -I "$HERE/make-art.py" "$T"; }
[ -f "$T/livetv/news.ts" ] || "$HERE/make-livetv.sh" "$T"
# Fake IPTV provider for Live TV (127.0.0.1:8098; the emulator needs `adb reverse tcp:8098 tcp:8098`).
if ! curl -sf -m 2 http://127.0.0.1:8098/channels.m3u >/dev/null; then
  nohup python3 -I "$HERE/iptv.py" "$T" > "$T/iptv.out" 2>&1 &
  echo $! > "$T/iptv.pid"
fi
if ! curl -sf -m 2 http://127.0.0.1:8097/System/Info/Public >/dev/null; then
  nohup "$V/server/jellyfin/jellyfin" --datadir "$V/data" --cachedir "$V/cache" --configdir "$V/config" \
    --logdir "$V/log" --ffmpeg "$T/ffmpeg-$FF/ffmpeg" > "$V/server.out" 2>&1 &
  echo $! > "$T/server.pid"
fi
python3 -I "$HERE/setup.py" "$T" "$V"
echo "test server $JF_VERSION up at http://127.0.0.1:8097 (emulator: 10.0.2.2:8097), user tester / test"
