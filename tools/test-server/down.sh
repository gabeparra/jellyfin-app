#!/usr/bin/env bash
# Stops the test server started by up.sh.
T="${SHIELDFIN_TEST_SERVER:-$HOME/.cache/shieldfin-test-server}"
[ -f "$T/server.pid" ] && kill "$(cat "$T/server.pid")" 2>/dev/null && echo "stopped" || echo "not running"
[ -f "$T/iptv.pid" ] && kill "$(cat "$T/iptv.pid")" 2>/dev/null && echo "iptv stopped"
exit 0
