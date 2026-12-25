// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;

import java.net.URI;

final class ServerStreams {
    private ServerStreams() {}
    private static final String[] PATHS={"backend_test","front_yard_v08","backyard_510wa"};

    static boolean valid(String value) {
        try {
            URI u=new URI(value);
            return "rtsp".equals(u.getScheme()) && u.getHost()!=null && u.getRawUserInfo()==null
                && (u.getPort()==-1 || (u.getPort()>0 && u.getPort()<=65535))
                && u.getRawPath()!=null && u.getRawPath().length()>1 && u.getRawFragment()==null;
        } catch(Exception e){return false;}
    }
    static String[] presets(String host,String portText) {
        host=host.trim();
        if(!host.matches("[A-Za-z0-9.-]+"))throw new IllegalArgumentException("Invalid host");
        int port;
        try{port=Integer.parseInt(portText.trim());}catch(NumberFormatException e){throw new IllegalArgumentException("Invalid port");}
        if(port<1||port>65535)throw new IllegalArgumentException("Invalid port");
        String[] result=new String[PATHS.length];
        for(int i=0;i<PATHS.length;i++){
            result[i]="rtsp://"+host+":"+port+"/"+PATHS[i];
            if(!valid(result[i]))throw new IllegalArgumentException("Invalid RTSP address");
        }
        return result;
    }
}
