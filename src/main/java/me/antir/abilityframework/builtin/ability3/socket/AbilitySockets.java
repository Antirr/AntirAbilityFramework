package me.antir.abilityframework.builtin.ability3.socket;

import me.antir.abilityframework.builtin.ability3.component.book.AbilityModifiers;
import me.antir.abilityframework.builtin.ability3.core.program.ModifierLedger;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.asset.ModifierAsset;

import java.util.ArrayList;
import java.util.List;

/**
 * The runtime modifier-socket layer, self-contained on top of three generic seams — no
 * socket state lives in the core schemas:
 *
 * <ul>
 *   <li><b>Capacity</b>: authored on {@link SocketableAbilityAsset} ({@code "Type":
 *       "SocketableAbility"}, {@code "Sockets": N}); plain abilities are not socketable.</li>
 *   <li><b>Ownership pool</b>: {@code AbilityData} flags ({@code ModOwned:<modifierId>}) —
 *       owning a modifier applies nothing by itself.</li>
 *   <li><b>Sockets</b>: {@link AbilityModifiers} grants scoped to one ability (source
 *       {@code "ability:<abilityId>"}), which the variant resolver applies to exactly that
 *       ability, Target ignored. Slotting/unslotting therefore recompiles through the
 *       existing cached-variant path with no extra machinery.</li>
 * </ul>
 */
public final class AbilitySockets
{
    /** The ability map "Type" key SocketableAbilityAsset registers under. */
    public static final String TYPE = "SocketableAbility";
    private static final String OWNED_PREFIX = "ModOwned:";

    private AbilitySockets() {}

    /** Registers the SocketableAbility asset type. Call from plugin setup, before assets load. */
    public static void bootstrap()
    {
        AbilityRegistries.registerAbilityType(TYPE, SocketableAbilityAsset.class, SocketableAbilityAsset.CODEC);
    }

    public enum Result
    {
        OK,
        NOT_OWNED,
        NOT_SOCKETABLE,
        ALREADY_SOCKETED,
        FULL,
        NOT_SOCKETED
    }

    /** The ability's authored socket capacity; 0 for non-Socketable assets. */
    public static int capacity(String abilityId)
    {
        return AbilityDefinitions.getAsset(abilityId) instanceof SocketableAbilityAsset socketable
            ? socketable.sockets() : 0;
    }

    // ---- ownership pool (AbilityData flags) ------------------------------------------

    public static boolean isOwned(AbilityData data, String modifierId) {
        return data != null && data.hasFlag(ownedKey(modifierId));
    }

    /** Adds the modifier to the owned pool. @return false if already owned. */
    public static boolean learn(AbilityData data, String modifierId)
    {
        if (isOwned(data, modifierId)) return false;
        data.setFlag(ownedKey(modifierId));
        return true;
    }

    /**
     * Removes the modifier from the pool and drops EVERY ledger grant of it — which
     * unsockets it everywhere (socket grants are just scoped grants). @return false if
     * not owned.
     */
    public static boolean unlearn(AbilityData data, AbilityModifiers ledger, String modifierId)
    {
        if (!isOwned(data, modifierId)) return false;
        data.clearFlag(ownedKey(modifierId));
        if (ledger != null) ledger.unlearnModifier(modifierId);
        return true;
    }

    /** Owned modifier ids, resolved by scanning the modifier asset map (bounded, command-path only). */
    public static List<String> owned(AbilityData data)
    {
        List<String> result = new ArrayList<>();
        var map = ModifierAsset.getAssetMap();
        if (data == null || map == null) return result;
        for (String id : map.getAssetMap().keySet())
            if (data.hasFlag(ownedKey(id))) result.add(id);
        return result;
    }

    // ---- sockets (scoped ledger grants) ------------------------------------------------

    public static String[] socketedFor(AbilityModifiers ledger, String abilityId) {
        return ledger != null ? ledger.modifiersScopedTo(abilityId) : new String[0];
    }

    public static boolean isSocketed(AbilityModifiers ledger, String abilityId, String modifierId)
    {
        for (String id : socketedFor(ledger, abilityId))
            if (id.equalsIgnoreCase(modifierId)) return true;

        return false;
    }

    /** Sockets an owned modifier into a socketable ability; the next cast runs the new variant. */
    public static Result slot(AbilityModifiers ledger, AbilityData data, String abilityId, String modifierId)
    {
        if (!isOwned(data, modifierId)) return Result.NOT_OWNED;
        int capacity = capacity(abilityId);
        if (capacity <= 0) return Result.NOT_SOCKETABLE;
        if (isSocketed(ledger, abilityId, modifierId)) return Result.ALREADY_SOCKETED;
        if (socketedFor(ledger, abilityId).length >= capacity) return Result.FULL;
        ledger.learnModifier(modifierId, ModifierLedger.scopedSource(abilityId));
        return Result.OK;
    }

    /** Removes one socketed modifier (it stays in the owned pool). */
    public static Result unslot(AbilityModifiers ledger, String abilityId, String modifierId)
    {
        return ledger != null && ledger.unlearnModifier(modifierId, ModifierLedger.scopedSource(abilityId))
            ? Result.OK : Result.NOT_SOCKETED;
    }

    /**
     * Replaces one socketed modifier with another owned one. All preconditions are
     * checked before anything changes, so a failed swap never half-applies.
     */
    public static Result swap(AbilityModifiers ledger, AbilityData data, String abilityId, String out, String in)
    {
        if (!isSocketed(ledger, abilityId, out)) return Result.NOT_SOCKETED;
        if (!isOwned(data, in)) return Result.NOT_OWNED;
        if (isSocketed(ledger, abilityId, in)) return Result.ALREADY_SOCKETED;
        ledger.unlearnModifier(out, ModifierLedger.scopedSource(abilityId));
        ledger.learnModifier(in, ModifierLedger.scopedSource(abilityId));
        return Result.OK;
    }

    private static int ownedKey(String modifierId) {
        return DataKeys.intern(OWNED_PREFIX + modifierId);
    }
}
