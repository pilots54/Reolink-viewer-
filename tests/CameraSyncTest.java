// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;
import java.util.*;
final class CameraSyncTest {
    private static final String ORIGIN="https://portal.example.test";
    private static CameraSync.Entry entry(String id,String name,String stream){
        return new CameraSync.Entry(id,name,"RLC-510WA",stream,"SD",10);
    }
    private static CameraSync.Registry registry(int port,CameraSync.Entry... e){
        return new CameraSync.Registry(ORIGIN,port,Arrays.asList(e));
    }
    private static CameraSync.Camera legacy(String name,String url,boolean selected){
        return new CameraSync.Camera(name,"","","",selected,url,"","",true);
    }
    private static void check(boolean v,String message){if(!v)throw new AssertionError(message);}
    private static void reject(Runnable r,String message){
        try{r.run();}catch(IllegalArgumentException e){return;}throw new AssertionError(message);
    }
    public static void main(String[] args){
        CameraSync.Camera uid=new CameraSync.Camera("Manual UID","UID","user","password",false);
        CameraSync.Camera manual=new CameraSync.Camera("Manual RTSP","","","",true,"rtsp://other.example.test:8554/shared_stream");
        CameraSync.Camera unknown=legacy("Unmatched old stream","rtsp://192.0.2.1:8554/unknown",false);
        CameraSync.Camera legacyIp=legacy("Back Yard","rtsp://192.0.2.1:8554/shared_stream",false);
        CameraSync.Camera legacyHost=legacy("Back Yard","rtsp://portal.example.test:8554/shared_stream",true);
        CameraSync.Entry backyard=entry("backyard","Back Yard","shared_stream");
        CameraSync.Entry porch=entry("porch","Porch","porch");
        List<CameraSync.Camera> old=Arrays.asList(uid,legacyIp,manual,legacyHost,unknown);
        ArrayList<CameraSync.Camera> migrated=CameraSync.reconcile(old,registry(8554,backyard,porch));
        check(migrated.size()==5,"aliases merged and new camera added");
        check(migrated.get(0)==uid&&migrated.get(2)==manual&&migrated.get(3)==unknown,"manual and unknown entries preserved in order");
        CameraSync.Camera back=migrated.get(1);
        check(back.managed()&&back.serverId.equals("backyard")&&back.selected,"migrated stable ID and selected union");
        check(back.rtsp.equals("rtsp://portal.example.test:8554/shared_stream"),"canonical RTSP URL");
        check(uid.password.equals("password")&&!uid.selected,"manual UID settings preserved");
        back.selected=false;
        CameraSync.Entry renamed=entry("backyard","Renamed","new_stream");
        ArrayList<CameraSync.Camera> updated=CameraSync.reconcile(migrated,registry(8555,renamed));
        check(updated.size()==4,"removed managed ID, retain unrelated entries");
        check(updated.get(1).name.equals("Renamed")&&updated.get(1).rtsp.endsWith(":8555/new_stream")&&!updated.get(1).selected,"ID follows rename, path and port, retains selection");
        check(CameraSync.reconcile(updated,registry(8555,renamed)).size()==4,"repeat sync idempotent");
        check(CameraSync.reconcile(updated,registry(8555)).size()==3,"validated empty response removes only managed IDs");
        CameraSync.Registry other=new CameraSync.Registry("https://other.example.test",8554,Collections.emptyList());
        check(CameraSync.reconcile(updated,other).size()==4,"other portal cannot remove existing managed entries");
        check(CameraSync.origin("HTTPS://PORTAL.EXAMPLE.TEST:443/").equals(ORIGIN),"origin normalization");
        reject(()->registry(8554,backyard,entry("backyard","Duplicate","different")),"duplicate ID accepted");
        reject(()->registry(8554,backyard,entry("duplicate","Duplicate","shared_stream")),"duplicate stream accepted");
        reject(()->registry(8554,entry("invalid/id","Bad","stream")),"invalid ID accepted");
        reject(()->registry(8554,entry("ok","Bad","../stream")),"invalid stream accepted");
        reject(()->registry(8554,new CameraSync.Entry("id","Bad SD","RLC-1212A","stream","HD",10)),"HD registry accepted");
        reject(()->registry(8554,new CameraSync.Entry("id","Bad FPS","RLC-510WA","stream","SD",0)),"bad fps accepted");
        reject(()->registry(8554,new CameraSync.Entry("id","","RLC-510WA","stream","SD",10)),"bad name accepted");
        reject(()->CameraSync.reconcile(updated,null),"failed sync must not be treated as empty");
        check(updated.size()==4&&!updated.get(1).selected,"invalid sync left old list unchanged");
        List<CameraSync.Camera> full=new ArrayList<>();
        for(int i=0;i<12;i++)full.add(new CameraSync.Camera("UID "+i,"uid"+i,"user","secret",false));
        reject(()->CameraSync.reconcile(full,registry(8554,backyard)),"capacity overflow should reject entire sync");
        check(full.size()==12,"capacity error left old list unchanged");
        CameraSync.Camera preset=legacy("RLC-1212A","rtsp://192.0.2.2:8554/backend_test",false);
        CameraSync.Entry window=new CameraSync.Entry("1212a","Back Window","RLC-1212A","backend_test","SD",10);
        check(CameraSync.reconcile(Arrays.asList(preset),registry(8554,window)).size()==1,"legacy built-in preset migrated");
        System.out.println("CameraSync tests passed: legacy migration, IDs, renames, removal, offline safety, capacity and SD.");
    }
}
