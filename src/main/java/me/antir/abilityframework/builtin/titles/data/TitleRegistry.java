package me.antir.abilityframework.builtin.titles.data;

import me.antir.abilityframework.builtin.titles.tag.Tag;
import me.antir.abilityframework.builtin.titles.data.requirement.ITitleRequirement;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pre-built lookup indices over the loaded {@link Title} and {@link TitleSynergy} asset maps.
 * Built once via {@link Title#buildRegistry()} after assets finish loading.
 *
 * <p>Access via {@link Title#getRegistry()}.
 */
public final class TitleRegistry
{
    // ── Consumer interfaces (forEachWithMeta pattern — pass context as param, no lambda captures) ──

    @FunctionalInterface
    public interface TitleConsumer<M>
    {
        void accept(Title title, M meta);
    }

    @FunctionalInterface
    public interface TitleRequirementConsumer<R extends ITitleRequirement, M>
    {
        void accept(Title title, R requirement, int requirementIndex, M meta);
    }

    @FunctionalInterface
    public interface SynergyConsumer<M>
    {
        void accept(TitleSynergy synergy, M meta);
    }

    // ── Indices ────────────────────────────────────────────────────────────────────────────────────

    /** filteredByType[RequirementClass][filterKey] → entries */
    private final Map<Class<?>, Map<Object, List<ReqEntry<?>>>> filteredByType = new HashMap<>();

    /** synergyByTitleId[requiredTitleId] → synergies */
    private final Map<String, List<TitleSynergy>> synergyByTitleId = new HashMap<>();

    /** synergyByTag[requiredTag] → synergies */
    private final Map<Tag, List<TitleSynergy>> synergyByTag = new HashMap<>();

    /** titlesByTag[tag] → titles */
    private final Map<Tag, List<Title>> titlesByTag = new HashMap<>();

    private List<TitleSynergy> allSynergies = new ArrayList<>();

    // ── Build ──────────────────────────────────────────────────────────────────────────────────────

    void build()
    {
        Collection<Title> titles = Title.getAssetMap().getAssetMap().values();
        for (Title title : titles)
        {
            ITitleRequirement[] reqs = title.getRequirements();
            for (int i = 0; i < reqs.length; i++)
            {
                if (reqs[i] instanceof ITitleRequirement.FilterableRequirement<?> filterable)
                {
                    filteredByType
                        .computeIfAbsent(reqs[i].getClass(), k -> new HashMap<>())
                        .computeIfAbsent(filterable.getFilterKey(), k -> new ArrayList<>())
                        .add(new ReqEntry<>(title, reqs[i], i));
                }
            }
            for (Tag tag : title.getTags())
                titlesByTag.computeIfAbsent(tag, k -> new ArrayList<>()).add(title);
        }

        allSynergies = new ArrayList<>(TitleSynergy.getAssetMap().getAssetMap().values());
        for (TitleSynergy synergy : allSynergies)
        {
            for (String id : synergy.getRequiredTitles())
                synergyByTitleId.computeIfAbsent(id, k -> new ArrayList<>()).add(synergy);
            for (Tag tag : synergy.getRequiredTags())
                synergyByTag.computeIfAbsent(tag, k -> new ArrayList<>()).add(synergy);
        }
    }

    // ── forEach ────────────────────────────────────────────────────────────────────────────────────

    /**
     * Iterates all titles that have a {@link ITitleRequirement.FilterableRequirement} matching
     * {@code filter.getClass()} and {@code filter.getFilterKey()}.
     * Pass a lightweight key-only instance via the {@code forXxx()} factory on the requirement class.
     */
    @SuppressWarnings("unchecked")
    public <R extends ITitleRequirement.FilterableRequirement<K>, K, M> void forEachTitleWithRequirement(
            @Nonnull R filter, M meta, @Nonnull TitleRequirementConsumer<R, M> consumer)
    {
        Map<Object, List<ReqEntry<?>>> byKey = filteredByType.get(filter.getClass());
        if (byKey == null) return;
        List<ReqEntry<?>> entries = byKey.get(filter.getFilterKey());
        if (entries == null) return;
        for (int i = 0; i < entries.size(); i++)
        {
            ReqEntry<R> e = (ReqEntry<R>) entries.get(i);
            consumer.accept(e.title, e.requirement, e.index, meta);
        }
    }

    /** Iterates all synergies. */
    public <M> void forEachSynergy(M meta, @Nonnull SynergyConsumer<M> consumer)
    {
        for (int i = 0; i < allSynergies.size(); i++)
            consumer.accept(allSynergies.get(i), meta);
    }

    /**
     * Iterates only synergies that could be affected by equipping or unequipping a title
     * with the given ID and tags. Covers both title-ID-based and tag-based synergies.
     * Duplicates are possible but {@link TitleSynergy#isConditionMet} is idempotent.
     */
    public <M> void forEachSynergyFor(
            @Nonnull String titleId, @Nonnull Tag[] titleTags, M meta, @Nonnull SynergyConsumer<M> consumer)
    {
        List<TitleSynergy> byId = synergyByTitleId.get(titleId);
        if (byId != null)
            for (int i = 0; i < byId.size(); i++) consumer.accept(byId.get(i), meta);

        for (Tag tag : titleTags)
        {
            List<TitleSynergy> byTag = synergyByTag.get(tag);
            if (byTag != null)
                for (int i = 0; i < byTag.size(); i++) consumer.accept(byTag.get(i), meta);
        }
    }

    /** Iterates all titles that carry {@code tag}. */
    public <M> void forEachTitleByTag(@Nonnull String tag, M meta, @Nonnull TitleConsumer<M> consumer)
    {
        List<Title> tagged = titlesByTag.get(Tag.of(tag));
        if (tagged == null) return;
        for (int i = 0; i < tagged.size(); i++) consumer.accept(tagged.get(i), meta);
    }

    // ── Internal ───────────────────────────────────────────────────────────────────────────────────

    private record ReqEntry<R extends ITitleRequirement>(Title title, R requirement, int index) {}
}
