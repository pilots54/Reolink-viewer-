#!/usr/bin/env python3
"""Prepare the pinned upstream core with one Android UDP receive-buffer tweak.

No protocol semantics are changed. Request additional socket receive capacity
to absorb packet bursts on slower devices. Android may cap the allocation;
failure is nonfatal because the normal socket defaults still work.
"""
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
source.write_text(body)
manifest.write_text(manifest.read_text() + patch)
print("Prepared pinned UID core with UDP receive buffer tuning")
