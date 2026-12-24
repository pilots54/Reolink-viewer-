#!/usr/bin/env python3
"""Prepare the pinned upstream UID core with bounded UDP recovery and receive tuning."""
from pathlib import Path
import os
import shutil
import subprocess

root = Path(__file__).resolve().parent
manifest = root / "Cargo.toml"
dest = root / "vendor" / "bairelay-neolink-core"
patch = '\n[patch.crates-io]\nbairelay-neolink-core = { path = "vendor/bairelay-neolink-core" }\n'
text = manifest.read_text()
if patch in text and dest.exists():
    print("UID core patch already prepared")
    raise SystemExit(0)
if patch in text:
    manifest.write_text(text.replace(patch, ""))
subprocess.run(["cargo", "fetch", "--manifest-path", str(manifest)], check=True)
cargo_home = Path(os.environ.get("CARGO_HOME", Path.home() / ".cargo"))
matches = sorted((cargo_home / "registry" / "src").glob("*/bairelay-neolink-core-1.1.2"))
if not matches:
    raise SystemExit("Pinned upstream crate not found")
if dest.exists():
    shutil.rmtree(dest)
shutil.copytree(matches[0], dest)
core_manifest = dest / "Cargo.toml"
core_manifest.write_text(core_manifest.read_text() + '\n[dependencies.socket2]\nversion = "0.6"\n')
source = dest / "src/bc_protocol/connection/udpsource.rs"
body = source.read_text()
marker = "pub(crate) async fn new_from_socket(stream: Arc<UdpSocket>, addr: SocketAddr) -> Result<Self> {"
assert body.count(marker) == 1, "Unexpected upstream socket constructor"
body = body.replace(marker, marker + '''
        // Request room for incoming UDP bursts before the reliable protocol
        // sees them. The OS may clamp the size; do not fail a camera login
        // if the option is denied.
        let _ = socket2::SockRef::from(stream.as_ref()).set_recv_buffer_size(4 * 1024 * 1024);
''')
# Keep the reliable stream bounded, but always admit its missing head packet.
# Without this exception, a full reorder buffer can remain stalled forever.
old = "if packet_id >= self.packets_want && self.received.len() < REORDER_CAP {"
new = "if packet_id >= self.packets_want && (self.received.len() < REORDER_CAP || packet_id == self.packets_want) {"
assert body.count(old) == 1
body = body.replace(old, new)

# Keep ACK datagrams below the transport MTU, including the protocol header.
old = "const ACK_BITMAP_CAP: u32 = (REORDER_CAP * 4) as u32;"
assert body.count(old) == 1
body = body.replace(old, "const ACK_BITMAP_CAP: u32 = 1200;")

# Immediately acknowledge packet zero even before draining the contiguous prefix.
old = "if self.packets_want > 0 {"
assert body.count(old) == 1
body = body.replace(old, "if self.packets_want > 0 || self.received.contains_key(&0) {")

# Coalesce contiguous UDP fragments into one ordered downstream byte chunk.
# This changes neither framing nor packet-loss semantics.
old = '''for payload in self.flow.drain_contiguous() {
\t\t\tlog::trace!("  + {}", self.flow.packets_want());
\t\t\tself.thread_stream.feed(Ok(payload)).await?;
\t\t}'''
assert body.count(old) == 1
body = body.replace(old, '''let contiguous = self.flow.drain_contiguous();
        if !contiguous.is_empty() {
            self.thread_stream.feed(Ok(contiguous.concat())).await?;
            self.ack_tx.send_replace(self.flow.build_send_ack());
        }''')
# On queue overflow the reliable protocol can retransmit missing datagrams;
# allow the socket loop to keep processing rather than dropping the session.
old = 'socket_out_tx.try_send(packet).map_err(|e| Error::BcUdpDropReceiver(BcUdpDropReceiverKind::SendFailed(format!("{e:?}"))))?;'
assert body.count(old) == 1
body = body.replace(old, '''match socket_out_tx.try_send(packet) {
                                    Ok(()) | Err(tokio::sync::mpsc::error::TrySendError::Full(_)) => {},
                                    Err(e) => return Err(Error::BcUdpDropReceiver(BcUdpDropReceiverKind::SendFailed(format!("{e:?}")))),
                                }''')

