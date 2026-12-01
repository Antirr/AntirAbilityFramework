package me.antir.abilityframework.builtin.ability7.core.progression;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledUnlock;
import me.antir.abilityframework.builtin.ability7.compile.Definitions;
import me.antir.abilityframework.builtin.ability7.component.AbilityProgress;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Every ability with an {@code Unlock} block, and the check that teaches the ones whose gate opened.
 *
 * <p>Gates are not polled per tick. An untriggered gate is checked when something that could open it
 * happened to the entity (a level, a learn, a sighting) and on a slow per-player sweep
 * ({@code UnlockSweepSeconds}, for host requirements nothing announces). A triggered gate is checked
 * only when its trigger is raised, and then its {@code Chance} is rolled.
 *
 * <p>Only entities carrying {@link AbilityProgress} (players) unlock through play.
 */
public final class Unlocks
{
    /** One gated ability. */
    public record Gate(String id, int index, CompiledUnlock unlock) {}

    private static volatile Gate[] gates = new Gate[0];
    private static volatile int generation = -1;

    private Unlocks() {}

    /** The gated abilities, rebuilt after any reload (compiling every ability once, which a reload does anyway). */
    public static Gate[] gates()
    {
        Definitions defs = Ability7.definitions();
        int g = defs.generation();
        if (generation == g) return gates;
        synchronized (Unlocks.class)
        {
            if (generation == g) return gates;
            List<Gate> out = new ArrayList<>();
            for (A7AbilityAsset a : A7AbilityAsset.getAssetMap().getAssetMap().values())
            {
                int index = A7AbilityAsset.getAssetMap().getIndex(a.getId());
                if (index < 0 || index == Integer.MIN_VALUE || a.isUnknown()) continue;
                CompiledAbility ab = defs.ability(index, new int[0]);
                if (ab != null && ab.unlock != null) out.add(new Gate(a.getId(), index, ab.unlock));
            }
            gates = out.toArray(Gate[]::new);
            generation = g;
            return gates;
        }
    }

    /**
     * Teaches every ability whose gate is open: with {@code trigger} null the untriggered gates, else
     * the gates waiting on that trigger (each rolling its chance).
     *
     * @return how many were learned
     */
    public static int check(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, @Nullable String trigger)
    {
        if (ref == null || !ref.isValid()) return 0;
        AbilityProgress progress = access.getComponent(ref, Ability7.progressType());
        if (progress == null) return 0;
        Gate[] all = gates();
        if (all.length == 0) return 0;

        AbilitySet set = Progression.currentSet(store, access, ref);
        Requirement.Check check = new Requirement.Check().begin(store, access, ref, set, progress);
        int learned = 0;
        for (Gate gate : all)
        {
            if (set != null && set.slotOf(gate.id()) >= 0) continue;
            CompiledUnlock u = gate.unlock();
            if (trigger == null ? u.trigger != null : !trigger.equals(u.trigger)) continue;
            if (!Requirements.allMet(u.requires, check)) continue;
            if (u.trigger != null && ThreadLocalRandom.current().nextFloat() >= u.chance) continue;
            if (Progression.learn(store, access, ref, gate.id(), u.level, u.equip, u.message) < 0) continue;
            learned++;
            set = check.set = Progression.currentSet(store, access, ref);
        }
        return learned;
    }

    /** Lines for {@code /a7 unlocks}: each gated ability not yet learned, its trigger and each requirement's state. */
    public static List<String> describe(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        List<String> lines = new ArrayList<>();
        AbilitySet set = Progression.currentSet(store, access, ref);
        Requirement.Check check = new Requirement.Check().begin(store, access, ref, set, access.getComponent(ref, Ability7.progressType()));
        for (Gate gate : gates())
        {
            boolean known = set != null && set.slotOf(gate.id()) >= 0;
            CompiledUnlock u = gate.unlock();
            StringBuilder head = new StringBuilder(gate.id()).append(known ? " (learned)" : "");
            if (u.trigger != null) head.append(" on ").append(u.trigger).append(u.chance < 1f ? " at " + Math.round(u.chance * 100f) + "%" : "");
            lines.add(head.toString());
            if (known) continue;
            for (Requirement r : u.requires)
            {
                String d = r.describe();
                lines.add("  [" + (r.met(check) ? "x" : " ") + "] " + (d != null ? d : r.getClass().getSimpleName()));
            }
        }
        return lines;
    }
}
