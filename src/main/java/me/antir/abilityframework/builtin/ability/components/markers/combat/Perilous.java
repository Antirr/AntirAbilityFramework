package me.antir.abilityframework.builtin.ability.components.markers.combat;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.components.markers.IMarker;
import me.antir.abilityframework.builtin.ability.data.marker.ITimedMarker;

import javax.annotation.Nonnull;

/**
 * Worn by an attacker whose swing a defence does not fully answer: decides whether {@link Guard} and
 * {@link Parry} may answer the hit at all. Read off the attacker by {@code CombatMarkerSystems.Defend}
 * on the defender's damage path; does nothing on its own.
 *
 * <pre>
 * { "Perilous": 0.8 }                                        // unparryable AND unguardable, 0.8s
 * { "Perilous": { "Seconds": 0.8, "Parryable": true } }       // a heavy: deflectable, not blockable
 * { "Perilous": { "Seconds": 0.8, "Guardable": true, "Pierce": 0.6 } }  // 60% goes through the wall
 * { "Perilous": { "Seconds": 0.8, "Guardable": true, "Breaks": true } } // blocking it breaks you
 * { "EndPerilous": true }
 * </pre>
 *
 * <p>Worn from wind-up to recovery (normally dropped in {@code Finally}) so the defender can read the
 * tell before contact. Four independent dials rather than a kind enum; the bare form is the strongest
 * (neither parryable nor guardable).
 */
public final class Perilous implements IMarker, ITimedMarker
{
    /** Turned into {@link #expiryTick} on attach. */
    private float seconds = 0.6f;

    /** Whether a {@link Parry} window may call this off. */
    private boolean parryable;

    /** Whether a {@link Guard} is consulted at all; false lands the blow whole. */
    private boolean guardable;

    /**
     * For a guardable blow, the fraction in {@code [0, 1]} that bypasses the stance. The hit is split,
     * the guard answers only the remainder, then the parts are summed (correct under every
     * {@code Guard.Mode}).
     */
    private float pierce;

    /** Guarding this strips the guard outright, whatever the upkeep pool has left. */
    private boolean breaks;

    /** Absolute world tick this lapses on; 0 until attached. */
    private long expiryTick;

    public static final BuilderCodec<Perilous> CODEC = BuilderCodec.builder(Perilous.class, Perilous::new)
        .append(new KeyedCodec<>("Seconds", Codec.FLOAT),
            (mark, value) -> mark.seconds = value != null ? Math.max(0.0f, value) : 0.6f,
            mark -> mark.seconds)
        .documentation("How long the swing stays dangerous. Normally overridden at the site that places it.").add()
        .append(new KeyedCodec<>("Parryable", Codec.BOOLEAN),
            (mark, value) -> mark.parryable = value != null && value,
            mark -> mark.parryable)
        .documentation("May a parry window call it off? Default false — the red kanji.").add()
        .append(new KeyedCodec<>("Guardable", Codec.BOOLEAN),
            (mark, value) -> mark.guardable = value != null && value,
            mark -> mark.guardable)
        .documentation("May a guard reduce it? Default false — the stance is not consulted at all.").add()
        .append(new KeyedCodec<>("Pierce", Codec.FLOAT),
            (mark, value) -> mark.pierce = value != null ? Math.clamp(value, 0.0f, 1.0f) : 0.0f,
            mark -> mark.pierce)
        .documentation("For a guardable blow, the fraction that bypasses the stance. 0.6 is a heavy.").add()
        .append(new KeyedCodec<>("Breaks", Codec.BOOLEAN),
            (mark, value) -> mark.breaks = value != null && value,
            mark -> mark.breaks)
        .documentation("Guarding it strips the guard outright, whatever the upkeep pool has left.").add()
        .build();

    public static ComponentType<EntityStore, Perilous> getComponentType() {
        return AbilityModule.get().getPerilousComponentType();
    }

    /** Built by the {@code Perilous} verb from per-cast values. */
    public static Perilous raised(float seconds, boolean parryable, boolean guardable, float pierce, boolean breaks)
    {
        Perilous mark = new Perilous();
        mark.seconds = Math.max(0.0f, seconds);
        mark.parryable = parryable;
        mark.guardable = guardable;
        mark.pierce = Math.clamp(pierce, 0.0f, 1.0f);
        mark.breaks = breaks;
        return mark;
    }

    @Override
    public void setSeconds(float seconds)
    {
        if (seconds > 0.0f) this.seconds = seconds;
    }

    public boolean parryable() {
        return this.parryable;
    }

    public boolean guardable() {
        return this.guardable;
    }

    public float pierce() {
        return this.pierce;
    }

    public boolean breaks() {
        return this.breaks;
    }

    /** Stamps the deadline on landing (the authored body is decoded once and shared). */
    @Override
    public void onAttached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands)
    {
        if (this.seconds <= 0.0f)
        {
            this.expiryTick = 0L;
            return;
        }

        long tick = store.getExternalData().getWorld().getTick();
        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        this.expiryTick = tick + Math.max(1L, (long) Math.ceil(this.seconds * tps));
    }

    @Override
    public long expiryTick() {
        return this.expiryTick;
    }

    @Override
    public Component<EntityStore> clone()
    {
        Perilous copy = new Perilous();
        copy.seconds = this.seconds;
        copy.parryable = this.parryable;
        copy.guardable = this.guardable;
        copy.pierce = this.pierce;
        copy.breaks = this.breaks;
        copy.expiryTick = this.expiryTick;
        return copy;
    }

    @Override
    public String toString()
    {
        return "Perilous{" + this.seconds + "s"
            + (this.parryable ? ", parryable" : "") + (this.guardable ? ", guardable" : "")
            + (this.pierce > 0.0f ? ", pierce " + this.pierce : "") + (this.breaks ? ", breaks" : "") + "}";
    }
}
