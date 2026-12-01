package me.antir.abilityframework.builtin.ability.data.summon;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Summoned;
import me.antir.abilityframework.codec.Persist;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One owner's relationship with one kind of summon (per ability, so taming once makes every later
 * summoning loyal), plus which bodies of that kind are standing now. A row under
 * {@link SummonTames#TAME}; {@link Persist} derives the codec and deep copy.
 *
 * <ul>
 * <li>Live bodies are stored as UUIDs, since Refs are store indexes and not persistable; summons
 *     survive the owner relogging. Also filed in {@code AbilityRefs} for in-session {@code Tell}/{@code Held}.</li>
 * <li>The recall group is read off each body's {@link Summoned}, never stored here.</li>
 * <li>No bond/experience field: use a registered {@code DataKey} (e.g. {@code Shikigami.Nue.Bond}).</li>
 * </ul>
 */
public final class TameRecord
{
    /** Won by killing it. */
    public static final String TYPE_CONQUER = "Conquer";
    /** Won by beating it down and taking it alive. */
    public static final String TYPE_SUBDUE = "Subdue";
    /** Taken from somebody else who had tamed it. */
    public static final String TYPE_STOLEN = "Stolen";
    /** Never fought for: handed over by a trait, a tree node or a starting kit. */
    public static final String TYPE_GRANTED = "Granted";

    private static final String[] NO_STRINGS = new String[0];
    private static final UUID[] NO_UUIDS = new UUID[0];

    /** The row key. {@code always}: omitted at default it would decode as an unreachable, unkeyed row. */
    @Persist(name = "Id", always = true, doc = "The summon ability this relationship is with.")
    public String abilityId = "";

    @Persist(doc = "Whether the taming step is done; the next summoning spawns loyal.")
    public boolean tamed;

    /** One of the {@code TYPE_*} constants; empty until tamed. */
    @Persist(doc = "How it was won: Conquer, Subdue, Stolen, Granted.")
    public String type = "";

    @Persist(name = "Name", doc = "The name its owner gave it; empty means what the ability calls it.")
    public String nickname = "";

    /**
     * Standing orders default on (a pet that ignores attacks on its owner reads as broken). Fields at
     * their default are not persisted, so only a player's explicit "off" is on disk.
     */
    @Persist(name = "Defend", doc = "Live summons of this kind aggro whoever attacks the owner.")
    public boolean defendOwner = true;

    @Persist(doc = "Live summons of this kind join whatever fight the owner is in.")
    public boolean assist = true;

    /** Gone for good; distinct from {@code !tamed} (not yet won). Set on death by kits that want permadeath. */
    @Persist(doc = "The relationship is over and this kind cannot be summoned again.")
    public boolean lost;

    @Persist(name = "Summoned", doc = "How many times it has been called.")
    public int timesSummoned;

    @Persist(name = "Fallen", doc = "How many times it has died in service.")
    public int timesFallen;

    @Persist(name = "Capacity", doc = "Extra simultaneous summons of this kind beyond the ability's cap.")
    public int capacityBonus;

    /**
     * Lockout armed when the last body of this kind leaves the world. Priced at summon time and
     * stored, because the removal has no cast or value layer to evaluate it.
     */
    @Persist(name = "Recast", doc = "Seconds of lockout armed when this kind's last summon leaves the world.")
    public float recastSeconds;

    @Persist(name = "Live", doc = "UUIDs of this kind's summons currently in the world.")
    public String[] liveUuids = NO_STRINGS;

    /** Parsed {@link #liveUuids}, grown lazily; never persisted or copied. */
    private transient UUID[] parsed = NO_UUIDS;

    public TameRecord() {}

    public TameRecord(String abilityId)
    {
        this.abilityId = abilityId == null ? "" : abilityId;
    }

    public boolean isTamed() {
        return this.tamed && !this.lost;
    }

    // ======================== LIVE BODIES ========================
    public boolean hasLive() {
        return this.liveUuids.length > 0;
    }

    public void addLive(@Nullable UUID uuid)
    {
        if (uuid == null) return;

        int slot = this.liveUuids.length;
        this.liveUuids = Arrays.copyOf(this.liveUuids, slot + 1);
        this.liveUuids[slot] = uuid.toString();
        this.parsed = Arrays.copyOf(this.parsed, slot + 1);
        this.parsed[slot] = uuid;
    }

    public boolean removeLive(@Nullable UUID uuid)
    {
        if (uuid == null) return false;

        String key = uuid.toString();
        for (int i = 0; i < this.liveUuids.length; i++)
        {
            if (!key.equals(this.liveUuids[i])) continue;
            removeLiveAt(i);
            return true;
        }
        return false;
    }

    /** Prunes entries that no longer resolve, then counts the group. Keeps caps correct without death hooks. */
    public int pruneAndCount(ComponentAccessor<EntityStore> access, @Nullable String group)
    {
        syncParsed();

        int alive = 0;
        int kept = 0;
        for (int i = 0; i < this.liveUuids.length; i++)
        {
            Ref<EntityStore> ref = resolve(access, i);
            if (ref == null) continue;

            if (kept != i)
            {
                this.liveUuids[kept] = this.liveUuids[i];
                this.parsed[kept] = this.parsed[i];
            }
            kept++;
            if (inGroup(access, ref, group)) alive++;
        }
        if (kept != this.liveUuids.length)
        {
            this.liveUuids = Arrays.copyOf(this.liveUuids, kept);
            this.parsed = Arrays.copyOf(this.parsed, kept);
        }
        return alive;
    }

    public void forEachLive(ComponentAccessor<EntityStore> access, @Nullable String group,
                            Consumer<Ref<EntityStore>> consumer)
    {
        for (int i = 0; i < this.liveUuids.length; i++)
        {
            Ref<EntityStore> ref = resolve(access, i);
            if (ref != null && inGroup(access, ref, group)) consumer.accept(ref);
        }
    }

    /** By the body's own summon tick, not array order (pruning reorders across unloaded chunks). */
    @Nullable
    public Ref<EntityStore> oldestInGroup(ComponentAccessor<EntityStore> access, @Nullable String group)
    {
        Ref<EntityStore> oldest = null;
        long oldestTick = Long.MAX_VALUE;

        for (int i = 0; i < this.liveUuids.length; i++)
        {
            Ref<EntityStore> ref = resolve(access, i);
            if (ref == null) continue;

            Summoned tag = access.getComponent(ref, Summoned.getComponentType());
            if (tag == null || !tag.isInGroup(group)) continue;
            if (oldest != null && tag.summonedAtTick >= oldestTick) continue;

            oldest = ref;
            oldestTick = tag.summonedAtTick;
        }
        return oldest;
    }

    private static boolean inGroup(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, @Nullable String group)
    {
        if (group == null || group.isEmpty()) return true;
        Summoned tag = access.getComponent(ref, Summoned.getComponentType());
        return tag != null && tag.isInGroup(group);
    }

    private void removeLiveAt(int index)
    {
        syncParsed();

        int last = this.liveUuids.length - 1;
        String[] nextUuids = new String[last];
        UUID[] nextParsed = new UUID[last];
        System.arraycopy(this.liveUuids, 0, nextUuids, 0, index);
        System.arraycopy(this.liveUuids, index + 1, nextUuids, index, last - index);
        System.arraycopy(this.parsed, 0, nextParsed, 0, index);
        System.arraycopy(this.parsed, index + 1, nextParsed, index, last - index);
        this.liveUuids = nextUuids;
        this.parsed = nextParsed;
    }

    /** Decoded and copied rows arrive with an empty cache; the derived schema offers no afterDecode. */
    private void syncParsed()
    {
        if (this.parsed.length != this.liveUuids.length) this.parsed = Arrays.copyOf(this.parsed, this.liveUuids.length);
    }

    @Nullable
    private Ref<EntityStore> resolve(ComponentAccessor<EntityStore> access, int index)
    {
        syncParsed();

        UUID uuid = this.parsed[index];
        if (uuid == null)
        {
            try { uuid = UUID.fromString(this.liveUuids[index]); }
            catch (IllegalArgumentException e) { return null; }
            this.parsed[index] = uuid;
        }

        Ref<EntityStore> ref = access.getExternalData().getRefFromUUID(uuid);
        return ref != null && ref.isValid() ? ref : null;
    }

    @Override
    public String toString()
    {
        return "TameRecord{" + this.abilityId + (this.tamed ? ",tamed" : ",wild") + (this.lost ? ",lost" : "")
            + ",live=" + this.liveUuids.length + "}";
    }
}
