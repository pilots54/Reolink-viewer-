// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;

import java.util.ArrayDeque;

/** Small nonblocking handoff between UID reception and decoder. A lost reference
 * frame invalidates its dependent frames; resume only on a fresh I frame. */
final class LiveQueue {
    static final int MAX_FRAMES = 24;
    static final long MAX_AGE_NS = 900_000_000L;
    static final int MAX_BYTES = 8 * 1024 * 1024;
    static final class Frame {
        final byte[] data; final int width, height, codec; final boolean key, reset;
        final long receivedNs;
        Frame(byte[] d,int w,int h,int c,boolean k,boolean reset,long time) {
            data=d;width=w;height=h;codec=c;key=k;this.reset=reset;receivedNs=time;
        }
    }
    private final ArrayDeque<Frame> queue = new ArrayDeque<>();
    private boolean needKey = true;
    private boolean closed = false;
    private int drops = 0, queuedBytes = 0;
    synchronized void offer(byte[] data,int w,int h,int codec,boolean key,long now) {
        if (closed) return;
        if (data.length > MAX_BYTES) { reset(); drops++; return; }
        if (queue.size()>=MAX_FRAMES || queuedBytes+data.length>MAX_BYTES || (!queue.isEmpty() && now-queue.peekFirst().receivedNs>MAX_AGE_NS)) {
            drops+=queue.size(); queue.clear(); queuedBytes=0; needKey=true;
        }
        if (needKey && !key) { drops++; return; }
        boolean reset=needKey;
        needKey=false;
        queue.addLast(new Frame(data,w,h,codec,key,reset,now));
        queuedBytes+=data.length;
        notifyAll();
    }
    synchronized Frame poll(long now) {
        if(!queue.isEmpty() && now-queue.peekFirst().receivedNs>MAX_AGE_NS) {
            // Preserve a sufficiently recent keyframe and its dependents if present.
            Frame latestKey=null;
            for(Frame frame:queue) if(frame.key && now-frame.receivedNs<=MAX_AGE_NS) latestKey=frame;
            if(latestKey==null){ drops+=queue.size();queue.clear(); queuedBytes=0;needKey=true;return null; }
            while(queue.peekFirst()!=latestKey){queuedBytes-=queue.removeFirst().data.length;drops++;}
            queue.removeFirst();
            queue.addFirst(new Frame(latestKey.data,latestKey.width,latestKey.height,latestKey.codec,true,true,latestKey.receivedNs));
        }
        Frame result=queue.pollFirst();
        if(result!=null)queuedBytes-=result.data.length;
        return result;
    }
    synchronized void waitForData(long millis) throws InterruptedException {
        if(queue.isEmpty() && !closed) wait(millis);
    }
    synchronized void reset() {
        drops+=queue.size();queue.clear(); queuedBytes=0;needKey=true;notifyAll();
    }
    synchronized int takeDrops(){int result=drops;drops=0;return result;}
    synchronized void close(){closed=true;queue.clear(); queuedBytes=0;notifyAll();}
}

