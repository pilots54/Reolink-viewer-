package com.pilots54.viewer;
public final class RecoveryPolicyTest {
    private static void check(boolean o){if(!o)throw new AssertionError();}
    public static void main(String[] args){
        check(RecoveryPolicy.retry(false,99,false,"Camera disconnected. Reconnect to retry."));
        check(RecoveryPolicy.retry(true,1,true,""));
        check(!RecoveryPolicy.retry(true,2,true,""));
        check(!RecoveryPolicy.retry(false,0,false,"Camera sign-in failed. Check device username and password."));
        check(RecoveryPolicy.delayMs(1)==1000 && RecoveryPolicy.delayMs(99)==15000);
        System.out.println("Recovery policy tests passed");
    }
}
