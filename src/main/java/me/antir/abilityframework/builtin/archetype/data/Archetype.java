package me.antir.abilityframework.builtin.archetype.data;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.modules.entitystats.modifier.Modifier;
import com.hypixel.hytale.server.core.modules.entitystats.modifier.StaticModifier;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeService;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Concrete base for all archetypes. Extend this when custom grant/revoke behaviour is needed;
 * use directly (registered under any Type name) for archetypes that are fully described by JSON.
 *
 * <p>Subclasses declare their own {@code CODEC} covering all fields they add and the base fields
 * below.  Declare a {@code BuilderCodec} that covers the type-specific fields in addition to the
 * common ones — the id, asset data, and type tag are handled by the top-level
 * {@link IArchetype#CODEC} ({@link com.hypixel.hytale.assetstore.codec.AssetCodecMapCodec}).
 * Register the codec with {@code IArchetype.CODEC.register("Race", Race.class, Race.CODEC)}.
 *
 * <pre>{@code
 * CODEC = BuilderCodec.builder(Race.class, Race::new)
 *     .append(new KeyedCodec<>("DisplayName", Codec.STRING),  (r, v) -> r.displayName  = v != null ? v : "", r -> r.displayName).add()
 *     .append(new KeyedCodec<>("Description", Codec.STRING),  (r, v) -> r.description  = v != null ? v : "", r -> r.description).add()
 *     .append(new KeyedCodec<>("MaxLevel",    Codec.INTEGER), (r, v) -> r.maxLevel     = v != null ? v : 0,  r -> r.maxLevel   ).add()
 *     .append(new KeyedCodec<>("XpPerLevel",  Codec.INTEGER), (r, v) -> r.xpPerLevel   = v != null ? v : 0,  r -> r.xpPerLevel ).add()
 *     .append(new KeyedCodec<>("Attributes",  new ArrayCodec<>(AttributeEntry.CODEC, AttributeEntry[]::new)),
 *             (r, v) -> r.attributes = v != null ? v : new AttributeEntry[0], r -> r.attributes).add()
 *     .append(new KeyedCodec<>("Stats",       new ArrayCodec<>(StatEntry.CODEC, StatEntry[]::new)),
 *             (r, v) -> r.stats = v != null ? v : new StatEntry[0], r -> r.stats).add()
 *     .append(new KeyedCodec<>("GrantedArchetypes", Codec.STRING_ARRAY),
 *             (r, v) -> r.grantedArchetypes = v != null ? v : new String[0], r -> r.grantedArchetypes).add()
 *     // ... type-specific fields ...
 *     .build();
 * }</pre>
 */
public class Archetype implements IArchetype
{
    public static final BuilderCodec<Archetype> CODEC;

    protected String id = "";
    protected String displayName = "";
    protected String description = "";
    protected int maxLevel = 0;
    protected int xpPerLevel = 0;
    protected AssetExtraInfo.Data data;

    /** AntirAttributes modifiers applied on grant, removed on revoke. */
    protected AttributeEntry[] attributes = new AttributeEntry[0];

    /** Hytale EntityStat modifiers applied on grant, removed on revoke. */
    protected StatEntry[] stats = new StatEntry[0];

    /** IDs of other archetypes granted/revoked alongside this one. */
    protected String[] grantedArchetypes = new String[0];

    protected Archetype() {}

    @Nonnull
    @Override
    public String getId() {
        return id;
    }

    @Override
    public void setId(@Nonnull String id) {
        this.id = id;
    }

    @Nullable
    @Override
    public AssetExtraInfo.Data getAssetData() {
        return data;
    }

    @Override
    public void setAssetData(@Nullable AssetExtraInfo.Data data) {
        this.data = data;
    }

    @Nonnull
    @Override
    public String getDisplayName() {
        return displayName;
    }

    @Nonnull
    @Override
    public String getDescription() {
        return description;
    }

    @Override
    public int getMaxLevel() {
        return maxLevel;
    }

    @Override
    public int getXpPerLevel() {
        return xpPerLevel;
    }

    @Nonnull
    public AttributeEntry[] getAttributes() {
        return attributes;
    }

    @Nonnull
    public StatEntry[] getStats() {
        return stats;
    }

    @Nonnull
    public String[] getGrantedArchetypes() {
        return grantedArchetypes;
    }

    @Override
    public void onGranted(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        applyAttributes(attributes, id, ref, cmd);
        applyStats(stats, id, ref, cmd);
        grantArchetypeIds(grantedArchetypes, ref, store, cmd);
    }

    @Override
    public void onRevoked(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        removeAttributes(attributes, id, ref, cmd);
        removeStats(stats, id, ref, cmd);
        revokeArchetypeIds(grantedArchetypes, ref, store, cmd);
    }

    // ── Static helpers (reused by subclasses and inner types like TypeEntry) ──

    /**
     * Applies each {@link AttributeEntry} as a modifier keyed by
     * {@code keyPrefix + "_" + index + "_" + entry.typeId}.
     *
     * <p>The array INDEX is part of the key, not decoration: an archetype routinely wants two entries
     * on one attribute — an ADDITIVE to lift the floor and a MULTIPLICATIVE to lift the ceiling — and
     * keying on the attribute id alone made the second silently overwrite the first, so only the last
     * entry per attribute ever landed. Apply and remove walk the same array in the same order, so the
     * indices line up and a revoke still reverses a grant exactly.
     *
     * <p>Forced to {@link AttributeModifier.PersistenceType#KEEP}: an archetype grant (race, faction,
     * grade) lasts as long as the archetype is held, and only a grant/revoke re-applies it — a death
     * wipe would take it with no event to restore it.
     */
    public static void applyAttributes(@Nonnull AttributeEntry[] entries, @Nonnull String keyPrefix, @Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor)
    {
        for (int i = 0; i < entries.length; i++)
        {
            AttributeEntry entry = entries[i];
            if (entry.typeId == null || entry.modifier == null) continue;
            AttributeService.putModifier(ref, accessor, entry.typeId, attributeKey(keyPrefix, i, entry.typeId), entry.modifier.keep());
        }
    }

    /**
     * Removes the modifier applied by {@link #applyAttributes} for each entry.
     * INSTANT-type modifiers are not stored and so are not removed here.
     */
    public static void removeAttributes(@Nonnull AttributeEntry[] entries, @Nonnull String keyPrefix, @Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor)
    {
        for (int i = 0; i < entries.length; i++)
        {
            AttributeEntry entry = entries[i];
            if (entry.typeId == null || entry.modifier == null) continue;
            if (entry.modifier.getApplicationType() == AttributeModifier.ApplicationType.INSTANT) continue;
            AttributeService.removeModifier(ref, accessor, entry.typeId, attributeKey(keyPrefix, i, entry.typeId));
        }
    }

    private static String attributeKey(@Nonnull String keyPrefix, int index, @Nonnull String typeId) {
        return keyPrefix + "_" + index + "_" + typeId;
    }

    /**
     * Applies each {@link StatEntry} as a modifier keyed by
     * {@code keyPrefix + "_" + index + "_" + entry.typeId}. Indexed for the same reason
     * {@link #applyAttributes} is — two entries on one stat must not overwrite one another.
     */
    public static void applyStats(@Nonnull StatEntry[] entries, @Nonnull String keyPrefix, @Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        EntityStatMap statMap = cmd.getComponent(ref, EntityStatMap.getComponentType());
        if (statMap == null) return;
        for (int i = 0; i < entries.length; i++)
        {
            StatEntry entry = entries[i];
            if (entry.typeId == null) continue;
            int statIndex = EntityStatType.getAssetMap().getIndex(entry.typeId);
            if (statIndex < 0) continue;
            statMap.putModifier(statIndex, attributeKey(keyPrefix, i, entry.typeId), entry.toModifier());
        }
    }

    /**
     * Removes the modifier applied by {@link #applyStats} for each entry.
     */
    public static void removeStats(@Nonnull StatEntry[] entries, @Nonnull String keyPrefix, @Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        EntityStatMap statMap = cmd.getComponent(ref, EntityStatMap.getComponentType());
        if (statMap == null) return;
        for (int i = 0; i < entries.length; i++)
        {
            StatEntry entry = entries[i];
            if (entry.typeId == null) continue;
            int statIndex = EntityStatType.getAssetMap().getIndex(entry.typeId);
            if (statIndex < 0) continue;
            statMap.removeModifier(statIndex, attributeKey(keyPrefix, i, entry.typeId));
        }
    }

    /** Grants each archetype ID via {@link ArchetypeService#grant}. */
    public static void grantArchetypeIds(@Nonnull String[] ids, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        for (String archetypeId : ids)
        {
            IArchetype archetype = ArchetypeService.get(archetypeId);
            if (archetype != null) ArchetypeService.grant(archetype, ref, store, cmd);
        }
    }

    /** Revokes each archetype ID via {@link ArchetypeService#revoke}. */
    public static void revokeArchetypeIds(@Nonnull String[] ids, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        for (String archetypeId : ids)
        {
            IArchetype archetype = ArchetypeService.get(archetypeId);
            if (archetype != null) ArchetypeService.revoke(archetype, ref, store, cmd);
        }
    }

    /**
     * An AntirAttributes modifier applied to the entity when this archetype is granted.
     * Key used in {@link AttributeService}: {@code archetypeId + "_" + typeId}.
     */
    public static class AttributeEntry
    {
        public static final BuilderCodec<AttributeEntry> CODEC;
        private String typeId;
        private AttributeModifier modifier;

        public AttributeEntry() {}

        public String getTypeId() {
            return typeId;
        }

        public AttributeModifier getModifier() {
            return modifier;
        }

        static
        {
            CODEC = BuilderCodec.builder(AttributeEntry.class, AttributeEntry::new)
                    .append(new KeyedCodec<>("TypeId", Codec.STRING), (e, value) -> e.typeId = value, e -> e.typeId).add()
                    .append(new KeyedCodec<>("Modifier", AttributeModifier.CODEC), (e, value) -> e.modifier = value, e -> e.modifier).add()
                    .build();
        }
    }

    /**
     * A Hytale EntityStat modifier applied to the entity when this archetype is granted.
     * Key used in {@link EntityStatMap}: {@code archetypeId + "_" + typeId}.
     */
    public static class StatEntry
    {
        public static final BuilderCodec<StatEntry> CODEC;
        private String typeId;
        private Modifier.ModifierTarget target = Modifier.ModifierTarget.MAX;
        private StaticModifier.CalculationType calcType = StaticModifier.CalculationType.ADDITIVE;
        float amount;

        public StatEntry() {}

        public String getTypeId() {
            return typeId;
        }

        public StaticModifier toModifier()
        {
            return new StaticModifier(target, calcType, amount);
        }

        static
        {
            CODEC = BuilderCodec.builder(StatEntry.class, StatEntry::new)
                    .append(new KeyedCodec<>("TypeId", Codec.STRING), (entry, value) -> entry.typeId = value, e -> e.typeId).add()
                    .append(new KeyedCodec<>("Target", new EnumCodec<>(Modifier.ModifierTarget.class)), (e, value) -> e.target   = value != null ? value : Modifier.ModifierTarget.MAX, entry -> entry.target).add()
                    .append(new KeyedCodec<>("CalculationType", new EnumCodec<>(StaticModifier.CalculationType.class)), (entry, value) -> entry.calcType = value != null ? value : StaticModifier.CalculationType.ADDITIVE, entry -> entry.calcType).add()
                    .append(new KeyedCodec<>("Amount", Codec.FLOAT), (entry, value) -> entry.amount = value != null ? value : 0f, entry -> entry.amount).add()
                    .build();
        }
    }

    static
    {
        CODEC = BuilderCodec.builder(Archetype.class, Archetype::new)
                .append(new KeyedCodec<>("DisplayName", Codec.STRING), (archetype, value) -> archetype.displayName = value != null ? value : "", archetype -> archetype.displayName).add()
                .append(new KeyedCodec<>("Description", Codec.STRING), (archetype, value) -> archetype.description = value != null ? value : "", archetype -> archetype.description).add()
                .append(new KeyedCodec<>("MaxLevel", Codec.INTEGER), (archetype, value) -> archetype.maxLevel    = value != null ? value : 0,  archetype -> archetype.maxLevel).add()
                .append(new KeyedCodec<>("XpPerLevel", Codec.INTEGER), (archetype, value) -> archetype.xpPerLevel  = value != null ? value : 0,  archetype -> archetype.xpPerLevel).add()
                .append(new KeyedCodec<>("Attributes", new ArrayCodec<>(AttributeEntry.CODEC, AttributeEntry[]::new)), (archetype, value) -> archetype.attributes = value != null ? value : new AttributeEntry[0], archetype -> archetype.attributes).add()
                .append(new KeyedCodec<>("Stats", new ArrayCodec<>(StatEntry.CODEC, StatEntry[]::new)), (archetype, value) -> archetype.stats = value != null ? value : new StatEntry[0], archetype -> archetype.stats).add()
                .append(new KeyedCodec<>("GrantedArchetypes", Codec.STRING_ARRAY), (archetype, value) -> archetype.grantedArchetypes = value != null ? value : new String[0], archetype -> archetype.grantedArchetypes).add()
                .build();
    }
}
