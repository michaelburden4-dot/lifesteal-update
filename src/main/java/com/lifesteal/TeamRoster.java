package com.lifesteal;

import java.util.List;

/** The players who can be picked for a team. */
public final class TeamRoster {
    private TeamRoster() {}

    public static final int MAX_TEAMMATES = 3;

    public static final List<String> NAMES = List.of(
            "4CVIT",
            "Ashswagg",
            "baconnwaffles0",
            "BranzyCraft",
            "ChiefXD",
            "ClownPierce",
            "CookieBunsquat",
            "Derapchu",
            "Dtowncat",
            "ECorridor",
            "Epaxialfx",
            "Flowtives",
            "fruitberries",
            "Hannahxxrose",
            "Infume",
            "Jaden_MAN",
            "Jepexx",
            "jojosolos",
            "JumperWho",
            "KatieGoBrr",
            "leekleek",
            "Leow0ok",
            "loppezz",
            "LuigiToan",
            "Mapicc",
            "MinuteTech",
            "MrCube6",
            "Only_A_Squid",
            "Pangi",
            "Peentar",
            "Poafa",
            "PrinceZam",
            "Reddoons",
            "rekrap2",
            "roshambogames",
            "SB737",
            "Spepticle",
            "Spongs",
            "TheRealSquiddo",
            "TheTerrain",
            "Vitalasy",
            "Vort3xDragon",
            "WithMayX",
            "WoogieX",
            "Yeah_Jaron",
            "yungyx",
            "Wemmbu",
            "SpokeIsHere",
            "FlameFrags",
            "ManePear",
            "Mugm_",
            "LettuceK",
            "saparata",
            "Lomedy",
            "NotSkrilley",
            "ParrotX2",
            "TheobaldTheBird",
            "ItzSubz",
            "PlanetLord",
            "Wifies",
            "FerreMC",
            "MatterMelon",
            "Sword4000",
            "WyLL_",
            "Twirps",
            "SuperGamerSings"
    );

    /** Returns the roster's spelling of a name (case-insensitive), or null if it isn't on the list. */
    public static String canonical(String name) {
        for (String n : NAMES) if (n.equalsIgnoreCase(name)) return n;
        return null;
    }
}
