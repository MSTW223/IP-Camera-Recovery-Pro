# IP Camera Recovery Pro (Android)

Native Android app: network scan, ONVIF, RTSP extraction and in-app playback, CCTV storage calculator, diagnostics.
Use it only on networks and devices you own or are authorised to service.

## Status
Version 1.1.0 is a development build, not a production release. Not yet tested on a physical phone or a real camera.
Not yet built: Firebase, AdMob, accounts, cloud sync, Top 1000 scan.

## Build
GitHub Actions builds `ip-camera-recovery-debug` (testing only). A signed APK/AAB is built when these repository
secrets exist: `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`.
Never commit the keystore.

## Engine tests
`MEDIAMTX=/path/to/mediamtx tools/lab-test.sh` (real RTSP server, simulated ONVIF camera).
