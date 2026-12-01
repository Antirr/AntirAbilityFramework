package me.antir.abilityframework.builtin.ability.components.constructEntities;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaDefs;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaShape;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;

/**
 * A region of space an entity carries, and who is currently standing in it. Separate from
 * {@code ConstructEntity} so the sweep archetype only sees entities with a region, and so it can ride
 * a player (aura), a still construct (zone) or a moving one.
 *
 * <p>Occupants are not saved: a restored area comes back empty and its first sweep fires
 * {@code OnEnter} for everyone inside, reapplying its marks.
 */
public final class Area implements Component<EntityStore>
{
    public static final BuilderCodec<Area> CODEC;

    /** Interned through {@link AreaDefs#NAMES}. */
    public int def;

    /** Resolved against the spawner at attach. */
    public float radius;

    /** Half-height for a box or cylinder. Unread by a sphere. */
    public float height;

    public byte shape = AreaShape.SPHERE;

    /** Resolved at attach; at least one ({@link #arm}). */
    public int intervalTicks = 10;

    public long nextSweepTick;

    /** The spawner's level as of the attach; the owner may be gone or have levelled since. */
    public int level = 1;

    /**
     * Occupants as of the last sweep and the one before, swapped rather than copied so a sweep does
     * not allocate. Keyed by UUID because a {@code Ref}'s index moves and two refs to one entity need
     * not be equal.
     */
    public transient Map<UUID, Ref<EntityStore>> occupants = new Object2ObjectOpenHashMap<>();
    public transient Map<UUID, Ref<EntityStore>> previous = new Object2ObjectOpenHashMap<>();

    /** Set once the leave hooks have run, so a torn-down area cannot release twice. */
    public transient boolean released;

    /** Seconds restored from disk, before there was a tick to turn them into a deadline. */
    private transient float pendingInterval;

    public static ComponentType<EntityStore, Area> getComponentType() {
        return AbilityModule.get().getAreaComponentType();
    }

    /** Null when the file it came from is gone. */
    @Nullable
    public AreaDefinition definition() {
        return AreaDefs.byId(this.def);
    }

    /** Clamped to at least one tick so a small formula cannot make it sweep every tick. */
    public void arm(float seconds, long tick, int tps)
    {
        this.pendingInterval = 0.0f;
        this.intervalTicks = Math.max(1, Math.round(seconds * Math.max(1, tps)));
        this.nextSweepTick = tick;
    }

    /** Turns a restored interval into a live cadence on the first tick; decode has no world tick. */
    public void restoreInterval(long tick, int tps)
    {
        if (this.pendingInterval <= 0.0f)
        {
            if (this.nextSweepTick == 0L) this.nextSweepTick = tick;
            return;
        }
        arm(this.pendingInterval, tick, tps);
    }

    /** How far a spatial query must reach to be certain it has not missed an occupant. */
    public double sweepRadius() {
        return AreaShape.sweepRadius(this.shape, this.radius, this.height);
    }

    /**
     * Hysteresis: an occupant stays until clear of the boundary by {@link AreaShape#EXIT_SLACK}, so
     * standing on the edge does not flicker a mark on and off.
     */
    public boolean contains(double dx, double dy, double dz, boolean wasInside)
    {
        return AreaShape.contains(this.shape, this.radius, this.height, dx, dy, dz,
            wasInside ? AreaShape.EXIT_SLACK : 0.0f);
    }

    /** Exchanges the buffers and empties the one about to be filled. */
    public void swap()
    {
        Map<UUID, Ref<EntityStore>> spare = this.previous;
        this.previous = this.occupants;
        this.occupants = spare;
        this.occupants.clear();
    }

    public boolean isEmpty() {
        return this.occupants.isEmpty();
    }

    // ======================== PERSISTENCE ========================
    // The definition is saved by name: interned ids shift between sessions.
    private String savedDef() {
        return AreaDefs.nameOf(this.def);
    }

    private void setSavedDef(@Nullable String value) {
        this.def = value == null || value.isEmpty() ? 0 : AreaDefs.NAMES.intern(value);
    }

    private Float savedInterval() {
        return this.intervalTicks <= 0 ? null : this.intervalTicks / 20.0f;
    }

    private void setSavedInterval(@Nullable Float value) {
        this.pendingInterval = value != null ? Math.max(0.0f, value) : 0.0f;
    }

    @Override
    public Component<EntityStore> clone()
    {
        Area copy = new Area();
        copy.def = this.def;
        copy.radius = this.radius;
        copy.height = this.height;
        copy.shape = this.shape;
        copy.intervalTicks = this.intervalTicks;
        copy.nextSweepTick = this.nextSweepTick;
        copy.level = this.level;
        // Occupancy deliberately not copied: the clone would fire leave hooks for bodies it never enclosed.
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(Area.class, Area::new)
            .append(new KeyedCodec<>("Def", Codec.STRING), Area::setSavedDef, Area::savedDef)
            .documentation("Which area definition this is, by name.").add()
            .<Integer>append(new KeyedCodec<>("Shape", Codec.INTEGER),
                (a, v) -> a.shape = v != null ? v.byteValue() : AreaShape.SPHERE,
                a -> a.shape == AreaShape.SPHERE ? null : (int) a.shape)
            .documentation("0 sphere, 1 box, 2 cylinder; omitted for a sphere.").add()
            .append(new KeyedCodec<>("Radius", Codec.FLOAT),
                (a, v) -> a.radius = v != null ? v : 0.0f, a -> a.radius == 0.0f ? null : a.radius)
            .documentation("The extent it was stamped with at attach.").add()
            .append(new KeyedCodec<>("Height", Codec.FLOAT),
                (a, v) -> a.height = v != null ? v : 0.0f, a -> a.height == 0.0f ? null : a.height)
            .documentation("Half-height for a box or cylinder.").add()
            .append(new KeyedCodec<>("Interval", Codec.FLOAT), Area::setSavedInterval, Area::savedInterval)
            .documentation("Seconds between sweeps.").add()
            .<Integer>append(new KeyedCodec<>("Level", Codec.INTEGER),
                (a, v) -> a.level = v != null ? Math.max(1, v) : 1, a -> a.level == 1 ? null : a.level)
            .documentation("The level its hooks run at — the spawner's, as of the attach.").add()
            .build();
    }
}
