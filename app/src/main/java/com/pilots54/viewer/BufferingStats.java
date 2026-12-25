// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;

/** Post-first-frame buffering episodes, using a monotonic clock. */
final class BufferingStats {
    static final long NOTICE_MS=2000;
    private long since=-1, completedMs;
    private int events;
    boolean begin(long now){
        if(active())return false;
        since=now;events++;return true;
    }
    void end(long now){
        if(!active())return;
        completedMs+=currentMs(now);since=-1;
    }
    boolean active(){return since>=0;}
    int events(){return events;}
    long currentMs(long now){return active()?Math.max(0,now-since):0;}
    long totalMs(long now){return completedMs+currentMs(now);}
    boolean shouldShow(long now){return active()&&currentMs(now)>=NOTICE_MS;}
}
