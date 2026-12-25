// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class CameraStore {
    static final class Camera {
        final String name, uid, user, password, rtsp;
        boolean selected;
        Camera(String name, String uid, String user, String password, boolean selected) {
            this(name,uid,user,password,selected,"");
        }
        Camera(String name,String uid,String user,String password,boolean selected,String rtsp) {
            this.name=name; this.uid=uid; this.user=user; this.password=password; this.selected=selected; this.rtsp=rtsp;
        }
        boolean server() { return !rtsp.isEmpty();
        }
    }
    private final SharedPreferences prefs;
    private static final String KEY = "viewer-cameras-v1";
    CameraStore(Context context) { prefs = context.getSharedPreferences("viewer", Context.MODE_PRIVATE); }
    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (ks.containsAlias(KEY)) return (SecretKey)ks.getKey(KEY, null);
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY,
            KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    ArrayList<Camera> load() throws Exception {
        ArrayList<Camera> list = new ArrayList<>();
        String encrypted = prefs.getString("cameras", null);
        if (encrypted == null) return list;
        byte[] all = Base64.decode(encrypted, Base64.NO_WRAP);
        if (all.length < 28) throw new IllegalStateException("Invalid store");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
        JSONArray json = new JSONArray(new String(cipher.doFinal(all,12,all.length-12),StandardCharsets.UTF_8));
        for (int i=0;i<json.length();i++) {
            JSONObject o=json.getJSONObject(i);
            list.add(new Camera(o.getString("name"),o.getString("uid"),o.getString("user"),o.getString("password"),o.optBoolean("selected",true),o.optString("rtsp","")));
        }
        return list;
    }
    boolean save(ArrayList<Camera> list, int count) {
        try {
            JSONArray json=new JSONArray();
            for (Camera c:list) {
                JSONObject o=new JSONObject(); o.put("name",c.name); o.put("uid",c.uid);
                o.put("user",c.user); o.put("password",c.password); o.put("selected",c.selected); o.put("rtsp",c.rtsp); json.put(o);
            }
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE,key());
            byte[] enc=cipher.doFinal(json.toString().getBytes(StandardCharsets.UTF_8));
            byte[] iv=cipher.getIV(); if(iv.length!=12) return false;
            byte[] all=new byte[iv.length+enc.length];
            System.arraycopy(iv,0,all,0,iv.length); System.arraycopy(enc,0,all,iv.length,enc.length);
            return prefs.edit().putString("cameras",Base64.encodeToString(all,Base64.NO_WRAP)).putInt("count",count).commit();
        } catch(Exception e) { return false; }
    }
    int count() { return Math.max(1,Math.min(12,prefs.getInt("count",1))); }
}