# v0.5: build ACK bitmaps on a fixed cadence instead of scanning a sparse
# reorder map for every UDP datagram (or twice for every in-order packet).
# The existing 10 ms ACK sender reads the latest snapshot, and the refresh
# tick runs even when a burst ends. Never acknowledge missing bytes.
old = "const REORDER_CAP: usize = 1024;"
assert body.count(old) == 1
body = body.replace(old, "const REORDER_CAP: usize = 2048;")
old = "channel::<(BcUdp, SocketAddr)>(500)"
assert body.count(old) == 1
body = body.replace(old, "channel::<(BcUdp, SocketAddr)>(2048)")
old = "let (thread_stream, inner_stream) = channel(100);"
assert body.count(old) == 1
body = body.replace(old, "let (thread_stream, inner_stream) = channel(256);")
old = "resend_interval: Interval,"
assert body.count(old) == 1
body = body.replace(old, old + "\n\tack_refresh_interval: Interval,")
old = "resend_interval: interval(Duration::from_millis(500)),"
assert body.count(old) == 1
body = body.replace(old, "ack_refresh_interval: { let mut t = interval(Duration::from_millis(5)); t.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip); t },\n\t\t\t" + old)
old = "_ = self.resend_interval.tick() => {"
assert body.count(old) == 1
body = body.replace(old, "_ = self.ack_refresh_interval.tick() => { self.ack_tx.send_replace(self.flow.build_send_ack()); Ok(()) },\n\t\t\t" + old)
old = "if self.flow.handle_data(data) {\n\t\t\t\t\t\t\t\tself.ack_tx.send_replace(self.flow.build_send_ack());\n\t\t\t\t\t\t\t}"
assert body.count(old) == 1
body = body.replace(old, "self.flow.handle_data(data);")
old = "self.thread_stream.feed(Ok(contiguous.concat())).await?;\n            self.ack_tx.send_replace(self.flow.build_send_ack());"
assert body.count(old) == 1
body = body.replace(old, "self.thread_stream.feed(Ok(contiguous.concat())).await?;")
# ACKs are periodic snapshots; if a socket queue is temporarily full,
# skip a redundant snapshot rather than blocking and queuing stale ACKs.
old = "ack_socket_in_tx.send(ack_packet).await?;"
assert body.count(old) == 1
body = body.replace(old, """match ack_socket_in_tx.try_send(ack_packet) {
                            Ok(()) | Err(tokio::sync::mpsc::error::TrySendError::Full(_)) => {},
                            Err(e) => return Err(Error::BcUdpDropReceiver(BcUdpDropReceiverKind::SendFailed(format!("{e:?}")))),
                        }""")

# Regression tests run against the exact patched upstream implementation.
body += '''
#[cfg(test)]
mod viewer_v4_udp_tests {
    use super::*;
    fn packet(id: u32) -> UdpData {
        UdpData { connection_id: 5, packet_id: id, payload: vec![1] }
    }
    #[test]
    fn missing_head_unblocks_full_reorder_buffer() {
        let mut flow = UdpFlowState::new(5, 7);
        for id in 1..=(REORDER_CAP as u32) { assert!(flow.handle_data(packet(id))); }
        assert!(flow.handle_data(packet(0)));
        assert_eq!(flow.drain_contiguous().len(), REORDER_CAP + 1);
    }
    #[test]
    fn gap_ack_never_acknowledges_missing_bytes() {
        let mut flow = UdpFlowState::new(5, 7);
        assert!(flow.handle_data(packet(0)));
        flow.drain_contiguous();
        assert!(flow.handle_data(packet(2)));
        assert!(flow.handle_data(packet(4)));
        let ack = flow.build_send_ack();
        assert_eq!(ack.packet_id, 0);
        assert_eq!(ack.payload, vec![0, 1, 0, 1]);
        assert!(flow.handle_data(packet(1)));
        assert_eq!(flow.drain_contiguous().len(), 2);
        assert_eq!(flow.build_send_ack().packet_id, 2);
    }
    #[test]
    fn initial_ack_and_bitmap_fit_mtu() {
        let mut flow = UdpFlowState::new(5, 7);
        assert!(flow.handle_data(packet(0)));
        assert_eq!(flow.build_send_ack().packet_id, 0);
        flow.drain_contiguous();
        assert!(flow.handle_data(packet(10_000)));
        assert!(flow.build_send_ack().payload.len() <= 1200);
    }
}
'''
source.write_text(body)
# v0.6: the pinned core decrypts every binary payload even when the
# non-FullAes branch immediately discards the result and keeps the original
# bytes. Defer the identical decrypt call to the two branches that use it.
bc_de = dest / "src/bc/de.rs"
src = bc_de.read_text()
old = "let processed_payload_buf =\n\t\t\tencryption_protocol.decrypt(header.channel_id as u32, payload_buf);\n\t\tif context.in_bin_mode"
assert src.count(old) == 1
src = src.replace(old, "if context.in_bin_mode")
old = "(EncryptionProtocol::FullAes { .. }, Some(encrypted_len)) => {"
assert src.count(old) == 1
src = src.replace(old, old + "\n\t\t\t\t\tlet processed_payload_buf = encryption_protocol.decrypt(header.channel_id as u32, payload_buf);")
old = "} else {\n\t\t\t// Same credential-leak concern"
assert src.count(old) == 1
src = src.replace(old, "} else {\n\t\t\tlet processed_payload_buf = encryption_protocol.decrypt(header.channel_id as u32, payload_buf);\n\t\t\t// Same credential-leak concern")
bc_de.write_text(src)

