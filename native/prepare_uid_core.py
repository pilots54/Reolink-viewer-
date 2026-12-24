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
        let _ = socket2::SockRef::from(stream.as_ref()).set_recv_buffer_size(2 * 1024 * 1024);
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
manifest.write_text(manifest.read_text() + patch)
print("Prepared pinned UID core with UDP receive buffer tuning")
