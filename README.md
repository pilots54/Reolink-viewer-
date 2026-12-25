# Reolink Viewer — Fire TV beta

Unofficial, experimental Fire TV Stick 4K live-view application. Not affiliated with Reolink.

## v0.8.1 server beta
The separate debug-signed `ReolinkViewer-v081.apk` installs alongside v0.8 and v0.7; enter the server address again. Startup and reconnect messages remain immediate. Post-first-frame buffering notices appear only after two continuous seconds; brief events retain the video without a center overlay. Per-tile buffering episodes and cumulative duration (including an active episode) are reported separately from reconnects and approximate displayed FPS. Existing RTSP/TCP settings, Standard presets and server-defined quality remain unchanged. This is a UI/diagnostics change, not a fix for stream timestamp issues. Device testing is required.

## v0.8 server beta
Install the separate `ReolinkViewer-v08.apk` release (debug-signed). The existing v0.7 installation and saved cameras remain intact. On Fire TV connect Tailscale, open Cameras > Set up server, enter the server Tailscale IPv4 address or hostname and port 8554. The setup adds the three test stream paths `backend_test`, `front_yard_v08`, and `backyard_510wa`. Start with one Standard stream, then select the three-camera layout. Additional named RTSP streams can be entered individually. The native direct UID option remains available. Server playback uses Media3 with interleaved RTP over RTSP/TCP, independent per-tile retries, a short playback buffer, and hardware decoding when supported. The video-update FPS overlay is approximate, not camera-to-display latency. Server sources are video-only and enlargement retains the server-defined quality. No camera credentials or private server addresses are included in source or the APK. Real Fire TV playback, latency, and concurrent decoder capacity require physical testing.

## Install (v0.7 history)
When the GitHub Actions build succeeds, open the repository's Releases page and download the `ReolinkViewer-v07.apk` release asset. Use the direct release asset URL in Fire TV Downloader. This debug-signed build is for sideloaded testing, not production. This version installs as a separate app alongside the original beta, keeping the original camera list intact. Add your camera again in the v0.6 app. Future debug builds of the same package may require reinstallation if their signing keys differ.

## First test
Enable UID for a camera, then add its UID and device username/password (not your Reolink account). Begin with one camera using the SD substream. A live stream from another network is the acceptance test. Select additional saved cameras and choose a layout from 1 to 12. Selecting a tile enlarges it; Back returns to the grid. The Fire TV's hardware decoding resources and bandwidth determine how many live feeds can actually play. HD full-screen mode may exceed limits, particularly with 12MP cameras; switch back to SD.

Camera details are stored encrypted on the TV using Android Keystore. They are never committed to this repository. There is no password telemetry. UID discovery may contact Reolink's P2P infrastructure and request a relay. The app supports camera video only, not Reolink account sync, recording, audio, Wyze or public RTSP.

## Low-latency test
The receiver and hardware decoder now run independently; the bounded frame queue abandons old dependent frames and waits for a fresh keyframe when overloaded. The stream overlay shows received and rendered frames per second and dropped queue/output frames over each interval. Compare one SD feed with the official Reolink app on the same network. These changes address app-side backlog, not a slow camera or UID relay.

## v0.4 recovery test
Automatic discovery starts immediately. The patched pinned UID core admits missing head packets at the reorder limit, bounds ACK datagrams, batches contiguous bytes and survives socket-queue overflow. SD can refresh once after sustained source-clock drift; HD codec failure or a 12-second frame-reception startup stall falls back to SD. Real camera performance needs testing. No camera settings are changed.

## v0.5 streaming test
The UID core refreshes ACK snapshots every 5 ms instead of rebuilding the bitmap per datagram, keeps the 10 ms sender, increases bounded UDP receive capacity, and avoids blocking on redundant ACKs. The decoder queue tolerates short bursts (up to 24 frames, 900 ms age, 8 MiB), and the decoder no longer drops every output except the newest. No forced playback delay is added. Each tile can retry up to twice in SD (once in HD before fallback); bad credentials are not retried. The overlay reports input/output FPS, stream dimensions, codec, header FPS (may be an index on some models), parsed-media errors and retry counts. Output FPS counts frames submitted to the surface, not a hardware display measurement. Media errors are not raw UDP loss counts. No camera configuration changes are made. Test the 1212A and 510A individually, SD first, then HD, and then two cameras remotely. Physical device performance is unverified; full 12MP decode may exceed Fire TV capability.

## v0.6 live-delay test
A direct-only UID discovery attempt gets an eight-second budget before unrestricted UID discovery. Reconnects alternate modes, and the overlay labels direct-only success versus unrestricted UID (which may still be direct). The pinned upstream core skips unused decryption on raw video payloads and preserves valid media following malformed bytes. Relative lag growth uses camera keyframe epoch time when plausible, otherwise source PTS; key age includes camera/device clock offset and is not definitive end-to-end latency. Sustained growth initiates a per-tile reconnect in both qualities. Decoder stalls rebuild the decoder and wait for a clean keyframe rather than terminating immediately. Counters show stalls, resets and reconnects. v0.6 installs alongside v0.6; re-add a camera. Physical Fire TV testing is still required.

## Build and source
Run `python3 native/prepare_uid_core.py` before building the Rust library; the script fetches the pinned AGPL upstream crate and applies the reproducible socket tuning, then adds a local Cargo patch. See the build workflow.
- Android Java activity and MediaCodec decoding.
- JNI networking library uses [bairelay-neolink-core 1.1.2](https://docs.rs/bairelay-neolink-core/1.1.2/bairelay_neolink_core/) for the unofficial Baichuan protocol.
- GitHub Actions builds ARM32 and ARM64 native binaries using Android NDK and Rust, packages an APK, verifies its signature, and publishes a test release.
- Source is provided under AGPL-3.0-or-later, consistent with the UID protocol dependency. See LICENSE. Third-party dependencies retain their licenses.
- A remote UID live feed was confirmed by the first beta tester. Actual performance of the new low-latency build on a Fire TV still needs testing.


## v0.7 test notes
SD automatically retries transient disconnects with a capped 15-second backoff. HD retries twice before falling back to SD. Reconnection resets the decoder and waits for new keyframes. Header dimensions and decoder crop dimensions are displayed separately; the requested stream is explicitly labeled, not inferred from resolution. Key age now measures time since keyframe arrival using the device monotonic clock. The lag-growth estimate is relative, not an absolute live latency measurement. This build installs alongside v0.6; add cameras again. The underlying proprietary camera stream behavior still requires real-device validation.
