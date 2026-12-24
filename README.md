# Reolink Viewer — Fire TV beta

Unofficial, experimental Fire TV Stick 4K live-view application. Not affiliated with Reolink.

## Install
When the GitHub Actions build succeeds, open the repository's Releases page and download the `ReolinkViewer-beta.apk` release asset. Use the direct release asset URL in Fire TV Downloader. This debug-signed build is for sideloaded testing, not production. Builds signed by different CI keys may require uninstalling the older beta, which clears saved cameras.

## First test
Enable UID for a camera, then add its UID and device username/password (not your Reolink account). Begin with one camera using the SD substream. A live stream from another network is the acceptance test. Select additional saved cameras and choose a layout from 1 to 12. Selecting a tile enlarges it; Back returns to the grid. The Fire TV's hardware decoding resources and bandwidth determine how many live feeds can actually play. HD full-screen mode may exceed limits, particularly with 12MP cameras; switch back to SD.

Camera details are stored encrypted on the TV using Android Keystore. They are never committed to this repository. There is no password telemetry. UID discovery may contact Reolink's P2P infrastructure and request a relay. The app supports camera video only, not Reolink account sync, recording, audio, Wyze or public RTSP.

## Build and source
- Android Java activity and MediaCodec decoding.
- JNI networking library uses [bairelay-neolink-core 1.1.2](https://docs.rs/bairelay-neolink-core/1.1.2/bairelay_neolink_core/) for the unofficial Baichuan protocol.
- GitHub Actions builds ARM32 and ARM64 native binaries using Android NDK and Rust, packages an APK, verifies its signature, and publishes a test release.
- Source is provided under AGPL-3.0-or-later, consistent with the UID protocol dependency. See LICENSE. Third-party dependencies retain their licenses.
- No camera or physical Fire TV has yet been used to verify the beta; actual UID relay support, login compatibility and decoder performance must be tested.
