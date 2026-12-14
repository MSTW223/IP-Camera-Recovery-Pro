#!/bin/sh
# Core engine test against a real RTSP server and a SIMULATED ONVIF camera.
# Needs kotlinc, ffmpeg, python3 and MEDIAMTX=/path/to/mediamtx
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
WORK=$(mktemp -d)
PORT=18554
cat > "$WORK/mtx.yml" <<YML
rtspAddress: 127.0.0.1:$PORT
protocols: [tcp]
rtmp: no
hls: no
webrtc: no
srt: no
authInternalUsers:
- user: admin
  pass: 's3cret!'
  permissions:
  - action: publish
  - action: read
paths:
  all_others:
YML
kotlinc "$ROOT"/app/src/main/java/com/ipcamerarecovery/pro/core/*.kt "$ROOT/tools/LabTest.kt" -include-runtime -d "$WORK/lab.jar"
"$MEDIAMTX" "$WORK/mtx.yml" >/dev/null & PIDS=$!
trap 'kill $PIDS 2>/dev/null' EXIT
sleep 1
for s in ch1:1280x720 ch1sub:320x240 ch2:1280x720; do
  ffmpeg -nostdin -v error -re -f lavfi -i "testsrc=size=${s#*:}:rate=15" -c:v libx264 -preset ultrafast -g 15 \
    -pix_fmt yuv420p -f rtsp -rtsp_transport tcp "rtsp://admin:s3cret!@127.0.0.1:$PORT/${s%:*}" & PIDS="$PIDS $!"
done
(cd "$ROOT/tools" && exec python3 -B -c "import fake_onvif,time; h=fake_onvif.start($PORT); print(h.server_port,flush=True); time.sleep(600)") > "$WORK/port" & PIDS="$PIDS $!"
sleep 4
java -jar "$WORK/lab.jar" "$(cat "$WORK/port")" $PORT
