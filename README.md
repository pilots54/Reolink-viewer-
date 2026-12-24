# Reolink Viewer — Fire TV beta

Unofficial, experimental Fire TV Stick 4K live-view application. Not affiliated with Reolink.

## Install
When the GitHub Actions build succeeds, open the repository's Releases page and download the `ReolinkViewer-DirectUID.apk` release asset. Use the direct release asset URL in Fire TV Downloader. This debug-signed build is for sideloaded testing, not production. This version installs as a separate app alongside the original beta, keeping the original camera list intact. Add your camera again in the Direct UID app. Future debug builds of the same package may require reinstallation if their signing keys differ.

## First test
Enable UID for a camera, then add its UID and device username/password (not your Reolink account). Begin with one camera using the SD substream. A live stream from another network is the acceptance test. Select additional saved cameras and choose a layout from 1 to 12. Selecting a tile enlarges it; Back returns to the grid. The Fire TV's hardware decoding resources and bandwidth determine how many live feeds can actually play. HD full-screen mode may exceed limits, particularly with 12MP cameras; switch back to SD.

Camera details are stored encrypted on the TV using Android Keystore. They are never committed to this repository. There is no password telemetry. UID discovery may contact Reolink's P2P infrastructure and request a relay. The app supports camera video only, not Reolink account sync, recording, audio, Wyze or public RTSP.

## Low-latency test
The receiver and hardware decoder now run independently; the bounded frame queue abandons old dependent frames and waits for a fresh keyframe when overloaded. The stream overlay shows received and rendered frames per second and dropped queue/output frames over each interval. Compare one SD feed with the official Reolink app on the same network. These changes address app-side backlog, not a slow camera or UID relay.

## Direct-first UID test
Version 0.3 tries a non-relayed direct or mapped UID path for up to 12 seconds, then falls back to the original automatic discovery if needed. The overlay shows Direct UID (relay disabled) or Auto UID (relay allowed; exact route not known), receive bitrate, FPS and an estimated camera timestamp rate; 1.0x means camera timestamps advance at approximately real-time speed. The source-rate measurement is relative and not an absolute lag measurement. The UID core requests a larger UDP socket receive buffer to absorb packet bursts; Android may clamp the setting. No camera configuration changes are made.

## Build and source
Run `python3 native/prepare_uid_core.py` before building the Rust library; the script fetches the pinned AGPL upstream crate and applies the reproducible socket tuning, then adds a local Cargo patch. See the build workflow.
- Android Java activity and MediaCodec decoding.
- JNI networking library uses [bairelay-neolink-core 1.1.2](https://docs.rs/bairelay-neolink-core/1.1.2/bairelay_neolink_core/) for the unofficial Baichuan protocol.
- GitHub Actions builds ARM32 and ARM64 native binaries using Android NDK and Rust, packages an APK, verifies its signature, and publishes a test release.
- Source is provided under AGPL-3.0-or-later, consistent with the UID protocol dependency. See LICENSE. Third-party dependencies retain their licenses.
- A remote UID live feed was confirmed by the first beta tester. Actual performance of the new low-latency build on a Fire TV still needs testing.
