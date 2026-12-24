package com.pilots54.viewer;
public final class LiveLagTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        LiveLag lag=new LiveLag();
        for(int i=0;i<120;i++)lag.sample(i*100_000L,i*100_000L);
        check(!lag.shouldRefresh(11_900_000L),"normal 10 FPS must not refresh");
        lag.reset();
        for(int i=0;i<80;i++)lag.sample(i*100_000L,i*200_000L);
        check(lag.shouldRefresh(15_800_000L),"sustained growth triggers refresh");
        lag.reset();
        check(lag.sample(0xfffffff0L,0)==0,"init");
        check(lag.sample(0x20L,48)==48,"unsigned rollover");
        long epoch=1_700_000_000L;
        lag.reset();
        lag.key(epoch,epoch*1000+1000,0);
        lag.key(epoch+2,(epoch+2)*1000+5000,6_000_000);
        check(!lag.shouldRefresh(6_000_000),"a single delayed key is insufficient");
        lag.key(epoch+4,(epoch+4)*1000+6000,9_000_000);
        check(lag.shouldRefresh(9_000_000),"two delayed epoch keys trigger refresh");
        check(lag.growthMs(9_000_000)==5000,"growth is relative to best observed age");
        check(lag.ageMs(9_500_000)==500,"key age measures monotonic time since arrival");
        lag.reset();
        lag.key(epoch,epoch*1000+500_000,0);
        check(lag.ageMs(0)==Long.MIN_VALUE,"invalid clock is ignored");
        System.out.println("Live lag tests passed");
    }
}
