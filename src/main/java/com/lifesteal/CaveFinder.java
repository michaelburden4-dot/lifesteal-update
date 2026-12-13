package com.lifesteal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Walking-only search used by the Chapter 1 miners. It never digs: it flood-fills the places a player could actually
 * walk to (steps up of 1 block, drops of up to 3 blocks, no liquid, nothing that hurts) starting at the bot and
 * reports either
 *   - the nearest ore that is exposed to open air (a wall of a cave, a ravine, a hillside...) with the walk to it, or
 *   - if there is no such ore, the best underground spot that has not been visited yet (so the bot keeps walking
 *     deeper into a cave system it found), or
 *   - nothing (the caller then goes looking for a cave entrance on the surface).
 *
 * This class has no Minecraft types in it on purpose, so it can be tested on its own.
 */
final class CaveFinder {
    private CaveFinder() {}

    /** What the search needs to know about the world. All coordinates are block coordinates; "y" is the feet cell. */
    interface Terrain {
        /** A body can be inside this block (no collision, no liquid, nothing harmful). */
        boolean passable(int x, int y, int z);

        /** Solid and safe to stand on (full collision, no liquid, nothing harmful). */
        boolean floor(int x, int y, int z);

        /** Is the column loaded and inside the area the bot is allowed to roam? */
        boolean allowed(int x, int z);

        /** 0 if the block is not an ore the bot wants (or can mine), otherwise a cost multiplier (1 = best). */
        double ore(int x, int y, int z);

        /** True if there is rock overhead, i.e. this spot is in a cave and not out in the open. */
        boolean roofed(int x, int y, int z);

        /** Has the bot already been around here (coarse cells)? */
        boolean visited(int x, int y, int z);
    }

    enum Kind { ORE, CAVE, NONE }

    /**
     * @param path   cells to walk through in order (the start cell is not included); empty if already there
     * @param ore    for ORE: the ore block {x, y, z}
     * @param closed for NONE: the whole reachable area was searched (nothing is left to explore on foot)
     */
    record Result(Kind kind, List<int[]> path, int[] ore, boolean closed) {}

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | ((y + 2048) & 0xFFF);
    }

    static Result search(Terrain t, int sx, int sy, int sz, int radius, int maxNodes, int goalY) {
        int[] X = new int[maxNodes], Y = new int[maxNodes], Z = new int[maxNodes], PAR = new int[maxNodes], D = new int[maxNodes];
        Map<Long, Integer> seen = new HashMap<>();
        int n = 0;
        X[0] = sx; Y[0] = sy; Z[0] = sz; PAR[0] = -1; D[0] = 0;
        seen.put(key(sx, sy, sz), 0);
        n = 1;

        double bestCost = Double.MAX_VALUE;
        int bestNode = -1;
        int[] bestOre = null;
        int head = 0;
        boolean capped = false;

        while (head < n) {
            int i = head++;
            int x = X[i], y = Y[i], z = Z[i], d = D[i];
            if ((d + 1) >= bestCost) break; // every ore weight is >= 1, so nothing further out can beat the best one

            // ores within arm's reach of this standing spot: the 4 walls from the feet up to one block over the head, and the
            // block straight above the head
            for (int[] dir : DIRS) {
                for (int h = 0; h <= 2; h++) {
                    double w = t.ore(x + dir[0], y + h, z + dir[1]);
                    if (w > 0 && (d + 1) * w < bestCost) {
                        bestCost = (d + 1) * w;
                        bestNode = i;
                        bestOre = new int[]{x + dir[0], y + h, z + dir[1]};
                    }
                }
            }
            double up = t.ore(x, y + 2, z);
            if (up > 0 && (d + 1) * up < bestCost) {
                bestCost = (d + 1) * up;
                bestNode = i;
                bestOre = new int[]{x, y + 2, z};
            }

            // expand
            for (int[] dir : DIRS) {
                int nx = x + dir[0], nz = z + dir[1];
                if (Math.abs(nx - sx) > radius || Math.abs(nz - sz) > radius) continue;
                if (!t.allowed(nx, nz)) continue;
                int ny = Integer.MIN_VALUE;
                if (t.passable(nx, y, nz) && t.passable(nx, y + 1, nz)) {
                    // walk on, falling up to 3 blocks if the ground ends
                    for (int k = 0; k <= 3; k++) {
                        int yy = y - k;
                        if (k > 0 && !t.passable(nx, yy, nz)) break;
                        if (t.floor(nx, yy - 1, nz)) { ny = yy; break; }
                    }
                } else if (t.floor(nx, y, nz) && t.passable(nx, y + 1, nz) && t.passable(nx, y + 2, nz)
                        && t.passable(x, y + 2, z)) {
                    ny = y + 1; // a one block step up (jump)
                }
                if (ny == Integer.MIN_VALUE) continue;
                long kk = key(nx, ny, nz);
                if (seen.containsKey(kk)) continue;
                if (n >= maxNodes) { capped = true; continue; }
                X[n] = nx; Y[n] = ny; Z[n] = nz; PAR[n] = i; D[n] = d + 1;
                seen.put(kk, n);
                n++;
            }
        }

        if (bestNode >= 0) return new Result(Kind.ORE, pathTo(bestNode, X, Y, Z, PAR), bestOre, false);

        // no ore in reach: head for the most promising unvisited cave spot
        final int total = n;
        final double[] score = new double[total];
        Integer[] order = new Integer[total];
        int cands = 0;
        for (int i = 0; i < total; i++) {
            if (D[i] < 4 || t.visited(X[i], Y[i], Z[i])) { score[i] = Double.MAX_VALUE; continue; }
            score[i] = D[i] * 0.3 + Math.abs(Y[i] - goalY) * 0.6;
            order[cands++] = i;
        }
        Integer[] sorted = Arrays.copyOf(order, cands);
        Arrays.sort(sorted, Comparator.comparingDouble(a -> score[a]));
        int checks = 0;
        for (Integer i : sorted) {
            if (checks++ >= 40) break;
            if (t.roofed(X[i], Y[i], Z[i])) {
                return new Result(Kind.CAVE, pathTo(i, X, Y, Z, PAR), null, false);
            }
        }
        boolean closed = !capped && head >= n;
        return new Result(Kind.NONE, List.of(), null, closed);
    }

    private static List<int[]> pathTo(int node, int[] X, int[] Y, int[] Z, int[] PAR) {
        ArrayList<int[]> rev = new ArrayList<>();
        for (int i = node; i > 0; i = PAR[i]) rev.add(new int[]{X[i], Y[i], Z[i]});
        java.util.Collections.reverse(rev);
        return rev;
    }
}
