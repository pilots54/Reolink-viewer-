// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;
public final class BufferingStatsTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        BufferingStats b=new BufferingStats();
        check(!b.shouldShow(5000)&&b.events()==0,"startup inactive");
        check(b.begin(0),"first episode");
        check(!b.begin(100),"duplicate state does not reset");
        check(!b.shouldShow(1999),"short buffer suppressed");
        b.end(1999);
        check(!b.shouldShow(2000)&&b.totalMs(2000)==1999,"cancelled notice");
        check(b.begin(3000),"next episode");
        check(!b.shouldShow(4999)&&b.shouldShow(5000),"two second threshold");
        check(b.events()==2&&b.totalMs(5000)==3999,"active duration included");
        b.end(5100);b.end(6000);
        check(!b.active()&&b.totalMs(9000)==4099,"end idempotent");
        check(b.begin(10000)&&!b.shouldShow(10001),"retry episode independent");
        System.out.println("PASS: buffering notice threshold and diagnostics");
    }
}
