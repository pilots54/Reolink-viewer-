// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;

/** Relative receive lag. Prefer camera I-frame epoch time when believable,
 * otherwise estimate growth from unsigned source PTS. Neither is absolute
 * end-to-end latency; clocks may differ. A sustained change triggers a refresh. */
final class LiveLag {
    private long lastPts=-1, baseArrivalUs, advanceUs, minOffsetUs, slowSinceUs=-1;
    private long lastKeyUs=-1, minKeyAgeMs=Long.MAX_VALUE, keyGrowthMs=-1, keyAgeMs=-1;
    private int goodSamples, slowKeys;
    synchronized void reset(){
        lastPts=-1; baseArrivalUs=0;advanceUs=0;minOffsetUs=0;slowSinceUs=-1;
        lastKeyUs=-1; minKeyAgeMs=Long.MAX_VALUE;keyGrowthMs=-1;keyAgeMs=-1;goodSamples=0;slowKeys=0;
    }
    synchronized void key(long epochSeconds,long wallMs,long arrivalUs){
        if(epochSeconds<=0)return;
        long age=wallMs-epochSeconds*1000L;
        if(age < -120_000L || age > 120_000L)return;
        lastKeyUs=arrivalUs;keyAgeMs=age;
        minKeyAgeMs=Math.min(minKeyAgeMs,age);
        keyGrowthMs=Math.max(0,age-minKeyAgeMs);
        slowKeys=keyGrowthMs>=3000?slowKeys+1:0;
    }
    synchronized long sample(long pts,long arrivalUs){
        if(lastPts<0){lastPts=pts;baseArrivalUs=arrivalUs;return 0;}
        long delta=(pts-lastPts)&0xffffffffL;lastPts=pts;
        if(delta==0)return 0;
        if(delta>5_000_000L){
            baseArrivalUs=arrivalUs;advanceUs=0;minOffsetUs=0;goodSamples=0;slowSinceUs=-1;return 0;
        }
        advanceUs+=delta;goodSamples++;
        long offset=arrivalUs-baseArrivalUs-advanceUs;
        minOffsetUs=Math.min(minOffsetUs,offset);
        long growth=offset-minOffsetUs;
        if(goodSamples>=12&&growth>=3_500_000L){if(slowSinceUs<0)slowSinceUs=arrivalUs;}
        else slowSinceUs=-1;
        return delta;
    }
    private boolean freshKey(long nowUs){return lastKeyUs>=0&&nowUs-lastKeyUs<10_000_000L;}
    synchronized long growthMs(long nowUs){
        if(freshKey(nowUs))return keyGrowthMs;
        if(goodSamples<12)return -1;
        return Math.max(0,(nowUs-baseArrivalUs-advanceUs-minOffsetUs)/1000L);
    }
    synchronized long ageMs(long nowUs){return freshKey(nowUs)?keyAgeMs:Long.MIN_VALUE;}
    synchronized boolean shouldRefresh(long nowUs){
        if(freshKey(nowUs))return slowKeys>=2;
        return slowSinceUs>=0&&nowUs-slowSinceUs>=2_500_000L;
    }
}
