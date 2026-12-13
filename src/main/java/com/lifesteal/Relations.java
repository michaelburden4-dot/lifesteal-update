package com.lifesteal;

import java.util.Locale;

/**
 * The aggression / friendliness meter between any two players (bots and the human). One number from -100 (sworn
 * enemies) to +100 (best friends) per pair, saved with the world so grudges and friendships survive restarts.
 * Pairs nobody has touched yet get a small deterministic starting value (-10..+10) derived from their names.
 */
final class Relations {
    private Relations() {}

    static final int MIN = -100, MAX = 100;
    /** At or below this a bot attacks on sight. */
    static final int HOSTILE = -40;
    /** At or above this a bot counts you as a friend. */
    static final int FRIENDLY = 40;

    static String key(String a, String b) {
        String x = a.toLowerCase(Locale.ROOT), y = b.toLowerCase(Locale.ROOT);
        return x.compareTo(y) <= 0 ? x + "|" + y : y + "|" + x;
    }

    static int get(LifestealState s, String a, String b) {
        String k = key(a, b);
        Integer v = s.relations.get(k);
        if (v != null) return v;
        return Math.floorMod(k.hashCode(), 21) - 10;
    }

    static int set(LifestealState s, String a, String b, int value) {
        int v = Math.max(MIN, Math.min(MAX, value));
        s.relations.put(key(a, b), v);
        s.markDirty();
        return v;
    }

    static int add(LifestealState s, String a, String b, int delta) {
        return set(s, a, b, get(s, a, b) + delta);
    }

    static void setIfAbsent(LifestealState s, String a, String b, int value) {
        if (!s.relations.containsKey(key(a, b))) set(s, a, b, value);
    }

    static String label(int v) {
        if (v >= 70) return "Best friend";
        if (v >= 40) return "Friend";
        if (v >= 15) return "Friendly";
        if (v > -15) return "Neutral";
        if (v > -40) return "Unfriendly";
        if (v > -70) return "Hostile";
        return "Sworn enemy";
    }
}
