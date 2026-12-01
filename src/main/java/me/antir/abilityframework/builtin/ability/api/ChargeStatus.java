package me.antir.abilityframework.builtin.ability.api;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Charge;
import me.antir.abilityframework.builtin.ability.data.actions.phase.ChargeShape;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A snapshot of a hold in flight for a readout, queried per tick from existing state (the parked
 * {@link AbilityCast.Duration} clock and the ability's {@link ChargeGroups} count). There is no push feed:
 * a tick that finds no charge means hide. Cheap to build per player per tick; do not cache.
 *
 * <p>{@link #charge()} counts crossings (0 until the first step lands, {@link #steps()} when full);
 * {@link #stepFraction()} is the sweep through the current segment; {@link #fraction()} combines both.
 *
 * @param move           the move's authored name, or {@code ""} for the top-level {@code Execute}
 * @param slot           the input slot that raised the cast, or -1 for a triggered or scripted one
 * @param tag            interned name of the segment being held, or {@link AbilityCast.Duration#NO_TAG}
 * @param charge         steps crossed; the same count formulas read as {@code $Charge}
 * @param stepFraction   0..1 through the held segment; 1 for the clockless hang
 * @param heldTicks      ticks since the cast began. Use this, not progress, to tell a tap from a hold:
 *                       a seeded chain can start a segment most of the way along
 * @param isHanging      whether the held segment has no clock (waiting only for release)
 * @param firesOnRelease whether releasing now continues the program. False only while a
 *                       {@code Release: "Cancel"} chain is on its first segment
 */
public record ChargeStatus(@Nonnull String abilityId, @Nonnull String move, @Nonnull Program program,
                           @Nonnull ChargeShape shape, int castId, int slot, int level, int moveIndex, int tag,
                           int charge, float stepFraction, long heldTicks, boolean isHanging,
                           boolean firesOnRelease)
{
    /**
     * The hold this entity is on, or null (no cast, not parked on a charge, or a stale clock).
     *
     * @param tick the world tick the sweep is measured against, so it is right on the parking tick too
     */
    @Nullable
    public static ChargeStatus of(@Nonnull ComponentAccessor<EntityStore> access,
                                  @Nullable Ref<EntityStore> ref, long tick)
    {
        if (ref == null || !ref.isValid()) return null;

        AbilityCast cast = access.getComponent(ref, AbilityCast.getComponentType());
        if (cast == null) return null;
        AbilityCast.Duration schedule = cast.duration;

        Program program = cast.program;
        // A schedule left by a finished cast is not a live hold.
        if (program == null || schedule.castId != cast.castId) return null;

        if (!(program.atOrNull(cast.pc) instanceof Charge segment)) return null;

        ChargeShape shape = segment.getShape();

        int steps = shape.count();
        // Group from the caster, count from the charge subject: the same pair Charge uses.
        int group = ChargeGroups.resolve(access, ref, cast.abilityId);
        Ref<EntityStore> subject = cast.chargeSubject != null ? cast.chargeSubject : ref;
        AbilityDataComponent data = subject != null && subject.isValid()
            ? access.getComponent(subject, AbilityDataComponent.getComponentType()) : null;
        int charge = Math.round(ChargeGroups.count(data, group));
        if (charge < 0) charge = 0;
        if (steps > 0 && charge > steps) charge = steps;

        return new ChargeStatus(program.id(), moveNameOf(access, ref, program.id(), cast.moveIndex),
            program, shape, cast.castId, cast.slot, cast.level,
            cast.moveIndex, schedule.tag, charge, schedule.clockFraction(tick),
            Math.max(0L, tick - cast.startTick), !schedule.hasClock(), segment.firesOnRelease());
    }

    /** Resolved against the caster's program, since a mod may have added the move. */
    @Nonnull
    private static String moveNameOf(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> ref,
                                     @Nonnull String abilityId, int moveIndex)
    {
        ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, ref, abilityId);
        if (compiled == null) return "";

        String[] names = compiled.moveNames();
        return moveIndex >= 0 && moveIndex < names.length && names[moveIndex] != null
            ? names[moveIndex] : "";
    }

    // ======================== THE LADDER ========================
    /** 1 for a lone charge; the trailing hang is not a step. */
    public int steps() {
        return this.shape.count();
    }

    public String name(int index) {
        return this.shape.name(index);
    }

    public boolean isFull() {
        return this.charge >= steps();
    }

    // ======================== PROGRESS ========================
    /** 0..1 across the whole ladder. */
    public float fraction()
    {
        int steps = steps();
        if (steps <= 0) return this.stepFraction;

        float progress = (this.charge + (this.isHanging ? 0.0f : this.stepFraction)) / steps;
        return progress < 0.0f ? 0.0f : (progress > 1.0f ? 1.0f : progress);
    }

    public float heldSeconds(int tps) {
        return tps > 0 ? (float) this.heldTicks / (float) tps : 0.0f;
    }

    // ======================== READOUT ========================
    /** Draw the steps as a column. */
    public boolean showsSteps() {
        return this.shape.showsSteps();
    }

    /** Draw how strong a release right now would be. */
    public boolean showsOutput() {
        return this.shape.showsOutput();
    }

    /** Draw a plain fill-to-full clock for the hold itself. */
    public boolean showsProgress() {
        return this.shape.showsProgress();
    }

    /** False when the author asked for nothing to be drawn. */
    public boolean showsAnything() {
        return this.shape.showsAnything();
    }

    @Override
    public String toString()
    {
        return "ChargeStatus{" + this.abilityId + " #" + this.castId + ", " + this.charge + "/"
            + steps() + (this.isHanging ? " held}" : " at " + Math.round(this.stepFraction * 100.0f) + "%}");
    }
}