# Do not discard every valid frame after a malformed/unknown media record.
# Find the next recognizable frame boundary, retaining a partial header
# across reads. Limit the candidate scan to bytes already received.
media = dest / "src/bcmedia/codex.rs"
src = media.read_text()
src = src.replace("use bytes::BytesMut;","use bytes::{Buf, BytesMut};",1)
old = """// Drop the whole packet and wait for a packet that starts with magic
\t\t\t\t\t\tself.amount_skipped += src.len();
\t\t\t\t\t\tsrc.clear();
\t\t\t\t\t\tcontinue;"""
assert src.count(old) == 1
src = src.replace(old, """let skip = viewer_next_header(src);
                        self.amount_skipped += skip;
                        src.advance(skip);
                        if src.len() < 8 { return Ok(None); }
                        continue;""")
# The decoder can encounter a header split over two input chunks. A
# candidate video header must also have the expected H264/H265 tag.
src += """
fn viewer_next_header(src: &[u8]) -> usize {
    for i in 1..src.len().saturating_sub(7) {
        let magic = u32::from_le_bytes(src[i..i+4].try_into().unwrap());
        let next = &src[i+4..i+8];
        let video = (MAGIC_HEADER_BCMEDIA_IFRAME..=MAGIC_HEADER_BCMEDIA_IFRAME_LAST).contains(&magic)
            || (MAGIC_HEADER_BCMEDIA_PFRAME..=MAGIC_HEADER_BCMEDIA_PFRAME_LAST).contains(&magic);
        let info = magic == MAGIC_HEADER_BCMEDIA_INFO_V1 || magic == MAGIC_HEADER_BCMEDIA_INFO_V2;
        if (video && (next == b"H264" || next == b"H265")) ||
           (info && next == 32u32.to_le_bytes().as_slice()) ||
           magic == MAGIC_HEADER_BCMEDIA_AAC || magic == MAGIC_HEADER_BCMEDIA_ADPCM {
            return i;
        }
    }
    src.len().saturating_sub(7).max(1)
}
#[cfg(test)]
mod viewer_v6_media_tests {
    use super::*;
    fn video() -> BcMedia {
        BcMedia::Iframe(BcMediaIframe {
            video_type: VideoType::H264, microseconds: 12, time: Some(123), data: vec![1; 32],
        })
    }
    #[test]
    fn recovers_complete_frame_after_junk() {
        let mut c = BcMediaCodex::new(false);
        let mut bytes = BytesMut::from(&b"invalid payload"[..]);
        c.encode(video(), &mut bytes).unwrap();
        assert!(matches!(c.decode(&mut bytes).unwrap(), Some(BcMedia::Iframe(_))));
    }
    #[test]
    fn preserves_split_header() {
        let mut c = BcMediaCodex::new(false);
        let mut frame = BytesMut::new();
        c.encode(video(), &mut frame).unwrap();
        let mut bytes = BytesMut::from(&b"junk bytes"[..]);
        bytes.extend_from_slice(&frame[..5]);
        assert!(c.decode(&mut bytes).unwrap().is_none());
        bytes.extend_from_slice(&frame[5..]);
        assert!(matches!(c.decode(&mut bytes).unwrap(), Some(BcMedia::Iframe(_))));
    }
}
"""
src = src.replace('assert!(buf.is_empty(), "non-strict decode should clear buffer");', 'assert!(buf.len() <= 7, "non-strict decode retains only a possible header prefix");')
media.write_text(src)

manifest.write_text(manifest.read_text() + patch)
print("Prepared pinned UID core with UDP receive buffer tuning")

