// SPDX-License-Identifier: AGPL-3.0-or-later
use bairelay_neolink_core::{
    bc_protocol::{BcCamera, BcCameraOpt, ConnectionProtocol, Credentials, DiscoveryMethods, StreamKind},
    bcmedia::model::{BcMedia, VideoType},
};
use jni::{JNIEnv, objects::{JObject, JString, JValue}, sys::{jboolean, jstring}};
use std::{panic::{catch_unwind, AssertUnwindSafe}, time::{Duration, Instant}};

fn active(env: &mut JNIEnv<'_>, cb: &JObject<'_>) -> bool {
    env.call_method(cb, "isRunning", "()Z", &[])
        .and_then(|v| v.z()).unwrap_or(false)
}
fn status(env: &mut JNIEnv<'_>, cb: &JObject<'_>, message: &str) {
    if let Ok(s) = env.new_string(message) {
        let obj = JObject::from(s);
        let _ = env.call_method(cb, "onNativeStatus", "(Ljava/lang/String;)V", &[JValue::Object(&obj)]);
        let _ = env.delete_local_ref(obj);
    }
}
fn connection_mode(env: &mut JNIEnv<'_>, cb: &JObject<'_>, message: &str) {
    if let Ok(s) = env.new_string(message) {
        let obj = JObject::from(s);
        let _ = env.call_method(cb, "onNativeConnectionMode", "(Ljava/lang/String;)V", &[JValue::Object(&obj)]);
        let _ = env.delete_local_ref(obj);
    }
}
fn frame(env: &mut JNIEnv<'_>, cb: &JObject<'_>, bytes: &[u8], w: i32, h: i32,
    kind: VideoType, key: bool, pts: u32) -> bool {
    if !active(env, cb) { return false; }
    let array = match env.byte_array_from_slice(bytes) { Ok(a) => a, Err(_) => return false };
    let a = JObject::from(array);
    let codec = match kind { VideoType::H264 => 264, VideoType::H265 => 265 };
    let result = env.call_method(cb, "onNativeFrame", "([BIIIZJ)Z", &[
        JValue::Object(&a), JValue::Int(w), JValue::Int(h), JValue::Int(codec),
        JValue::Bool(if key {1} else {0}), JValue::Long(pts as i64),
    ]).and_then(|v| v.z()).unwrap_or(false);
    let _ = env.delete_local_ref(a);
    result
}
async fn play(env: &mut JNIEnv<'_>, cb: &JObject<'_>, uid: String, username: String, password: String, hd: bool)
    -> Result<(), &'static str> {
    status(env, cb, "Trying direct UID connection…");
    let mut options = BcCameraOpt {
        name: "Viewer camera".to_string(), channel_id: 0, addrs: vec![],
        port: None, uid: Some(uid), protocol: ConnectionProtocol::Udp,
        discovery: DiscoveryMethods::Map, max_discovery_retries: 3,
        credentials: Credentials { username, password: Some(password) }, debug: false,
    };
    // Map permits local/direct/mapped discovery but not video relaying.
    // In Relay mode the dependency races the relay after 500 ms, so it can
    // win even when a slower-to-establish direct path would perform better.
    let cam = match tokio::time::timeout(Duration::from_secs(12), BcCamera::new(&options)).await {
        Ok(Ok(camera)) => {
            connection_mode(env, cb, "Direct UID");
            camera
        }
        _ => {
            if !active(env, cb) { return Ok(()); }
            status(env, cb, "Direct path unavailable. Trying automatic UID…");
            options.discovery = DiscoveryMethods::Relay;
            options.max_discovery_retries = 5;
            let camera = tokio::time::timeout(Duration::from_secs(45), BcCamera::new(&options))
                .await.map_err(|_| "UID lookup timed out. Check UID, internet and camera availability.")?
                .map_err(|_| "UID connection failed. Check UID and network access.")?;
            connection_mode(env, cb, "Auto UID (relay allowed)");
            camera
        }
    };
    if !active(env, cb) {
        let _ = tokio::time::timeout(Duration::from_secs(2), cam.shutdown()).await;
        return Ok(());
    }
    status(env, cb, "Signing in to camera…");
    let result = async {
        tokio::time::timeout(Duration::from_secs(20), cam.login()).await
            .map_err(|_| "Camera sign-in timed out.")?
            .map_err(|_| "Camera sign-in failed. Check device username and password.")?;
        if !active(env, cb) { return Ok(()); }
        status(env, cb, "Opening live video…");
        let stream_kind = if hd { StreamKind::Main } else { StreamKind::Sub };
        let mut stream = tokio::time::timeout(Duration::from_secs(20), cam.start_video(stream_kind, 12, false))
            .await.map_err(|_| "Video request timed out.")?
            .map_err(|_| "Camera refused live video. Try the low-bandwidth stream.")?;
        let mut w = if hd {1920} else {640};
        let mut h = if hd {1080} else {360};
        let mut last_video = Instant::now();
        let result = loop {
            if !active(env, cb) { break Ok(()); }
            if last_video.elapsed() > Duration::from_secs(15) { break Err("No video received. Reconnect to retry."); }
            let packet = match tokio::time::timeout(Duration::from_secs(2), stream.get_data()).await {
                Err(_) => continue,
                Ok(Ok(Ok(packet))) => packet,
                Ok(Ok(Err(_))) => continue,
                Ok(Err(_)) => break Err("Camera disconnected. Reconnect to retry."),
            };
            match packet {
                BcMedia::InfoV1(info) => { w = info.video_width as i32; h = info.video_height as i32; },
                BcMedia::InfoV2(info) => { w = info.video_width as i32; h = info.video_height as i32; },
                BcMedia::Iframe(f) => {
                    last_video = Instant::now();
                    if !frame(env, cb, &f.data, w, h, f.video_type, true, f.microseconds) { break Ok(()); }
                },
                BcMedia::Pframe(f) => {
                    last_video = Instant::now();
                    if !frame(env, cb, &f.data, w, h, f.video_type, false, f.microseconds) { break Ok(()); }
                },
                _ => {}
            }
        };
        let _ = tokio::time::timeout(Duration::from_secs(3), stream.shutdown()).await;
        result
    }.await;
    let _ = tokio::time::timeout(Duration::from_secs(3), cam.shutdown()).await;
    result
}
#[no_mangle]
pub extern "system" fn Java_com_pilots54_viewer_MainActivity_00024Session_nativePlay<'local>(
    mut env: JNIEnv<'local>, cb: JObject<'local>, uid: JString<'local>,
    username: JString<'local>, password: JString<'local>, hd: jboolean
) -> jstring {
    let res = catch_unwind(AssertUnwindSafe(|| -> Result<(), &'static str> {
        let uid: String = env.get_string(&uid).map_err(|_| "Invalid UID.")?.into();
        let username: String = env.get_string(&username).map_err(|_| "Invalid username.")?.into();
        let password: String = env.get_string(&password).map_err(|_| "Invalid password.")?.into();
        let runtime = tokio::runtime::Builder::new_multi_thread().worker_threads(2).enable_all()
            .build().map_err(|_| "Unable to start networking engine.")?;
        let result = runtime.block_on(play(&mut env, &cb, uid, username, password, hd != 0));
        runtime.shutdown_timeout(Duration::from_secs(2));
        result
    }));
    if env.exception_check().unwrap_or(false) { let _ = env.exception_clear(); }
    let msg = match res { Ok(Ok(())) => "", Ok(Err(e)) => e, Err(_) => "Networking engine stopped unexpectedly." };
    env.new_string(msg).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}
