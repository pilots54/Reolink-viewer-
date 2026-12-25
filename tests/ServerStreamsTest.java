package com.pilots54.viewer;
public final class ServerStreamsTest {
    public static void main(String[] args){
        String[] urls=ServerStreams.presets("100.64.0.1","8554");
        if(urls.length!=3||!urls[0].equals("rtsp://100.64.0.1:8554/backend_test")||
           !urls[1].endsWith("/front_yard_v08")||!urls[2].endsWith("/backyard_510wa"))throw new AssertionError("presets");
        if(!ServerStreams.valid("rtsp://server.example:8554/camera")||ServerStreams.valid("http://server/camera")||
           ServerStreams.valid("rtsp://server:65536/camera")||ServerStreams.valid("rtsp://server")||
           ServerStreams.valid("rtsp://user:password@server/camera"))throw new AssertionError("validation");
        for(String bad:new String[]{"http://host","host/path","host:25","host@other",""}){
            try{ServerStreams.presets(bad,"8554");throw new AssertionError("accepted "+bad);}catch(IllegalArgumentException expected){}
        }
        System.out.println("Server stream URL tests passed");
    }
}
