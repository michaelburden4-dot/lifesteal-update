package com.lifesteal;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Default PvP skill level (1-10) of every roster player.
 *
 * Source: the Lifesteal wiki "Community Tierlists" (current-season Lifesteal-kit list, plus the all-members and
 * Lifesteal World lists for people who aren't in the current-members list). Tier -> level:
 * S+ 10, S 9, A+ 8, A 7, B 6, C 5, D 4, E 3, F 2, F- 1.
 * Players with no tier-list entry anywhere default to 5 (marked "no data" below). Everything can be changed
 * in-game under Skill Level; changes are saved with the world.
 */
public final class SkillLevels {
    private SkillLevels() {}

    public static final int MIN = 1;
    public static final int MAX = 10;
    public static final int UNKNOWN = 5;

    private static final Map<String, Integer> DEFAULTS = new HashMap<>();

    private static void put(int level, String... names) {
        for (String n : names) DEFAULTS.put(n.toLowerCase(Locale.ROOT), level);
    }

    static {
        // S+
        put(10, "Flowtives", "FlameFrags", "ManePear");
        // S
        put(9, "MinuteTech", "Only_A_Squid", "leekleek", "LuigiToan", "Epaxialfx", "ClownPierce", "Peentar",
                "TheobaldTheBird", "FerreMC", "Mugm_"); // last three: S / #1 on Lifesteal World lists
        // A+ (SpokeIsHere: S on some lists, A on others)
        put(8, "SpokeIsHere");
        // A
        put(7, "Jaden_MAN", "yungyx", "Infume", "PrinceZam", "Mapicc", "Leow0ok", "Wemmbu", "ItzSubz", "Twirps");
        // B
        put(6, "rekrap2", "Reddoons", "fruitberries", "WoogieX", "jojosolos", "ParrotX2", "LettuceK",
                "PlanetLord", "Wifies"); // PlanetLord / Wifies: mixed old lists, estimated
        // C
        put(5, "loppezz", "SB737", "JumperWho", "Hannahxxrose", "Jepexx", "roshambogames", "ECorridor", "Spongs",
                "ChiefXD", "MatterMelon");
        // D
        put(4, "baconnwaffles0", "Dtowncat", "Derapchu", "Ashswagg", "Spepticle", "Pangi", "4CVIT", "Vitalasy",
                "Vort3xDragon", "WithMayX", "saparata", "Sword4000");
        // E
        put(3, "CookieBunsquat", "Poafa", "TheRealSquiddo", "BranzyCraft", "TheTerrain", "KatieGoBrr");
        // No tier-list data found: Lomedy, NotSkrilley, WyLL_, SuperGamerSings, Yeah_Jaron, MrCube6 -> UNKNOWN (5)
    }

    public static int defaultFor(String name) {
        return DEFAULTS.getOrDefault(name.toLowerCase(Locale.ROOT), UNKNOWN);
    }

    public static int clamp(int level) {
        return Math.max(MIN, Math.min(MAX, level));
    }

    public static String tier(int level) {
        return switch (clamp(level)) {
            case 10 -> "S+";
            case 9 -> "S";
            case 8 -> "A+";
            case 7 -> "A";
            case 6 -> "B";
            case 5 -> "C";
            case 4 -> "D";
            case 3 -> "E";
            case 2 -> "F";
            default -> "F-";
        };
    }
}
