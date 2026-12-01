package me.antir.abilityframework.builtin.ability.components.markers.combat;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.components.AbilityBlockingComponent;
import me.antir.abilityframework.builtin.ability.components.markers.IMarker;
import me.antir.abilityframework.builtin.ability.data.marker.ITimedMarker;
import me.antir.abilityframework.builtin.ability.npc.NpcAbilities;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import me.antir.abilityframework.builtin.effectExtension.api.EntityEffects;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A stun: the mark installs the lockout in {@link #onAttached} and lifts it in {@link #onDetached},
 * so every marker-lifetime route out (expiry, death, {@code RemoveComponent}, leaving the world) is a
 * complete dispel.
 *
 * <pre>
 * { "AddComponent": { "Type": "Stunned", "Seconds": 1.25, "Target": "Target" } }
 * { "AddComponent": { "Type": "Stunned", "Seconds": "@Hold", "Target": "Target",
 *                     "Body": { "Disarm": false, "Silence": false } } }   // a root, not a stun
 * { "RemoveComponent": "Stunned" }
 * </pre>
 *
 * <p>Four opt-out knobs (a stagger is a short {@code Root} alone):
 * <ul>
 * <li>{@code Root}: {@code AAF_Rooted}, which holds players and NPCs still (see the asset).</li>
 * <li>{@code Disarm}: {@code AAF_Disarmed}, all input shut. Players only.</li>
 * <li>{@code Silence}: an {@link AbilityBlockingComponent} row refusing every cast (both audiences),
 *     plus the NPC attack pause for attacks the gates never see.</li>
 * <li>{@code Interrupt}: ends the victim's running cast once, on arrival.</li>
 * </ul>
 *
 * <p>Effects and the block row get the stun's own duration: the expiry sweep runs on a 10-tick
 * cycle, so the mark comes off late. {@link #onDetached} still covers early ends.
 */
public final class Stunned implements IMarker, ITimedMarker
{
    /** What a refused cast names as the reason; also the block key, so a re-stun replaces. */
    public static final String BLOCK_SOURCE = "Stunned";

    private static final String ROOT_EFFECT = "AAF_Rooted";
    private static final String DISARM_EFFECT = "AAF_Disarmed";

    /** Becomes {@link #expiryTick} on attach. */
    private float seconds = 1.0f;

    private boolean root = true;
    private boolean disarm = true;
    private boolean silence = true;
    private boolean interrupt = true;

    /** Absolute world tick this lapses on; 0 until attached. */
    private long expiryTick;

    /** The tick it landed, so time-down is {@code tick - startedTick} without a per-tick hook. */
    private long startedTick;

    public static final BuilderCodec<Stunned> CODEC = BuilderCodec.builder(Stunned.class, Stunned::new)
        .append(new KeyedCodec<>("Seconds", Codec.FLOAT),
            (stun, value) -> stun.seconds = value != null ? Math.max(0.0f, value) : 1.0f,
            stun -> stun.seconds)
        .documentation("How long the lockout lasts. Normally overridden at the AddComponent site.").add()
        .append(new KeyedCodec<>("Root", Codec.BOOLEAN),
            (stun, value) -> stun.root = value == null || value,
            stun -> stun.root)
        .documentation("Hold them still (AAF_Rooted). Off for a stun that only shuts the hands.").add()
        .append(new KeyedCodec<>("Disarm", Codec.BOOLEAN),
            (stun, value) -> stun.disarm = value == null || value,
            stun -> stun.disarm)
        .documentation("Shut every input door (AAF_Disarmed). Players only — an NPC has no input.").add()
        .append(new KeyedCodec<>("Silence", Codec.BOOLEAN),
            (stun, value) -> stun.silence = value == null || value,
            stun -> stun.silence)
        .documentation("Refuse every cast, and pause an NPC's attacks. The half that reaches both audiences.").add()
        .append(new KeyedCodec<>("Interrupt", Codec.BOOLEAN),
            (stun, value) -> stun.interrupt = value == null || value,
            stun -> stun.interrupt)
        .documentation("End what they were already running, on arrival. Respects an authored Interruptable: false.").add()
        .build();

    public static ComponentType<EntityStore, Stunned> getComponentType() {
        return AbilityModule.get().getStunnedComponentType();
    }

    // ======================== APPLYING FROM JAVA ========================
    /**
     * Full stun from Java. A {@code putComponent}, so a re-stun replaces (last applied wins). That
     * relies on the mark registering {@code MarkerLifetime.REINSTALL}; otherwise the replacement goes
     * to {@code onComponentSet} and the effects keep the first stun's deadline.
     */
    public static void apply(@Nonnull CommandBuffer<EntityStore> commands, @Nullable Ref<EntityStore> victim, float seconds) {
        apply(commands, victim, seconds, true, true, true, true);
    }

    public static void apply(@Nonnull CommandBuffer<EntityStore> commands, @Nullable Ref<EntityStore> victim,
                             float seconds, boolean root, boolean disarm, boolean silence, boolean interrupt)
    {
        if (victim == null || !victim.isValid() || seconds <= 0.0f) return;

        Stunned stun = new Stunned();
        stun.seconds = seconds;
        stun.root = root;
        stun.disarm = disarm;
        stun.silence = silence;
        stun.interrupt = interrupt;
        commands.putComponent(victim, getComponentType(), stun);
    }

    public static boolean is(@Nonnull Store<EntityStore> store, @Nullable Ref<EntityStore> victim)
    {
        if (victim == null || !victim.isValid()) return false;
        return store.getComponent(victim, getComponentType()) != null;
    }

    // ======================== STATE ========================
    /** Set by the placing {@code AddComponent} when it names a duration (the normal, scaled case). */
    @Override
    public void setSeconds(float seconds)
    {
        if (seconds > 0.0f) this.seconds = seconds;
    }

    @Override
    public long expiryTick() {
        return this.expiryTick;
    }

    public long startedTick() {
        return this.startedTick;
    }

    /** Ticks since it landed. */
    public long elapsed(long tick) {
        return Math.max(0L, tick - this.startedTick);
    }

    public float seconds() {
        return this.seconds;
    }

    public boolean root() {
        return this.root;
    }

    public boolean disarm() {
        return this.disarm;
    }

    public boolean silence() {
        return this.silence;
    }

    // ======================== INSTALLING AND LIFTING ========================
    @Override
    public void onAttached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands)
    {
        World world = store.getExternalData().getWorld();
        long tick = world.getTick();
        int tps = Math.max(1, world.getTps());

        this.startedTick = tick;
        this.expiryTick = this.seconds > 0.0f ? tick + Math.max(1L, (long) Math.ceil(this.seconds * tps)) : 0L;

        // Interrupt before the lockout: the running cast's teardown may place marks or effects.
        if (this.interrupt) AbilitySystems.interrupt(commands, carrier, false);

        if (this.root) applyEffect(carrier, commands, ROOT_EFFECT, this.seconds);
        if (this.disarm) applyEffect(carrier, commands, DISARM_EFFECT, this.seconds);

        if (this.silence)
        {
            // Timed, as the block layer requires of interruptible placers (blocks persist).
            AbilityApi.block(commands, carrier, tick, tps, BLOCK_SOURCE, "", this.seconds, true);
            // Same refusal for NPC attacks the gates never see; a no-op for players.
            NpcAbilities.pauseAttacks(commands, carrier, this.seconds);
            NpcAbilities.completeCaePending(commands, carrier);
        }
    }

    @Override
    public void onDetached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands)
    {
        // On the entity-removal route the carrier is invalidated right after this.
        if (carrier == null || !carrier.isValid()) return;

        if (this.root) removeEffect(carrier, commands, ROOT_EFFECT);
        if (this.disarm) removeEffect(carrier, commands, DISARM_EFFECT);

        if (this.silence)
        {
            AbilityApi.unblock(commands, carrier, BLOCK_SOURCE);
            // Zero: this runs for an early end, so the pause must not outlive the stun.
            NpcAbilities.pauseAttacks(commands, carrier, 0.0f);
        }
    }

    // ======================== EFFECTS ========================
    // Indexes resolved per use, not cached: a hot reload reshuffles asset-map slots.
    private static void applyEffect(@Nonnull Ref<EntityStore> carrier, @Nonnull CommandBuffer<EntityStore> commands, String id, float seconds)
    {
        IndexedLookupTableAssetMap<String, EntityEffect> map = EntityEffect.getAssetMap();
        if (map == null) return;

        int index = map.getIndex(id);
        if (index < 0) return;

        EntityEffect asset = map.getAsset(index);
        if (asset == null) return;

        if (seconds > 0.0f) EntityEffects.apply(carrier, commands, index, asset, seconds, asset.getOverlapBehavior());
        else EntityEffects.applyInfinite(carrier, commands, index, asset);
    }

    private static void removeEffect(@Nonnull Ref<EntityStore> carrier, @Nonnull CommandBuffer<EntityStore> commands, String id)
    {
        IndexedLookupTableAssetMap<String, EntityEffect> map = EntityEffect.getAssetMap();
        if (map == null) return;

        int index = map.getIndex(id);
        if (index >= 0) EntityEffects.remove(carrier, commands, index);
    }

    // ======================== COMPONENT ========================
    @Override
    public Component<EntityStore> clone()
    {
        Stunned copy = new Stunned();
        copy.seconds = this.seconds;
        copy.root = this.root;
        copy.disarm = this.disarm;
        copy.silence = this.silence;
        copy.interrupt = this.interrupt;
        copy.expiryTick = this.expiryTick;
        copy.startedTick = this.startedTick;
        return copy;
    }

    @Override
    public String toString() {
        return "Stunned{" + this.seconds + "s"
            + (this.root ? ", root" : "") + (this.disarm ? ", disarm" : "") + (this.silence ? ", silence" : "") + "}";
    }
}
