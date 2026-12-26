package com.winlator.xserver;

import androidx.collection.ArraySet;

import java.util.Iterator;

public class ResourceIDs {
    private final ArraySet<Integer> idBases = new ArraySet<>();
    public final int idMask;

    public ResourceIDs(int maxClients) {
        int clientsBits = 32 - Integer.numberOfLeadingZeros(maxClients);
        clientsBits = Integer.bitCount(maxClients) == 1 ? clientsBits - 1 : clientsBits;
        int base = 29 - clientsBits;
        idMask = (1 << base) - 1;
        for (int i = 1; i < maxClients; i++) idBases.add(i << base);
    }

    public synchronized Integer get() {
        if (idBases.isEmpty()) return -1;
        Iterator<Integer> iter = idBases.iterator();
        int idBase = iter.next();
        iter.remove();
        return idBase;
    }

    public boolean isInInterval(int value, int idBase) {
        return (value | idMask) == (idBase | idMask);
    }

    /**
     * The longest run of ids of the client at [idBase] not in [used], which must be sorted: {first, count}. Count is
     * 0 when none is free. The base itself is never handed out.
     */
    static int[] longestFree(int idBase, int idMask, int[] used) {
        int start = idBase + 1, end = idBase + idMask;
        int bestStart = 0, bestCount = 0;
        for (int id : used) {
            if (id < start || id > end) continue;
            if (id - start > bestCount) {
                bestStart = start;
                bestCount = id - start;
            }
            start = id + 1;
        }
        if (end - start + 1 > bestCount) {
            bestStart = start;
            bestCount = end - start + 1;
        }
        return new int[]{bestStart, bestCount};
    }

    public synchronized void free(Integer idBase) {
        idBases.add(idBase);
    }
}
