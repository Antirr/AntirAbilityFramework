package me.antir.abilityframework.builtin.archetype.data;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.codec.AssetCodecMapCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * An archetype that can be granted to an entity — a Class, Race, Technique, etc.
 *
 * <p>Register implementations with {@code IArchetype.CODEC.register("Race", Race.class, Race.CODEC)}.
 * All concrete types should extend {@link Archetype}, which provides the id and asset-data
 * fields required by the codec. JSON files live under {@code Server/Abilities/Archetypes/} and
 * are subdivided by type convention (e.g. {@code Class/warrior.json}, {@code Race/human.json}).
 */
public interface IArchetype extends JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, IArchetype>>
{
    /**
     * Polymorphic asset codec — dispatches on {@code "Type"} field.
     * Register implementations: {@code IArchetype.CODEC.register("Race", Race.class, Race.CODEC)}.
     */
    AssetCodecMapCodec<String, IArchetype> CODEC = new AssetCodecMapCodec<>(
            Codec.STRING,
            IArchetype::setId,
            IArchetype::getId,
            IArchetype::setAssetData,
            IArchetype::getAssetData,
            false
    );

    @Nonnull String getId();
    void setId(@Nonnull String id);

    @Nullable AssetExtraInfo.Data getAssetData();
    void setAssetData(@Nullable AssetExtraInfo.Data data);

    @Nonnull String getDisplayName();
    @Nonnull String getDescription();

    default int getMaxLevel() { return 1; }
    default int getXpPerLevel() { return 0; }
    default boolean isMasterable() { return getMaxLevel() > 1 && getXpPerLevel() > 0; }

    /** Computes the current mastery level from accumulated XP. Returns {@code 0} if not masterable. */
    default int computeLevel(int totalXp)
    {
        if (!isMasterable()) return 0;
        return Math.min(getMaxLevel(), totalXp / getXpPerLevel());
    }

    /** Called by {@link ArchetypeService#grant} once the archetype is recorded on the entity. */
    default void onGranted(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd) {}

    /** Called by {@link ArchetypeService#revoke} before the archetype is removed from the entity. */
    default void onRevoked(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd) {}

    default void onMasteryLevelUp(int oldLevel, int newLevel, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd) {}

    static IArchetype getUnknownFor(String unknownId)
    {
        return new IArchetype()
        {
            @Nonnull @Override public String getId() { return unknownId; }
            @Override public void setId(String id) {}
            @Nullable @Override public AssetExtraInfo.Data getAssetData() { return null; }
            @Override public void setAssetData(AssetExtraInfo.Data data) {}
            @Nonnull @Override public String getDisplayName() { return unknownId; }
            @Nonnull @Override public String getDescription() { return ""; }
        };
    }
}
