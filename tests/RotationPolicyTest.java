package com.pilots54.viewer;

public class RotationPolicyTest {
    private static void check(boolean state){if(!state)throw new AssertionError();}
    public static void main(String[] args){
        RotationPolicy r=new RotationPolicy();
        check(RotationPolicy.validInterval(30)==30);check(RotationPolicy.validInterval(99)==10);
        check(RotationPolicy.next(5,4,1)==0);check(RotationPolicy.next(5,0,-1)==4);
        check(RotationPolicy.next(5,-1,1)==0);check(RotationPolicy.next(5,-1,-1)==4);
        check(RotationPolicy.next(0,0,1)==-1);
        r.reset(1000);check(!r.advance(20999,5,5,true));check(r.advance(21000,5,5,true));
        check(!r.advance(22000,5,1,true));check(!r.advance(22000,5,5,false));
        r.reset(1000);r.frame(3000);r.frame(7900);
        check(!r.advance(7999,5,5,true));check(r.advance(8000,5,5,true));
        r.reset(1000);r.frame(3000);check(!r.advance(10999,60,5,true));check(r.advance(11000,60,5,true));
        r.reset(11000);check(!r.advance(11001,5,5,true));
        System.out.println("Rotation timing and wraparound tests passed");
    }
}
