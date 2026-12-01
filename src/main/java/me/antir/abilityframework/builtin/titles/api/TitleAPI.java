package me.antir.abilityframework.builtin.titles.api;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.titles.data.requirement.TierProgressRequirement;
import me.antir.abilityframework.builtin.titles.components.RequirementProgressComponent;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;
import me.antir.abilityframework.builtin.titles.systems.TitleKillCheck;
import me.antir.abilityframework.builtin.titles.data.ITitle;
import me.antir.abilityframework.builtin.titles.data.Title;
import me.antir.abilityframework.builtin.titles.data.requirement.ITitleRequirement;
import me.antir.abilityframework.builtin.titles.api.events.TitleEquipEvent;
import me.antir.abilityframework.builtin.titles.api.events.TitleEquipEvent.TitleEquipEventType;
import me.antir.abilityframework.builtin.titles.api.events.TitleGrantEvent;
import me.antir.abilityframework.builtin.titles.api.events.TitleGrantEvent.TitleGrantEventType;
import me.antir.abilityframework.builtin.titles.systems.TitleTierProgressCheck;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Static utilities for common title operations.
 * All mutating methods fire the appropriate cancellable event so any registered
 * listener can observe or veto the action.
 */
public final class TitleAPI
{
    /** Runtime titles created via the admin UI — kept separate from the JSON asset accessor. */
    private static final ConcurrentHashMap<String, Title> runtimeTitles = new ConcurrentHashMap<>();

    private TitleAPI() {}

    // ── Events ────────────────────────────────────────────────────────────────

    public static void grantTitle(Ref<EntityStore> ref, ComponentAccessor<EntityStore> accessor, ITitle title)
    {
        accessor.invoke(ref, new TitleGrantEvent(title, TitleGrantEventType.GRANT));
    }

    public static void revokeTitle(Ref<EntityStore> ref, ComponentAccessor<EntityStore> accessor, ITitle title)
    {
        accessor.invoke(ref, new TitleGrantEvent(title, TitleGrantEventType.REMOVE));
    }

    public static void equipTitle(Ref<EntityStore> ref, ComponentAccessor<EntityStore> accessor, ITitle title)
    {
        accessor.invoke(ref, new TitleEquipEvent(title, TitleEquipEventType.EQUIP));
    }

    public static void unequipTitle(Ref<EntityStore> ref, ComponentAccessor<EntityStore> accessor, ITitle title)
    {
        accessor.invoke(ref, new TitleEquipEvent(title, TitleEquipEventType.UNEQUIP));
    }

    // ── Tier progression ──────────────────────────────────────────────────────

    /**
     * Adds XP toward a {@link TierProgressRequirement} chain.
     * If the threshold is reached the current tier is revoked and the next tier is granted
     * (and re-equipped if applicable). Intended to be called from non-kill event handlers
     * such as fishing, mining, or crafting; kill-driven XP is handled by
     * {@link TitleKillCheck} automatically.
     */
    public static void addTierXp(Ref<EntityStore> ref, ComponentAccessor<EntityStore> accessor,
                                  String progressKey, int amount)
    {
        TitleTierProgressCheck.addXp(ref, accessor, progressKey, amount);
    }

    // ── Asset lookup ──────────────────────────────────────────────────────────

    /**
     * Looks up a title by ID, checking the JSON asset store first,
     * then admin-created runtime titles.
     */
    @Nullable
    public static ITitle getTitle(@Nonnull String titleId)
    {
        Title assetTitle = Title.getAssetMap().getAsset(titleId);
        if (assetTitle != null) return assetTitle;
        return runtimeTitles.get(titleId);
    }

    /**
     * Looks up a concrete {@link Title} by ID across both the asset store and
     * the runtime map. Use {@link #getTitle} when only {@link ITitle} is needed.
     */
    @Nullable
    public static Title getTitleAsset(@Nonnull String titleId)
    {
        Title assetTitle = Title.getAssetMap().getAsset(titleId);
        if (assetTitle != null) return assetTitle;
        return runtimeTitles.get(titleId);
    }

    // ── Runtime title registry ────────────────────────────────────────────────

    /**
     * Registers a title that was created at runtime (e.g. via the admin UI).
     * Runtime titles live alongside JSON-loaded titles and can be granted/equipped normally.
     * Overwrites any existing entry with the same ID.
     */
    public static void registerRuntimeTitle(@Nonnull Title title)
    {
        runtimeTitles.put(title.getId(), title);
    }

    /** Removes a runtime title by ID. No-op if the ID is not a runtime title. */
    public static void unregisterRuntimeTitle(@Nonnull String titleId)
    {
        runtimeTitles.remove(titleId);
    }

    /** Returns true if the given ID belongs to a runtime (admin-created) title. */
    public static boolean isRuntimeTitle(@Nonnull String titleId)
    {
        return runtimeTitles.containsKey(titleId);
    }

    /** Read-only view of all runtime titles, ordered by insertion. */
    @Nonnull
    public static Collection<Title> getRuntimeTitles()
    {
        return Collections.unmodifiableCollection(runtimeTitles.values());
    }

    // ── Query helpers ─────────────────────────────────────────────────────────

    public static boolean hasTitle(Ref<EntityStore> ref, ComponentAccessor<EntityStore> accessor, String titleId)
    {
        TitleComponent titleComp = accessor.getComponent(ref, TitleComponent.getComponentType());
        return titleComp != null && titleComp.hasTitle(titleId);
    }

    /**
     * Returns the current progress value for a specific requirement on a title,
     * or 0 if the component or title is missing.
     */
    public static int getRequirementProgress(Ref<EntityStore> ref, ComponentAccessor<EntityStore> accessor,
                                             String titleId, int requirementIndex)
    {
        RequirementProgressComponent progressComp = accessor.getComponent(ref, RequirementProgressComponent.getComponentType());
        if (progressComp == null) return 0;
        Title title = Title.getAssetMap().getAsset(titleId);
        if (title == null) return 0;
        ITitleRequirement[] requirements = title.getRequirements();
        if (requirementIndex >= requirements.length) return 0;
        ITitleRequirement requirement = requirements[requirementIndex];
        return progressComp.getProgress(requirement.progressKey(titleId, requirementIndex));
    }
}
