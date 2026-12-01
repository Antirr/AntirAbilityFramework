package me.antir.abilityframework.builtin.ability7.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.compile.CompiledEntity;
import me.antir.abilityframework.builtin.ability7.runtime.CastToken;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * On every entity an ability spawned (D9): the entity's tag and data. Saved only for a {@code Persist} entity; every
 * other carries the engine's non-serialized marker and does not outlive the world it was made in.
 */
public final class Owned implements Component<EntityStore>
{
    @Nullable
    public Ref<EntityStore> ownerRef;
    @Nullable
    public UUID ownerUuid;
    public int entityIndex = -1;
    @Nullable
    public CompiledEntity def;
    public int abilityIndex = -1;
    public int moveIndex = -1;
    public int level = 1;
    public int castId;
    /** The cast it belongs to, or null; ending it leaves the cast's count only if this one joined it. */
    @Nullable
    public CastToken token;
    public boolean joined;
    public float charge;
    public float chargeTime;
    public float chargeRatio;
    public long labelMask;
    public int group;
    public int state;
    public long birthTick;
    /** Tick it ends with Expired; Long.MAX_VALUE = no lifetime. */
    public long endTick = Long.MAX_VALUE;
    public float[] params = new float[0];
    public float[] vars = new float[0];
    /** Set by the end funnel; the lifecycle system finishes the job (hooks, roster, removal). */
    public int pendingEnd = -1;
    public boolean ended;
    /** Per var: the tick it was last written, for {@code Decay}; made on first use. */
    @javax.annotation.Nullable
    public long[] varTouched;
    /** Who {@code Select Once} has hit and when they may be hit again; made on first use. */
    @javax.annotation.Nullable
    public me.antir.abilityframework.builtin.ability7.runtime.HitMemory struck;
    /**
     * Per {@code BreakBlocks Trail} op (by identity): where its figure was anchored and on which tick, so the
     * next run carves the tube between. Made on first use; a copy starts without one (no tube to a stranger's path).
     */
    @javax.annotation.Nullable
    public java.util.IdentityHashMap<Object, double[]> trails;
    /** A body the engine spawned for us (projectile): lifetime and OnSpawn run on its first lifecycle tick. */
    public boolean pendingSpawnHooks;
    /** Its {@code Structure} finished building and {@code On.Built} was sent. */
    public boolean builtSent;
    /** What a {@code Latch} op pinned it to (a bitten body), which an {@code Orbit} with {@code Around: Latched} circles. */
    @javax.annotation.Nullable
    public Ref<EntityStore> latched;
    /** Facing at spawn or launch, for Travel. */
    public float dirX, dirY, dirZ;

    // ======================== PERSISTENCE ========================
    /** Its owner was a player when it was made (a host's OwnerAway policy reads it). */
    public boolean ownerIsPlayer;
    /** Its owner left without dying and it is waiting for them ({@code OwnerAway: Wait/Host}): frozen until they are back. */
    public boolean away;
    /** Ticking-world ticks it has waited. */
    public long awayTicks;
    /**
     * Ticks of life left and ticks of age as of the last lifecycle refresh: what a save writes, because the world tick
     * starts over at every launch and an absolute tick would mean nothing after one. -1 left = no lifetime.
     */
    public long lifeLeft = -1, age;
    /** Came off disk and has not been rebuilt yet (definition, parts, owner). */
    public boolean loaded;
    /** Decoded names, resolved by the load system (ids are session-scoped). */
    @Nullable
    public String savedEntity, savedAbility, savedGroup, savedState;

