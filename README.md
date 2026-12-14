# IP Camera Recovery Pro (Android)

Native Android app: network scan, ONVIF, RTSP extraction and in-app playback, CCTV storage calculator, diagnostics.
Use it only on networks and devices you own or are authorised to service.

## Status
Version 1.1.0 is a development build, not a production release. Not yet tested on a physical phone or a real camera.
Not yet built: Firebase, AdMob, accounts, cloud sync, Top 1000 scan.

## Build
GitHub Actions builds a debug APK (testing only) and, with the existing repository secrets `KEYSTORE_BASE64`,
`KEYSTORE_PASSWORD` and `KEY_PASSWORD`, a signed release APK and AAB (`tools/release.sh`).
Never commit the keystore and never replace it: installed copies can only be updated by the same key.

## Engine tests
`MEDIAMTX=/path/to/mediamtx tools/lab-test.sh` (real RTSP server, simulated ONVIF camera).
