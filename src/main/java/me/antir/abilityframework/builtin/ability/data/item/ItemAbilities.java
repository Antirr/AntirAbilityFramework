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

import javax.annotation.Nullable;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Declares abilities written inline in item files, and reads both ability extensions off a stack.
 *
 * <ul>
 * <li>Declared at load, per item type: declaring recompiles every ability, so a body on a stack
 *     override is never declared.</li>
 * <li>Load-order independent (like {@link ItemAugments}): {@code recompileAbilities} is a no-op before
 *     the ability store's first load, which then picks the declarations up from
 *     {@link DefinitionsRegistry#ABILITIES}.</li>
 * <li>Id: the authored {@code Id}, else {@code item:<itemId>}. A file with the same id wins.</li>
 * </ul>
 */
public final class ItemAbilities
{
    private ItemAbilities() {}

    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Owner token on this pass's declarations, so a reload drops only its own. */
    public static final String OWNER = "item:abilities";

    // ======================== LOAD ========================
    public static void register(EventRegistry eventRegistry) {
        eventRegistry.register(LoadedAssetsEvent.class, ItemExtensionAsset.class, ItemAbilities::onItemExtensionsLoaded);
    }

    /** Walks the whole store, not the event's delta (the delta is one pack's worth). */
    private static void onItemExtensionsLoaded(
        LoadedAssetsEvent<String, ItemExtensionAsset, DefaultAssetMap<String, ItemExtensionAsset>> event)
    {
        int dropped = DefinitionsRegistry.ABILITIES.undefineAll(OWNER);
        Set<String> next = new LinkedHashSet<>();
        boolean stowed = false;

        for (ItemExtensionAsset asset : event.getAssetMap().getAssetMap().values())
        {
            // Grant-only items declare nothing, but their Where decides whether stowed slots are scanned.
            AbilityGrantExtension grants = asset.getOrNull(AbilityGrantExtension.KEYED_CODEC);
            if (grants != null && !grants.isEmpty())
            {
                grants.where().validate(asset.getId());
                stowed |= grants.where().needsStowedScan();
            }

            ItemAbilityExtension inline = asset.getOrNull(ItemAbilityExtension.KEYED_CODEC);
            if (inline == null || inline.isEmpty())
            {
                continue;
            }

            Placement where = inline.where();
            where.validate(asset.getId());
            stowed |= where.needsStowedScan();

            String id = inline.idFor(asset.getId());
            if (!next.add(id))
            {
                LOGGER.atWarning().log("item %s declares ability '%s', which another item already"
                    + " declared; the later body wins", asset.getId(), id);
            }

            // A fresh document per load, so a Parent merge never sees an already-merged body.
            DefinitionsRegistry.ABILITIES.define(id, inline.abilityDocument(), DefinitionsRegistry.Source.ITEM, OWNER);
        }

        // Off unless needed: stowed containers are ~70 slots per entity per tick.
        ItemPlaces.setScanStowed(stowed);

        if (dropped == 0 && next.isEmpty()) return;

        LOGGER.atInfo().log("declared %d ability/abilities defined inline in item files", next.size());
        AbilityModule.recompileAbilities();
    }

    // ======================== READ ========================
    /** The stack's grant block (stack override, else item type), or null when it grants nothing. */
    @Nullable
    public static AbilityGrantExtension grantsOf(@Nullable ItemStack stack)
    {
        if (ItemStack.isEmpty(stack)) return null;

        AbilityGrantExtension grants = ItemExtensions.get(stack, AbilityGrantExtension.KEYED_CODEC);
        return grants != null && !grants.isEmpty() ? grants : null;
    }

    /** The stack's inline ability block, for granting only (a stack override's body is never declared). */
    @Nullable
    public static ItemAbilityExtension inlineOf(@Nullable ItemStack stack)
    {
        if (ItemStack.isEmpty(stack)) return null;

        ItemAbilityExtension inline = ItemExtensions.get(stack, ItemAbilityExtension.KEYED_CODEC);
        return inline != null && !inline.isEmpty() ? inline : null;
    }

    /**
     * The declared id of a stack's inline ability, or null. Checked against the definitions table,
     * since a stack override's own {@code Id} was never declared.
     */
    @Nullable
    public static String declaredIdOf(@Nullable ItemStack stack, ItemAbilityExtension inline)
    {
        if (stack == null) return null;

        String id = inline.idFor(stack.getItemId());
        return DefinitionsRegistry.ABILITIES.isDefined(id) ? id : null;
    }

    /** As above, resolving the extension itself (for {@code "Where": "Use"} interactions naming no ability). */
    @Nullable
    public static String declaredIdOf(@Nullable ItemStack stack)
    {
        ItemAbilityExtension inline = inlineOf(stack);
        return inline != null ? declaredIdOf(stack, inline) : null;
    }
}
