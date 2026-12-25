// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Pure reconciliation logic. Nothing is persisted until an entire registry has been validated. */
final class CameraSync {
    static final int MAX_CAMERAS=12;
    static final class Camera {
        final String name,uid,user,password,rtsp,portalOrigin,serverId;
        final boolean legacy;
        boolean selected;
        Camera(String name,String uid,String user,String password,boolean selected) {
            this(name,uid,user,password,selected,"");
        }
        Camera(String name,String uid,String user,String password,boolean selected,String rtsp) {
            this(name,uid,user,password,selected,rtsp,"","",false);
        }
        Camera(String name,String uid,String user,String password,boolean selected,String rtsp,
               String portalOrigin,String serverId,boolean legacy) {
            this.name=name;this.uid=uid;this.user=user;this.password=password;this.selected=selected;
            this.rtsp=rtsp;this.portalOrigin=portalOrigin;this.serverId=serverId;this.legacy=legacy;
        }
        boolean server(){return !rtsp.isEmpty();}
        boolean managed(){return server()&&!portalOrigin.isEmpty()&&!serverId.isEmpty();}
    }
    static final class Entry {
        final String id,name,model,stream,quality;
        final int fps;
        Entry(String id,String name,String model,String stream,String quality,int fps){
            this.id=id;this.name=name;this.model=model;this.stream=stream;this.quality=quality;this.fps=fps;
        }
    }
    static String origin(String value) {
        try {
            String s=value.trim();if(!s.contains("://"))s="https://"+s;
            URI u=new URI(s);
            if(!"https".equalsIgnoreCase(u.getScheme())||u.getHost()==null||u.getRawUserInfo()!=null||
                u.getRawQuery()!=null||u.getRawFragment()!=null||!(u.getRawPath().isEmpty()||"/".equals(u.getRawPath()))||
                (u.getPort()!=-1&&(u.getPort()<1||u.getPort()>65535)))throw new IllegalArgumentException();
            return new URI("https",null,u.getHost().toLowerCase(Locale.ROOT),u.getPort()==443?-1:u.getPort(),null,null,null).toASCIIString();
        }catch(Exception e){throw new IllegalArgumentException("Invalid portal address",e);}
    }
    private static boolean token(String s){return s!=null&&s.matches("[A-Za-z0-9_-]{1,64}");}
    private static boolean name(String s,int max){
        if(s==null||s.trim().isEmpty()||s.length()>max)return false;
        for(int i=0;i<s.length();i++)if(Character.isISOControl(s.charAt(i)))return false;
        return true;
    }
    static final class Registry {
        final String origin,host;
        final int port;
        private final LinkedHashMap<String,Entry> entries;
        Registry(String base,int port,List<Entry> input){
            this.origin=CameraSync.origin(base);this.host=URI.create(origin).getHost();this.port=port;
            if(port<1||port>65535||input==null||input.size()>MAX_CAMERAS)
                throw new IllegalArgumentException("Invalid registry size or port");
            entries=new LinkedHashMap<>();HashSet<String> streams=new HashSet<>();
            for(Entry e:input){
                if(e==null||!token(e.id)||!token(e.stream)||!name(e.name,50)||!name(e.model,80)||
                    !"SD".equalsIgnoreCase(e.quality)||e.fps<1||e.fps>120||
                    entries.containsKey(e.id)||!streams.add(e.stream))
                    throw new IllegalArgumentException("Invalid or duplicate camera registry entry");
                entries.put(e.id,e);
            }
        }
        int size(){return entries.size();}
        String url(Entry e){
            try{return new URI("rtsp",null,host,port,"/"+e.stream,null,null).toASCIIString();}
            catch(Exception ex){throw new IllegalArgumentException("Invalid stream URL",ex);}
        }
    }
    private static boolean sameOrigin(Camera c,Registry r){
        if(!c.managed())return false;
        try{return origin(c.portalOrigin).equals(r.origin);}catch(IllegalArgumentException e){return false;}
    }
    private static boolean aliasName(Camera c,Entry e){
        String n=c.name.trim();
        if(n.equalsIgnoreCase(e.name.trim())||n.equalsIgnoreCase(e.model))return true;
        return (e.stream.equals("backend_test")&&n.equalsIgnoreCase("RLC-1212A"))||
            (e.stream.equals("front_yard_v08")&&n.equalsIgnoreCase("RLC-510A"))||
            (e.stream.equals("backyard_510wa")&&n.equalsIgnoreCase("RLC-510WA"));
    }
    /** V1 has no provenance. Match exact URL or a legacy stream with host/name evidence;
        leave unknown manual RTSP and unmatched legacy entries alone. */
    private static boolean legacyMatch(Camera c,Registry r,Entry e){
        if(!c.server()||c.managed())return false;
        try{
            URI u=URI.create(c.rtsp),target=URI.create(r.url(e));
            if(!"rtsp".equalsIgnoreCase(u.getScheme())||u.getHost()==null||u.getRawUserInfo()!=null||
                u.getRawQuery()!=null||u.getRawFragment()!=null||!target.getRawPath().equals(u.getRawPath()))return false;
            int p=u.getPort()==-1?554:u.getPort();
            if(u.getHost().equalsIgnoreCase(r.host)&&p==r.port)return true;
            return c.legacy&&aliasName(c,e);
        }catch(Exception ex){return false;}
    }
    private static String matchingId(Camera c,Registry r){
        if(c.managed())return sameOrigin(c,r)&&r.entries.containsKey(c.serverId)?c.serverId:null;
        for(Entry e:r.entries.values())if(legacyMatch(c,r,e))return e.id;
        return null;
    }
    static ArrayList<Camera> reconcile(List<Camera> previous,Registry r){
        if(previous==null||r==null)throw new IllegalArgumentException("Missing camera list");
        // Prefer an existing managed selection. If migrating duplicates, keep the
        // stream selected if any matching saved V1 entry was selected.
        Map<String,Boolean> selected=new LinkedHashMap<>(),managedSelected=new LinkedHashMap<>();
        for(Camera c:previous){
            String id=matchingId(c,r);
            if(id!=null){
                selected.put(id,Boolean.TRUE.equals(selected.get(id))||c.selected);
                if(sameOrigin(c,r))managedSelected.put(id,Boolean.TRUE.equals(managedSelected.get(id))||c.selected);
            }
        }
        ArrayList<Camera> next=new ArrayList<>();HashSet<String> emitted=new HashSet<>();
        for(Camera c:previous){
            String id=matchingId(c,r);
            if(id!=null){
                if(emitted.add(id)){
                    Entry e=r.entries.get(id);boolean on=managedSelected.containsKey(id)?managedSelected.get(id):selected.get(id);
                    next.add(new Camera(e.name.trim(),"","","",on,r.url(e),r.origin,id,false));
                }
            }else if(!sameOrigin(c,r)){
                next.add(c); // includes UID, manual RTSP, unknown legacy and other portals
            } // missing managed ID from this one validated registry: remove
        }
        for(Entry e:r.entries.values()){
            if(emitted.add(e.id))next.add(new Camera(e.name.trim(),"","","",true,r.url(e),r.origin,e.id,false));
        }
        if(next.size()>MAX_CAMERAS)throw new IllegalArgumentException("Camera limit reached; saved list kept");
        return next;
    }
}
