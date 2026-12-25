// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;

/** UI-independent timing for the full-screen carousel. Times use a monotonic clock. */
final class RotationPolicy {
    static final int[] INTERVALS = {5,10,15,30,60};
    static final long START_TIMEOUT_MS=20_000, STALL_TIMEOUT_MS=8_000;
    private long opened, first=-1, last=-1;
    static int validInterval(int seconds) {
        for(int value:INTERVALS) if(seconds==value)return seconds;
        return 10;
    }
    static int next(int size,int position,int direction) {
        if(size<=0)return -1;
        if(position<0 || position>=size)return direction<0?size-1:0;
        return Math.floorMod(position+(direction<0?-1:1),size);
    }
    void reset(long now) { opened=now;first=last=-1; }
    void frame(long now) { if(first<0)first=now;last=now; }
    boolean advance(long now,int interval,int size,boolean automatic) {
        if(!automatic||size<2)return false;
        if(first<0)return now-opened>=START_TIMEOUT_MS;
        return now-last>=STALL_TIMEOUT_MS || now-first>=validInterval(interval)*1000L;
    }
}
