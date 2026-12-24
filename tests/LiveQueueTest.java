package com.pilots54.viewer;
public final class LiveQueueTest {
    private static void check(boolean ok,String text){if(!ok) throw new AssertionError(text);}
    private static void offer(LiveQueue q,boolean key,long time){q.offer(new byte[]{1},640,360,264,key,time);}
    public static void main(String[] args) {
        LiveQueue q=new LiveQueue(); long t=1_000_000_000L;
        offer(q,false,t);check(q.poll(t)==null,"must wait for first keyframe");
        offer(q,true,t);check(q.poll(t).reset,"keyframe starts decoder");
        offer(q,false,t+10);check(!q.poll(t+10).reset,"dependent frames continue normally");
        for(int i=0;i<LiveQueue.MAX_FRAMES;i++)offer(q,false,t+20+i);
        offer(q,false,t+100);check(q.poll(t+100)==null,"overloaded queue must drop dependent frames");
        offer(q,true,t+150);check(q.poll(t+150).reset,"overload restarts at a keyframe");
        offer(q,false,t+200);check(q.poll(t+LiveQueue.MAX_AGE_NS+201)==null,"stale frames dropped");
        offer(q,false,t+LiveQueue.MAX_AGE_NS+300);check(q.poll(t+LiveQueue.MAX_AGE_NS+300)==null,"wait for clean keyframe");
        long fresh=t+LiveQueue.MAX_AGE_NS+301;offer(q,true,fresh);check(q.poll(fresh).reset,"resume fresh keyframe");
        q.reset();offer(q,true,fresh+100);check(q.poll(fresh+100).reset,"explicit decoder reset");
        q.reset();
        q.offer(new byte[LiveQueue.MAX_BYTES],640,360,264,true,fresh+150);
        q.offer(new byte[]{1},640,360,264,false,fresh+151);
        check(q.poll(fresh+151)==null,"memory cap resets dependent frames");
        offer(q,true,fresh+152);check(q.poll(fresh+152).reset,"memory-cap recovery on keyframe");
        q.close();offer(q,true,fresh+200);check(q.poll(fresh+200)==null,"closed queue must ignore frames");
        System.out.println("Low-latency queue tests passed");
    }
}

