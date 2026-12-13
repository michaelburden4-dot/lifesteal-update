package com.lifesteal;

import java.util.Locale;
import java.util.Random;

/**
 * The parts of Chapter 3 that don't touch Minecraft at all: how a bounty hunter decides what to do, the compass arrow
 * for the bounty display, and the chat reactions when somebody dies. Kept free of Minecraft imports so it can be
 * tested on its own.
 */
final class BountyLogic {
    private BountyLogic() {}

    enum Decision { AMBUSH, DUEL, GIVE_UP }

    /**
     * What a bounty hunter does when it reaches the player it is hunting.
     * Better players are braver; a target with far more hearts than the hunter scares it off more often.
     */
    static Decision decide(Random rnd, int skill, int hunterHearts, int targetHearts, boolean duelAllowed) {
        int giveUp = Math.max(4, 26 - skill * 2) + Math.max(0, (targetHearts - hunterHearts) * 2);
        giveUp = Math.min(giveUp, 45);
        int duel = duelAllowed ? 28 : 0;
        int roll = rnd.nextInt(100);
        if (roll < giveUp) return Decision.GIVE_UP;
        if (roll < giveUp + duel) return Decision.DUEL;
        return Decision.AMBUSH;
    }

    /**
     * Arrow pointing at the target. relYaw = (yaw from you to the target) - (the way you are looking), in degrees;
     * Minecraft yaw grows clockwise, so a positive number means the target is on your right.
     */
    static String arrow(double relYaw) {
        double a = ((relYaw % 360.0) + 540.0) % 360.0 - 180.0; // -180..180
        if (a >= -22.5 && a < 22.5) return "↑";   // up
        if (a >= 22.5 && a < 67.5) return "↗";    // up right
        if (a >= 67.5 && a < 112.5) return "→";   // right
        if (a >= 112.5 && a < 157.5) return "↘";  // down right
        if (a >= 157.5 || a < -157.5) return "↓"; // down
        if (a >= -157.5 && a < -112.5) return "↙"; // down left
        if (a >= -112.5 && a < -67.5) return "←";  // left
        return "↖";                                // up left
    }

    /** Yaw (Minecraft convention, 0 = south) of the direction from (fromX, fromZ) to (toX, toZ). */
    static double yawTo(double fromX, double fromZ, double toX, double toZ) {
        return Math.toDegrees(Math.atan2(-(toX - fromX), toZ - fromZ));
    }

    /** A chat reaction to somebody dying: "lol", "LMAO", "rip", "ggs", "f", ":O", "rip Name", "bro got cooked"... */
    static String reaction(Random rnd, String victim, String killer) {
        int r = rnd.nextInt(100);
        String s;
        if (r < 13) s = "lol";
        else if (r < 24) s = "LMAO";
        else if (r < 35) s = "rip";
        else if (r < 44) s = "ggs";
        else if (r < 51) s = "f";
        else if (r < 58) s = ":O";
        else if (r < 70) s = "rip " + victim;
        else if (r < 80) s = "bro got cooked";
        else if (r < 84) s = "gg";
        else if (r < 87) s = "bruh";
        else if (r < 90) s = "oof";
        else if (r < 92) s = "L";
        else if (r < 94) s = "no way";
        else if (r < 96) s = victim + " got folded";
        else if (killer != null && !killer.equalsIgnoreCase(victim)) s = r < 98 ? killer + " is cracked" : "ez " + killer;
        else s = "lmaooo";
        return style(rnd, s);
    }

    /** Random case, stretched letters and the odd exclamation mark, so nobody types the same way. */
    static String style(Random rnd, String s) {
        if (s.equals(":O")) return rnd.nextInt(4) == 0 ? ":o" : s;
        int r = rnd.nextInt(100);
        if (r < 22) s = s.toUpperCase(Locale.ROOT);
        else if (r < 58) s = s.toLowerCase(Locale.ROOT);
        // stretch short one-word reactions: "loool", "ripp", "ggss"
        if (s.indexOf(' ') < 0 && s.length() <= 5 && rnd.nextInt(100) < 25) {
            char last = s.charAt(s.length() - 1);
            if (Character.isLetter(last)) s = s + String.valueOf(last).repeat(1 + rnd.nextInt(3));
        }
        if (rnd.nextInt(100) < 12) s = s + (rnd.nextBoolean() ? "!" : "?");
        return s;
    }
}
