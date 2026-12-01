package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.TamingInit;

/**
 * Taming state carried by a summoned NPC: whether it is the caster's yet, and the two knobs that
 * decide how it gets there. Ownership itself lives on {@link Construct}; this is purely the
 * hostile→allied progression.
 *
 * <p>The old Conquer/Subdue/None/Pretamed modes are fused into ({@link #captureThreshold},
 * {@link #tameOnDeath}):
 * <ul>
 *   <li><b>Conquer</b> = {@code captureThreshold 0} (capture-alive impossible) — the owner tames it
 *       by landing the killing blow ({@link #tamesOnDeath()} is implied true at threshold 0).</li>
 *   <li><b>Subdue</b> = {@code captureThreshold > 0} — the owner drops it to/below that health
 *       fraction then captures it alive ({@link CaptureSummonAction}); set {@link #tameOnDeath} to
 *       also let the killing blow tame it (the lenient case).</li>
 *   <li><b>Plain ally</b> (old None/Pretamed) = no {@link TamingInit} at all: the summon spawns
 *       {@code tamed} and never runs a taming step.</li>
 * </ul>
 * Because at least one of capture-alive / tame-on-death is always available, a summon can never get
 * stuck permanently hostile. Only taming summons spawn untamed; a plain ally spawns {@code tamed},
 * so the kill/capture systems (which require {@code !tamed}) simply skip it.
 *
 * <p>Attitude toward the owner is NOT stored here — {@link
 * me.antir.abilityframework.systems.construct.SummonAttitudeSystem} computes it per-query from
 * {@link #tamed}.
 */
public class SummonTaming implements Component<EntityStore>
{
    public static final BuilderCodec<SummonTaming> CODEC = BuilderCodec.builder(SummonTaming.class, SummonTaming::new)
        .append(new KeyedCodec<>("Tamed", Codec.BOOLEAN), (c, v) -> c.tamed = v, c -> c.tamed)
        .add()
        .<Float>append(new KeyedCodec<>("CaptureThreshold", Codec.FLOAT), (c, v) -> c.captureThreshold = v, c -> c.captureThreshold)
        .add()
        .append(new KeyedCodec<>("TameOnDeath", Codec.BOOLEAN), (c, v) -> c.tameOnDeath = v, c -> c.tameOnDeath)
        .add()
        .append(new KeyedCodec<>("Assist", Codec.BOOLEAN), (c, v) -> c.assist = v, c -> c.assist)
        .add()
        .build();

    /** True once this summon is allied; a plain (non-taming) summon spawns true. */
    public boolean tamed = true;
    /** Subdue: health fraction [0,1] at/below which the owner may capture it alive; 0 = kill to tame. */
    public float captureThreshold;
    /** Whether the owner's killing blow tames it. Implied true when {@link #captureThreshold} is 0. */
    public boolean tameOnDeath;
    /** Assist mode: the summon auto-aggros whatever its owner fights or is hit by (CommandSummon). */
    public boolean assist;

    public static ComponentType<EntityStore, SummonTaming> getComponentType() {
        return AbilitiesModule.summonTamingType();
    }

    /** Whether the owner's killing blow tames this summon (always so for a Conquer summon). */
    public boolean tamesOnDeath() {
        return tameOnDeath || captureThreshold <= 0.0f;
    }

    /** Whether this summon can be captured alive below {@link #captureThreshold} (Subdue summons). */
    public boolean capturesAlive() {
        return captureThreshold > 0.0f;
    }

    /** Whether this summon should spawn hostile to its owner (an untamed taming summon). */
    public boolean startsHostileToOwner() {
        return !tamed;
    }

    @Override
    public Component<EntityStore> clone()
    {
        SummonTaming copy = new SummonTaming();
        copy.tamed = tamed;
        copy.captureThreshold = captureThreshold;
        copy.tameOnDeath = tameOnDeath;
        copy.assist = assist;
        return copy;
    }
}
