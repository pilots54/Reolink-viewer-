package com.pilots54.viewer;
/** Stay live in SD through transient failures, but never loop bad credentials. */
final class RecoveryPolicy {
    static boolean retry(boolean hd,int attempts,boolean refresh,String result) {
        if(hd && attempts>=2)return false;
        if(refresh || result==null || result.isEmpty())return true;
        return result.contains("No video") || result.contains("disconnected") ||
            result.contains("UID connection failed") || result.contains("UID lookup timed out") ||
            result.contains("Video request timed out") || result.contains("sign-in timed out") ||
            result.contains("Networking engine stopped unexpectedly");
    }
    static long delayMs(int attempts){return Math.min(15000L,1000L << Math.min(4,Math.max(0,attempts-1)));}
}
