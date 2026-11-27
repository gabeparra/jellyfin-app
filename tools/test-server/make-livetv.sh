#!/usr/bin/env bash
# Generates the looping clips and logos the fake IPTV provider (iptv.py) streams.
# Each clip shows its channel name and a running clock, so a screenshot proves
# the picture is live and on the right channel. Called by up.sh.
set -e
L="$1/livetv"; mkdir -p "$L/logos" "$L/sports"
F="ffmpeg -hide_banner -loglevel error -y"
FONT=/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf
label() { # channel name, big, plus wall-clock-ish running time
  echo "drawtext=fontfile=$FONT:text='$1':fontsize=$2:fontcolor=white:box=1:boxcolor=black@0.6:boxborderw=18:x=(w-tw)/2:y=h*0.12,drawtext=fontfile=$FONT:text='%{pts\:hms}':fontsize=$(( $2 * 2 / 3 )):fontcolor=yellow:x=(w-tw)/2:y=h*0.75"
}
D=120

# Harbor News: 720p30 H.264 + AAC stereo, MPEG-TS (like an ErsatzTV channel).
$F -f lavfi -i "testsrc2=size=1280x720:rate=30:duration=$D" -f lavfi -i "sine=frequency=440:duration=$D" \
  -vf "$(label 'Harbor News' 64)" -c:v libx264 -preset veryfast -b:v 1500k -g 60 -c:a aac -b:a 128k \
  -f mpegts "$L/news.ts"
echo $D > "$L/news.ts.duration"

# Glacier Sports: 1080p25 H.264 + AAC, cut into 4 s HLS segments (like Tubi / FIFA streams).
$F -f lavfi -i "testsrc2=size=1920x1080:rate=25:duration=$D" -f lavfi -i "sine=frequency=660:duration=$D" \
  -vf "$(label 'Glacier Sports' 90)" -c:v libx264 -preset veryfast -b:v 3000k -g 50 -keyint_min 50 -sc_threshold 0 \
  -c:a aac -b:a 128k -f hls -hls_time 4 -hls_list_size 0 -hls_segment_filename "$L/sports/seg%03d.ts" "$L/sports/index.m3u8"

# Neon Harbor 24/7: 1080p24 H.264 + Dolby Digital 5.1, MPEG-TS.
$F -f lavfi -i "testsrc2=size=1920x1080:rate=24:duration=$D" \
  -f lavfi -i "sine=frequency=330:duration=$D" -f lavfi -i "sine=frequency=550:duration=$D" \
  -filter_complex "[0:v]$(label 'Neon Harbor 24-7' 90)[v];[1:a][2:a][1:a][2:a][1:a][2:a]join=inputs=6:channel_layout=5.1[a]" \
  -map "[v]" -map "[a]" -c:v libx264 -preset veryfast -b:v 3000k -g 48 -c:a ac3 -b:a 384k -f mpegts "$L/neon51.ts"
echo $D > "$L/neon51.ts.duration"

# Lantern Classics: 480i-style MPEG-2 + MP2 (old broadcast), no guide data.
$F -f lavfi -i "testsrc2=size=720x480:rate=30000/1001:duration=$D" -f lavfi -i "sine=frequency=220:duration=$D" \
  -vf "$(label 'Lantern Classics' 40)" -c:v mpeg2video -b:v 2500k -g 15 -c:a mp2 -b:a 192k -f mpegts "$L/classics.ts"
echo $D > "$L/classics.ts.duration"

python3 -I - "$L/logos" <<'PY'
import sys
from PIL import Image, ImageDraw, ImageFont
out = sys.argv[1]
font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 120)
for cid, text, color in [("harbor-news", "HN", (220, 60, 60)), ("glacier-sports", "GS", (40, 140, 220)),
                         ("neon-247", "N24", (130, 80, 230)), ("lantern-classics", "LC", (200, 150, 40))]:
    im = Image.new("RGB", (400, 300), color)
    d = ImageDraw.Draw(im)
    w = d.textlength(text, font=font)
    d.text(((400 - w) / 2, 80), text, font=font, fill="white")
    im.save(f"{out}/{cid}.png")
PY
echo "live TV clips ready in $L"
