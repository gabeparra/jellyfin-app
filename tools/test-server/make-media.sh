#!/usr/bin/env bash
# Generates small test titles for the local Jellyfin test server (called by up.sh).
set -e
M="$1/media"
F="ffmpeg -hide_banner -loglevel error -y"

# Movie A: 1080p 23.976 H.264, AC3 5.1 (eng) + AAC 2.0 (spa), SRT + styled ASS embedded, external Spanish SRT, chapters.
A="$M/movies/Neon Harbor (2024)"; mkdir -p "$A"
cat > "$A/eng.srt" <<'S'
1
00:00:02,000 --> 00:00:06,000
This is an English SRT subtitle.

2
00:00:08,000 --> 00:00:14,000
Second line, still plain text.
S
cat > "$A/Neon Harbor (2024).spa.srt" <<'S'
1
00:00:02,000 --> 00:00:06,000
Esto es un subtitulo externo en espanol.
S
cat > "$A/styled.ass" <<'S'
[Script Info]
ScriptType: v4.00+
PlayResX: 1920
PlayResY: 1080

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Default,Arial,64,&H0000FFFF,&H000000FF,&H00000000,&H64000000,-1,0,0,0,100,100,0,0,1,4,2,2,40,40,60,1
Style: Sign,Arial,90,&H00FF00FF,&H000000FF,&H00FFFFFF,&H64000000,-1,-1,0,0,100,100,0,-8,1,6,0,8,40,40,80,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
Dialogue: 0,0:00:01.00,0:00:20.00,Default,,0,0,0,,{\fad(500,500)}Styled ASS: yellow, bold, outlined
Dialogue: 0,0:00:03.00,0:00:20.00,Sign,,0,0,0,,{\pos(960,200)}TOP SIGN (magenta, rotated)
S
cat > "$A/chapters.txt" <<'S'
;FFMETADATA1
[CHAPTER]
TIMEBASE=1/1000
START=0
END=30000
title=Opening
[CHAPTER]
TIMEBASE=1/1000
START=30000
END=60000
title=Middle
[CHAPTER]
TIMEBASE=1/1000
START=60000
END=90000
title=End
S
$F -f lavfi -i "testsrc2=size=1920x1080:rate=24000/1001:duration=90" \
   -f lavfi -i "sine=frequency=330:duration=90:sample_rate=48000" \
   -f lavfi -i "sine=frequency=550:duration=90:sample_rate=48000" \
   -i "$A/eng.srt" -i "$A/styled.ass" -i "$A/chapters.txt" \
   -map 0:v -map 1:a -map 2:a -map 3 -map 4 -map_metadata 5 -map_chapters 5 \
   -c:v libx264 -preset veryfast -profile:v high -pix_fmt yuv420p -b:v 6M \
   -filter:a:0 "pan=5.1|FL=c0|FR=c0|FC=c0|LFE=c0|BL=c0|BR=c0" -c:a:0 ac3 -b:a:0 448k \
   -c:a:1 aac -b:a:1 160k -ac:a:1 2 \
   -c:s:0 srt -c:s:1 ass \
   -metadata:s:a:0 language=eng -metadata:s:a:0 title="English 5.1" -disposition:a:0 default \
   -metadata:s:a:1 language=spa -metadata:s:a:1 title="Spanish" \
   -metadata:s:s:0 language=eng -metadata:s:s:1 language=eng -metadata:s:s:1 title="Styled" \
   "$A/Neon Harbor (2024).mkv"
rm -f "$A/eng.srt" "$A/styled.ass" "$A/chapters.txt"

# Movie B: 4K HEVC Main10 with HDR10 signalling, DTS 5.1 + TrueHD 5.1.
B="$M/movies/Glacier Run (2023)"; mkdir -p "$B"
$F -f lavfi -i "testsrc2=size=3840x2160:rate=24000/1001:duration=30" \
   -f lavfi -i "sine=frequency=440:duration=30:sample_rate=48000" \
   -map 0:v -map 1:a -map 1:a \
   -c:v libx265 -preset ultrafast -pix_fmt yuv420p10le -b:v 12M \
   -x265-params "log-level=error:hdr10=1:colorprim=bt2020:transfer=smpte2084:colormatrix=bt2020nc:master-display=G(13250,34500)B(7500,3000)R(34000,16000)WP(15635,16450)L(10000000,1):max-cll=1000,400" \
   -filter:a:0 "pan=5.1|FL=c0|FR=c0|FC=c0|LFE=c0|BL=c0|BR=c0" -c:a:0 dca -strict -2 -b:a:0 1509k \
   -filter:a:1 "pan=5.1|FL=c0|FR=c0|FC=c0|LFE=c0|BL=c0|BR=c0" -c:a:1 truehd -strict -2 \
   -metadata:s:a:0 language=eng -metadata:s:a:0 title="DTS 5.1" -disposition:a:0 default \
   -metadata:s:a:1 language=eng -metadata:s:a:1 title="TrueHD 5.1" \
   "$B/Glacier Run (2023).mkv"

# Movie C: 720p 59.94 MP4, AAC stereo.
C="$M/movies/Paper Moon Signal (2021)"; mkdir -p "$C"
$F -f lavfi -i "testsrc2=size=1280x720:rate=60000/1001:duration=30" -f lavfi -i "sine=frequency=660:duration=30" \
   -c:v libx264 -preset veryfast -pix_fmt yuv420p -c:a aac -ac 2 -movflags +faststart "$C/Paper Moon Signal (2021).mp4"

# Show: three 25 fps episodes for next-episode autoplay.
S="$M/shows/Lantern Street"; mkdir -p "$S/Season 01"
for e in 1 2 3; do
  $F -f lavfi -i "testsrc2=size=1920x1080:rate=25:duration=75" -f lavfi -i "sine=frequency=$((300+e*100)):duration=75" \
     -c:v libx264 -preset veryfast -pix_fmt yuv420p -b:v 4M -c:a aac -ac 2 \
     "$S/Season 01/Lantern Street - S01E0$e.mkv"
done
echo "media done"