    public static final BuilderCodec<Owned> CODEC = BuilderCodec.builder(Owned.class, Owned::new)
        .append(new KeyedCodec<>("Entity", Codec.STRING), (o, v) -> o.savedEntity = v, o -> o.def != null ? o.def.id : o.savedEntity).add()
        .append(new KeyedCodec<>("Ability", Codec.STRING), (o, v) -> o.savedAbility = v, Owned::abilityName).add()
        .append(new KeyedCodec<>("Group", Codec.STRING), (o, v) -> o.savedGroup = v, o -> o.group != 0 ? Symbols.name(o.group) : o.savedGroup).add()
        .append(new KeyedCodec<>("State", Codec.STRING), (o, v) -> o.savedState = v,
            o -> o.def != null && o.state >= 0 && o.state < o.def.states.length ? o.def.states[o.state] : o.savedState).add()
        .append(new KeyedCodec<>("Owner", Codec.UUID_BINARY), (o, v) -> o.ownerUuid = v, o -> o.ownerUuid).add()
        .append(new KeyedCodec<>("OwnerIsPlayer", Codec.BOOLEAN), (o, v) -> o.ownerIsPlayer = v != null && v, o -> o.ownerIsPlayer).add()
        .append(new KeyedCodec<>("Level", Codec.INTEGER), (o, v) -> o.level = v != null ? v : 1, o -> o.level).add()
        .append(new KeyedCodec<>("Charge", Codec.FLOAT), (o, v) -> o.charge = v != null ? v : 0f, o -> o.charge).add()
        .append(new KeyedCodec<>("ChargeTime", Codec.FLOAT), (o, v) -> o.chargeTime = v != null ? v : 0f, o -> o.chargeTime).add()
        .append(new KeyedCodec<>("ChargeRatio", Codec.FLOAT), (o, v) -> o.chargeRatio = v != null ? v : 0f, o -> o.chargeRatio).add()
        .append(new KeyedCodec<>("Params", Codec.FLOAT_ARRAY), (o, v) -> o.params = v != null ? v : new float[0], o -> o.params).add()
        .append(new KeyedCodec<>("Vars", Codec.FLOAT_ARRAY), (o, v) -> o.vars = v != null ? v : new float[0], o -> o.vars).add()
        .append(new KeyedCodec<>("LifeLeft", Codec.LONG), (o, v) -> o.lifeLeft = v != null ? v : -1L, o -> o.lifeLeft).add()
        .append(new KeyedCodec<>("Age", Codec.LONG), (o, v) -> o.age = v != null ? v : 0L, o -> o.age).add()
        .append(new KeyedCodec<>("Ended", Codec.BOOLEAN), (o, v) -> o.ended = v != null && v, o -> o.ended).add()
        .append(new KeyedCodec<>("Built", Codec.BOOLEAN), (o, v) -> o.builtSent = v != null && v, o -> o.builtSent).add()
        .append(new KeyedCodec<>("Dir", Codec.FLOAT_ARRAY), (o, v) ->
        {
            if (v != null && v.length == 3)
            {
                o.dirX = v[0];
                o.dirY = v[1];
                o.dirZ = v[2];
            }
        }, o -> new float[] { o.dirX, o.dirY, o.dirZ }).add()
        .afterDecode(o -> o.loaded = true)
        .build();

    @Nullable
    private static String abilityName(Owned o)
    {
        if (o.abilityIndex < 0) return o.savedAbility;
        var map = me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset.getAssetMap();
        var asset = map != null ? map.getAsset(o.abilityIndex) : null;
        return asset != null ? asset.getId() : o.savedAbility;
    }

    public boolean live() {
        return !ended && pendingEnd < 0;
    }

    @Override
    public Component<EntityStore> clone()
    {
        Owned c = new Owned();
        c.ownerRef = ownerRef;
        c.ownerUuid = ownerUuid;
        c.entityIndex = entityIndex;
        c.def = def;
        c.abilityIndex = abilityIndex;
        c.moveIndex = moveIndex;
        c.level = level;
        c.castId = castId;
        // A copy answers the same dispel but never joined the count, so its end cannot settle the cast early.
        c.token = token;
        c.charge = charge;
        c.chargeTime = chargeTime;
        c.chargeRatio = chargeRatio;
        c.labelMask = labelMask;
        c.group = group;
        c.state = state;
        c.birthTick = birthTick;
        c.endTick = endTick;
        c.params = params.clone();
        c.vars = vars.clone();
        c.dirX = dirX;
        c.dirY = dirY;
        c.dirZ = dirZ;
        // What a save reads (the save path writes this copy).
        c.ownerIsPlayer = ownerIsPlayer;
        c.away = away;
        c.awayTicks = awayTicks;
        c.lifeLeft = lifeLeft;
        c.age = age;
        c.ended = ended;
        c.pendingEnd = pendingEnd;
        c.builtSent = builtSent;
        c.savedEntity = savedEntity;
        c.savedAbility = savedAbility;
        c.savedGroup = savedGroup;
        c.savedState = savedState;
        return c;
    }
}
