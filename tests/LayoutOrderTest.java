package com.pilots54.viewer;
import java.util.*;
public class LayoutOrderTest {
    public static void main(String[] args){
        List<String> list=new ArrayList<>(Arrays.asList("a","hidden","b","c","d","e","f"));
        List<Integer> selected=Arrays.asList(0,2,3,4,5,6);
        LayoutOrder.swap(list,selected,0,5);
        if(!list.equals(Arrays.asList("f","hidden","b","c","d","e","a")))throw new AssertionError();
        LayoutOrder.swap(list,selected,0,5);
        if(!list.equals(Arrays.asList("a","hidden","b","c","d","e","f")))throw new AssertionError();
        try{LayoutOrder.swap(list,selected,0,6);throw new AssertionError();}catch(IllegalArgumentException expected){}
        System.out.println("Layout ordering tests passed");
    }
}
