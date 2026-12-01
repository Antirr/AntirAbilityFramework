package me.antir.abilityframework.builtin.ability.api;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Charge;
import me.antir.abilityframework.builtin.ability.data.actions.phase.ChargeShape;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * A charge standing between presses (it outlives the hold that built it). Queried per tick like
 * {@link ChargeStatus}; a readout asks {@link ChargeStatus} first and falls back to this, since both
 * answer mid-hold.
 *
 * @param abilityId   the charge group's name: the ability id unless several abilities declared a
 *                    shared group ("All", "Limitless")
 * @param shape       the ladder the chant declares, for step names; {@link ChargeShape#NONE} if none
 * @param charge      steps standing, always at least 1
 * @param secondsLeft seconds before the next step falls off, or 0 if it does not age
 * @param stepSeconds how long one step survives; 0 = no fade
 */
public record StandingCharge(@Nonnull String abilityId, @Nonnull ChargeShape shape, int charge,
                             float secondsLeft, float stepSeconds)
{
    /** The tallest standing charge, or null. Does not consult the live cast; see {@link #collect} for all. */
    @Nullable
    public static StandingCharge of(@Nonnull ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return null;
        AbilityDataComponent data = access.getComponent(ref, AbilityDataComponent.getComponentType());
        if (data == null) return null;

        int tallest = -1;
        float highest = 0.0f;
        for (int i = data.count() - 1; i >= 0; i--)
        {
            int group = ChargeGroups.groupOfKey(data.keyIdAt(i));
            if (group < 0 || data.valueAt(i) <= highest) continue;

            highest = data.valueAt(i);
            tallest = group;
        }
        return tallest < 0 ? null : read(access, ref, data, tallest);
    }

    /** Appends every standing charge (one per group), in no particular order. */
    public static void collect(@Nonnull ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                               @Nonnull List<StandingCharge> out)
    {
        if (ref == null || !ref.isValid()) return;
        AbilityDataComponent data = access.getComponent(ref, AbilityDataComponent.getComponentType());
        if (data == null) return;

        for (int i = data.count() - 1; i >= 0; i--)
        {
            int group = ChargeGroups.groupOfKey(data.keyIdAt(i));
            if (group < 0 || data.valueAt(i) <= 0.0f) continue;

            StandingCharge standing = read(access, ref, data, group);
            if (standing != null) out.add(standing);
        }
    }

    @Nullable
    private static StandingCharge read(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> ref,
                                       @Nonnull AbilityDataComponent data, int group)
    {
        DataKey count = ChargeGroups.charge(group);
        if (count == null) return null;

        int charge = Math.round(data.get(count));
        if (charge <= 0) return null;

        DataKey left = ChargeGroups.left(group);
        DataKey step = ChargeGroups.step(group);
        return new StandingCharge(ChargeGroups.name(group), shapeOf(access, ref, group), charge,
            left != null ? data.get(left) : 0.0f, step != null ? data.get(step) : 0.0f);
    }

    /**
     * Walks the caster's (possibly modded) programs of the group's ability for the first Charge that
     * declares a readout, since no segment is parked to read the shape from. First declaration wins.
     */
    @Nonnull
    private static ChargeShape shapeOf(@Nonnull ComponentAccessor<EntityStore> access,
                                       @Nonnull Ref<EntityStore> ref, int group)
    {
        AbilityKey ability = AbilityKey.byIndex(ChargeGroups.abilityOf(group));
        if (ability == null) return ChargeShape.NONE;

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, ref, ability);
        if (compiled == null) return ChargeShape.NONE;

        ChargeShape fallback = ChargeShape.NONE;
        for (Program program : compiled.moves())
        {
            if (program == null) continue;
            for (int pc = 0; pc < program.length(); pc++)
            {
                if (!(program.at(pc) instanceof Charge segment)) continue;

                ChargeShape shape = segment.getShape();
                if (shape.showsAnything()) return shape;
                // A non-drawing hold still supplies a step count.
                if (fallback.count() == 0) fallback = shape;
            }
        }
        return fallback;
    }

    /** 0 when the ladder declares none. */
    public int steps() {
        return this.shape.count();
    }

    @Nonnull
    public String name(int index) {
        return this.shape.name(index);
    }

    public boolean isFull() {
        return steps() > 0 && this.charge >= steps();
    }

    public boolean fades() {
        return this.stepSeconds > 0.0f;
    }

    public boolean showsSteps() {
        return this.shape.showsSteps();
    }

    public boolean showsOutput() {
        return this.shape.showsOutput();
    }
}
