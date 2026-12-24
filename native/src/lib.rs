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
fn stream_info(env: &mut JNIEnv<'_>, cb: &JObject<'_>, w: i32, h: i32, fps: i32) {
    let _ = env.call_method(cb, "onNativeStreamInfo", "(III)V", &[JValue::Int(w), JValue::Int(h), JValue::Int(fps)]);
}
fn media_error(env: &mut JNIEnv<'_>, cb: &JObject<'_>) {
    let _ = env.call_method(cb, "onNativeMediaError", "()V", &[]);
}
fn key_time(env: &mut JNIEnv<'_>, cb: &JObject<'_>, epoch: u32) {
    if epoch > 0 { let _ = env.call_method(cb, "onNativeKeyTime", "(J)V", &[JValue::Long(epoch as i64)]); }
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
async fn play(env: &mut JNIEnv<'_>, cb: &JObject<'_>, uid: String, username: String, password: String, hd: bool, prefer_direct: bool)
    -> Result<(), &'static str> {
    status(env, cb, "Finding camera by UID…");
    let mut options = BcCameraOpt {
        name: "Viewer camera".to_string(), channel_id: 0, addrs: vec![],
        port: None, uid: Some(uid), protocol: ConnectionProtocol::Udp,
        discovery: DiscoveryMethods::Relay, max_discovery_retries: 5,
        credentials: Credentials { username, password: Some(password) }, debug: false,
    };
    // Prefer a direct UID path briefly. The Remote discovery policy allows
    // direct local/remote connections only, not relayed traffic.
    let direct = if prefer_direct {
        options.discovery = DiscoveryMethods::Remote;
        options.max_discovery_retries = 2;
        status(env, cb, "Trying direct UID…");
        match tokio::time::timeout(Duration::from_secs(8), BcCamera::new(&options)).await {
            Ok(Ok(cam)) => Some(cam),
            _ => None,
        }
    } else { None };
    let cam = if let Some(cam) = direct {
        connection_mode(env, cb, "Direct UID");
        cam
    } else {
        if !active(env, cb) { return Ok(()); }
        options.discovery = DiscoveryMethods::Relay;
        options.max_discovery_retries = 5;
        status(env, cb, "Trying automatic UID…");
        let cam = tokio::time::timeout(Duration::from_secs(35), BcCamera::new(&options))
            .await.map_err(|_| "UID lookup timed out. Check UID, internet and camera availability.")?
            .map_err(|_| "UID connection failed. Check UID and network access.")?;
        connection_mode(env, cb, "Auto UID");
        cam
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
        let mut stream = tokio::time::timeout(Duration::from_secs(20), cam.start_video(stream_kind, 24, false))
            .await.map_err(|_| "Video request timed out.")?
            .map_err(|_| "Camera refused live video. Try the low-bandwidth stream.")?;
        let mut w = if hd {1920} else {640};
        let mut h = if hd {1080} else {360};
        let mut last_video = Instant::now();
        let mut got_video = false;
        let mut got_key = false;
        let opened = Instant::now();
        let result = loop {
            if !active(env, cb) { break Ok(()); }
            if !got_key && opened.elapsed() > Duration::from_secs(15) { break Err("No video keyframe received. Reconnect to retry."); }
            if last_video.elapsed() > Duration::from_secs(if got_video { 6 } else { 15 }) { break Err("No video received. Reconnect to retry."); }
            let packet = match tokio::time::timeout(Duration::from_millis(750), stream.get_data()).await {
                Err(_) => continue,
                Ok(Ok(Ok(packet))) => packet,
                Ok(Ok(Err(_))) => { media_error(env, cb); continue; },
                Ok(Err(_)) => break Err("Camera disconnected. Reconnect to retry."),
            };
            match packet {
                BcMedia::InfoV1(info) => { w = info.video_width as i32; h = info.video_height as i32; stream_info(env, cb, w, h, info.fps as i32); },
                BcMedia::InfoV2(info) => { w = info.video_width as i32; h = info.video_height as i32; stream_info(env, cb, w, h, info.fps as i32); },
                BcMedia::Iframe(f) => {
                    got_key = true;
                    last_video = Instant::now();
                    got_video = true;
                    if let Some(epoch) = f.time { key_time(env, cb, epoch); }
                    if !frame(env, cb, &f.data, w, h, f.video_type, true, f.microseconds) { break Ok(()); }
                },
                BcMedia::Pframe(f) => {
                    last_video = Instant::now();
                    got_video = true;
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
    username: JString<'local>, password: JString<'local>, hd: jboolean, prefer_direct: jboolean
) -> jstring {
    let res = catch_unwind(AssertUnwindSafe(|| -> Result<(), &'static str> {
        let uid: String = env.get_string(&uid).map_err(|_| "Invalid UID.")?.into();
        let username: String = env.get_string(&username).map_err(|_| "Invalid username.")?.into();
        let password: String = env.get_string(&password).map_err(|_| "Invalid password.")?.into();
        let runtime = tokio::runtime::Builder::new_multi_thread().worker_threads(2).enable_all()
            .build().map_err(|_| "Unable to start networking engine.")?;
        let result = runtime.block_on(play(&mut env, &cb, uid, username, password, hd != 0, prefer_direct != 0));
        runtime.shutdown_timeout(Duration::from_secs(2));
        result
    }));
    if env.exception_check().unwrap_or(false) { let _ = env.exception_clear(); }
    let msg = match res { Ok(Ok(())) => "", Ok(Err(e)) => e, Err(_) => "Networking engine stopped unexpectedly." };
    env.new_string(msg).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

