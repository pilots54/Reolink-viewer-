// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;
import java.util.Collections;
import java.util.List;
final class LayoutOrder {
    static <T> void swap(List<T> cameras,List<Integer> selected,int from,int to){
        if(from<0||to<0||from>=selected.size()||to>=selected.size())throw new IllegalArgumentException("Invalid position");
        Collections.swap(cameras,selected.get(from),selected.get(to));
    }
}
