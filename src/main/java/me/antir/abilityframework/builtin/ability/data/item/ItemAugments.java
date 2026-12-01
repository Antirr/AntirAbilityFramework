package me.antir.abilityframework.builtin.ability.data.item;

import com.hypixel.hytale.assetstore.event.LoadedAssetsEvent;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.registry.DefinitionsRegistry;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensionAsset;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;
import org.bson.BsonDocument;

import javax.annotation.Nullable;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registers the {@code Define} mod bodies written inside item files, and reads the {@code Augments}
 * extension off a stack.
 *
 * <ul>
 * <li>Registered at load, per item type: a mod is compiled into its targets, so registering one
 *     recompiles every ability. A {@code Define} on a stack override is refused.</li>
 * <li>Load-order independent: {@code recompileAbilities} is a no-op before the ability store's first
 *     load, which then picks registrations up from {@link DefinitionsRegistry#MODS}.</li>
 * <li>Id: the grant's {@code Mod}, else {@code item:<itemId>#<n>}. A file with the same id wins.</li>
 * </ul>
 */
public final class ItemAugments
{
    private ItemAugments() {}

    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Owner token on this pass's declarations, so a reload drops only its own. */
    public static final String OWNER = "item:augments";

    /** Item ids already warned about, so each mistake is logged once. */
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    /** Every {@code Mod} id an item's Augments names, as of the last item store load. */
    private static volatile Set<String> NAMED = Set.of();

    /**
     * Every {@code Mod} id an item's Augments names. The sweep's first pass on an entity clears the Ability7
     * modifiers among them, since their stacks persist with the ability set and the sweep's memory does not.
     */
    public static Set<String> namedMods() {
        return NAMED;
    }

    // ======================== LOAD ========================
    public static void register(EventRegistry eventRegistry) {
        eventRegistry.register(LoadedAssetsEvent.class, ItemExtensionAsset.class, ItemAugments::onItemExtensionsLoaded);
    }

    /** Walks the whole store, not the event's delta (the delta is one pack's worth). */
    private static void onItemExtensionsLoaded(
        LoadedAssetsEvent<String, ItemExtensionAsset, DefaultAssetMap<String, ItemExtensionAsset>> event)
    {
        int dropped = DefinitionsRegistry.MODS.undefineAll(OWNER);
        Set<String> next = new LinkedHashSet<>();
        Set<String> named = new LinkedHashSet<>();

        for (ItemExtensionAsset asset : event.getAssetMap().getAssetMap().values())
        {
            AbilityAugmentExtension augments = asset.getOrNull(AbilityAugmentExtension.KEYED_CODEC);
            if (augments == null || augments.isEmpty()) continue;

            AbilityAugmentExtension.Grant[] grants = augments.grants();
            for (int i = 0; i < grants.length; i++)
            {
                AbilityAugmentExtension.Grant grant = grants[i];
                if (!grant.mod().isEmpty()) named.add(grant.mod());
                BsonDocument define = grant.define();
                if (define == null)
                {
                    if (grant.mod().isEmpty())
                        LOGGER.atWarning().log("item %s declares an Augments grant with neither a Mod id nor a Define body", asset.getId());
                    continue;
                }

                String id = !grant.mod().isEmpty() ? grant.mod() : "item:" + asset.getId() + "#" + i;
                if (!next.add(id))
                {
                    LOGGER.atWarning().log("item %s defines ability mod '%s' twice; the later body wins", asset.getId(), id);
                }
                // Never written back to: a Parent merge is not idempotent.
                DefinitionsRegistry.MODS.define(id, define, DefinitionsRegistry.Source.ITEM, OWNER);
                grant.setRegisteredId(id);
            }
        }

        NAMED = Set.copyOf(named);
        if (dropped == 0 && next.isEmpty()) return;

        LOGGER.atInfo().log("registered %d ability mod(s) defined inline in item files", next.size());
        AbilityModule.recompileAbilities();
    }

    // ======================== READ ========================
    /** The stack's augments (stack override, else item type), or null when it augments nothing. */
    @Nullable
    public static AbilityAugmentExtension of(@Nullable ItemStack stack)
    {
        if (ItemStack.isEmpty(stack)) return null;

        AbilityAugmentExtension augments = ItemExtensions.get(stack, AbilityAugmentExtension.KEYED_CODEC);
        return augments != null && !augments.isEmpty() ? augments : null;
    }

    /** Warns once about a grant that reaches no mod (a {@code Define} on a stack). */
    public static void warnUnresolved(@Nullable ItemStack stack, AbilityAugmentExtension.Grant grant)
    {
        String itemId = stack != null ? stack.getItemId() : "?";
        if (!WARNED.add(itemId + "#" + grant.mod())) return;

        LOGGER.atWarning().log("item %s carries an Augments grant that reaches no mod ('%s')"
            + " — a Define body written onto a STACK is never registered; name a Mod id instead", itemId, grant.mod());
    }
}
