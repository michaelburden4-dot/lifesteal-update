package com.lifesteal;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.PersistentState;
import net.minecraft.world.PersistentStateType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Saved with the overworld, so hearts survive restarts, respawns and deaths. */
public class LifestealState extends PersistentState {
    /** UUIDs are stored as strings so the whole thing is plain Mojang codecs. */
    public static final Codec<LifestealState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Codec.STRING, Codec.INT)
                    .optionalFieldOf("hearts", Map.of()).forGetter(LifestealState::heartsForSave),
            Codec.unboundedMap(Codec.STRING, Codec.STRING)
                    .optionalFieldOf("eliminated", Map.of()).forGetter(LifestealState::eliminatedForSave),
            Codec.STRING.listOf()
                    .optionalFieldOf("pendingRevive", List.of()).forGetter(LifestealState::pendingForSave),
            Codec.unboundedMap(Codec.STRING, Codec.STRING.listOf())
                    .optionalFieldOf("teams", Map.of()).forGetter(LifestealState::teamsForSave),
            Codec.unboundedMap(Codec.STRING, Codec.INT)
                    .optionalFieldOf("skills", Map.of()).forGetter(LifestealState::skillsForSave),
            Codec.unboundedMap(Codec.STRING, Codec.INT)
                    .optionalFieldOf("relations", Map.of()).forGetter(LifestealState::relationsForSave),
            Codec.unboundedMap(Codec.STRING, Codec.STRING)
                    .optionalFieldOf("bases", Map.of()).forGetter(LifestealState::basesForSave)
    ).apply(instance, LifestealState::fromSaved));

    private static final PersistentStateType<LifestealState> TYPE =
            new PersistentStateType<>("lifesteal", LifestealState::new, CODEC, null);

    /** Hearts per player. Players with no entry have the configured starting hearts. */
    public final Map<UUID, Integer> hearts = new HashMap<>();
    /** Eliminated players (uuid -> last known name). */
    public final Map<UUID, String> eliminated = new HashMap<>();
    /** Players revived while offline; they get put back in survival when they join. */
    public final Set<UUID> pendingRevive = new HashSet<>();
    /** Story Mode teams: owner uuid -> names of teammates (max 3, taken from TeamRoster). */
    public final Map<UUID, List<String>> teams = new HashMap<>();

    /** Skill level overrides set in the Skill Level menu (lower-case name -> 1..10). Missing = SkillLevels default. */
    public final Map<String, Integer> skillOverrides = new HashMap<>();

    /** Aggression/friendliness meter per pair of players, key = "a|b" (lower-case, sorted), value -100..100. */
    public final Map<String, Integer> relations = new HashMap<>();

    /** Chapter 2 /base: owner uuid -> "x,y,z" of the team base (overworld). */
    public final Map<String, String> bases = new HashMap<>();

    public static LifestealState get(MinecraftServer server) {
        return server.getOverworld().getPersistentStateManager().getOrCreate(TYPE);
    }

    public int skillOf(String name) {
        Integer v = skillOverrides.get(name.toLowerCase(java.util.Locale.ROOT));
        return v != null ? v : SkillLevels.defaultFor(name);
    }

    public void setSkill(String name, int level) {
        skillOverrides.put(name.toLowerCase(java.util.Locale.ROOT), SkillLevels.clamp(level));
        markDirty();
    }

    public int getHearts(UUID id) {
        return hearts.getOrDefault(id, LifestealConfig.get().startingHearts);
    }

    public void setHearts(UUID id, int value) {
        hearts.put(id, value);
        markDirty();
    }

    // ---- codec helpers ----

    private Map<String, Integer> heartsForSave() {
        Map<String, Integer> out = new HashMap<>();
        hearts.forEach((id, h) -> out.put(id.toString(), h));
        return out;
    }

    private Map<String, String> eliminatedForSave() {
        Map<String, String> out = new HashMap<>();
        eliminated.forEach((id, name) -> out.put(id.toString(), name));
        return out;
    }

    private List<String> pendingForSave() {
        List<String> out = new ArrayList<>();
        for (UUID id : pendingRevive) out.add(id.toString());
        return out;
    }

    private Map<String, List<String>> teamsForSave() {
        Map<String, List<String>> out = new HashMap<>();
        teams.forEach((id, names) -> out.put(id.toString(), new ArrayList<>(names)));
        return out;
    }

    private Map<String, Integer> skillsForSave() {
        return new HashMap<>(skillOverrides);
    }

    private Map<String, Integer> relationsForSave() {
        return new HashMap<>(relations);
    }

    private Map<String, String> basesForSave() {
        return new HashMap<>(bases);
    }

    private static LifestealState fromSaved(Map<String, Integer> hearts, Map<String, String> eliminated,
                                            List<String> pending, Map<String, List<String>> teams,
                                            Map<String, Integer> skills, Map<String, Integer> relations,
                                            Map<String, String> bases) {
        LifestealState s = new LifestealState();
        hearts.forEach((id, h) -> s.hearts.put(UUID.fromString(id), h));
        eliminated.forEach((id, name) -> s.eliminated.put(UUID.fromString(id), name));
        for (String id : pending) s.pendingRevive.add(UUID.fromString(id));
        teams.forEach((id, names) -> s.teams.put(UUID.fromString(id), new ArrayList<>(names)));
        s.skillOverrides.putAll(skills);
        s.relations.putAll(relations);
        s.bases.putAll(bases);
        return s;
    }
}
