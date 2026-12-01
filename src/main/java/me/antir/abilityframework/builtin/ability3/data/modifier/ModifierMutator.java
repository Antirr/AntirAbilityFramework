package me.antir.abilityframework.builtin.ability3.data.modifier;

import com.hypixel.hytale.codec.ExtraInfo;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.control.ChanneledAction;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability3.data.asset.ModifierAsset;
import me.antir.abilityframework.builtin.ability3.data.asset.MoveDef;
import me.antir.abilityframework.builtin.ability3.data.asset.StateDef;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Applies modifiers' structural edits — whole-move injection ({@code AddMoves}) and action-list
 * rewrites ({@code Mutate}) — to a CLONED ability asset before the variant compile: talents can
 * add dispatchable moves and append/prepend/replace action lists, not just scale numbers. The
 * merged result still runs the full link pass, so a broken injection fails the variant load
 * instead of the runtime.
 *
 * <p>Injected actions are deep-copied per application — compiled programs alias their
 * action objects (instruction ranges, transient link state), so sharing one decoded
 * instance across variants would corrupt them.
 */
public final class ModifierMutator
{
    private ModifierMutator() {}

    /** Applies every AddMoves and Mutate entry of every applicable modifier; errors go to {@code errorsOut}. */
    public static void apply(AbilityAsset clone, List<ModifierAsset> applicable, List<String> errorsOut)
    {
        // Moves first: a Mutate entry may address a phase of a move this pass just added.
        for (ModifierAsset modifier : applicable)
            applyMoves(clone, modifier, errorsOut);

        for (ModifierAsset modifier : applicable)
        {
            ModifierAsset.MutateEntry[] entries = modifier.mutate();
            for (int i = 0; i < entries.length; i++)
            {
                String where = "modifier '" + modifier.getId() + "' Mutate[" + i + "]";
                applyEntry(clone, entries[i], where, errorsOut);
            }
        }
    }

    /**
     * Injects a talent's {@code AddMoves} into the clone. Each move is deep-copied for the
     * same reason injected actions are — a compiled program aliases its move's action objects,
     * so sharing one decoded MoveDef across variants would corrupt them.
     *
     * <p>Injected moves land at the FRONT of the declaration order, because that is the order
     * bind dispatch walks and an injected move is by nature a SPECIALISATION of a role the base
     * ability already fills: appended, a variant-gated move on the same bind could never beat the
     * unguarded base move it was meant to pre-empt. Between two talents the last applied ends up
     * first — order talents by grant if that ever matters.
     *
     * <p>A name already on the target is an ERROR rather than an overwrite: two talents that
     * both inject "AirDash" should fail the variant loudly instead of silently resolving by
     * grant order. Redefining a base move is {@code Mutate}'s job, not this one's.
     */
    private static void applyMoves(AbilityAsset asset, ModifierAsset modifier, List<String> errors)
    {
        Map<String, MoveDef> injected = modifier.addMoves();
        if (injected.isEmpty()) return;

        for (Map.Entry<String, MoveDef> entry : injected.entrySet())
        {
            String name = entry.getKey();
            String where = "modifier '" + modifier.getId() + "' AddMoves['" + name + "']";
            if (entry.getValue() == null)
            {
                errors.add(where + ": move is null");
                continue;
            }
            // Scope-aware, because an injected move now names its own stance: a clash is only a
            // clash where the two are dispatchable together. Nested state moves are checked too —
            // an injection keyed to "Mobility" must not shadow a move Mobility already declares.
            MoveDef clash = findClash(asset, name, entry.getValue());
            if (clash != null)
            {
                errors.add(where + ": ability '" + asset.getId() + "' already has a move named '" + name
                        + "' in the same state — use Mutate to edit it, or rename the injected move");
                continue;
            }
            asset.withMoveFirst(name, copy(entry.getValue()));
        }
    }

    /**
     * Whether two moves are ever dispatchable at the same time, i.e. whether sharing a name would
     * make that name ambiguous. A move declaring no states is SHARED and overlaps everything; two
     * moves scoped to disjoint stances never collide, so a talent may add an "AirDash" to Mobility
     * even though Lapse already owns one.
     */
    private static boolean scopesOverlap(MoveDef a, MoveDef b)
    {
        String[] first = a.declaredStates(), second = b.declaredStates();
        if (first.length == 0 || second.length == 0) return true;
        for (String one : first)
            for (String other : second)
                if (one.equalsIgnoreCase(other)) return true;

        return false;
    }

    private static boolean containsIgnoreCase(Set<String> names, String name)
    {
        for (String candidate : names)
            if (candidate.equalsIgnoreCase(name)) return true;

        return false;
    }

    /**
     * A move already on the target that shares {@code name} AND a state with {@code injected},
     * searching the shared block and every state's own — or null when the name is free where the
     * injection would land. The compiler re-checks this against resolved masks; doing it here too
     * is what lets the error name the offending modifier.
     */
    private static MoveDef findClash(AbilityAsset asset, String name, MoveDef injected)
    {
        for (Map.Entry<String, MoveDef> entry : asset.moves().entrySet())
            if (entry.getKey().equalsIgnoreCase(name) && scopesOverlap(entry.getValue(), injected))
                return entry.getValue();

        for (Map.Entry<String, StateDef> state : asset.states().entrySet())
        {
            for (Map.Entry<String, MoveDef> entry : state.getValue().moves().entrySet())
            {
                if (!entry.getKey().equalsIgnoreCase(name)) continue;
                // A nested move belongs to its own state unless it widened itself with a key.
                String[] declared = entry.getValue().declaredStates();
                boolean overlaps = declared.length > 0
                    ? scopesOverlap(entry.getValue(), injected)
                    : scopesOverlap(new MoveDef().withStates(state.getKey()), injected);
                if (overlaps) return entry.getValue();
            }
        }
        return null;
    }

    private static void applyEntry(AbilityAsset asset, ModifierAsset.MutateEntry entry, String where, List<String> errors)
    {
        ActionList injected = copy(entry.actions());
        if (entry.state() != null && !entry.state().isEmpty())
        {
            applyToState(asset, entry, injected, where, errors);
            return;
        }
        String phase = entry.phase() != null ? entry.phase() : "OnExecute";
        switch (phase)
        {
            // A gate injection MUST name OnStart: appended to the payload it would run after the
            // cost was paid and the cooldown armed, which is the opposite of what a gate is for.
            case "OnStart" ->
            {
                asset.withOnStart(merge(asset.effectiveOnStart(), injected, entry.mode()));
            }
            case "OnExecute" ->
            {
                asset.withOnExecute(merge(asset.effectiveOnExecute(), injected, entry.mode()));
            }
            // LEGACY, dies with the Execute key: the boundary is still inferred here, so a
            // prepended guard lands in the gate by luck of being pure.
            case "Execute" ->
            {
                asset.withExecute(merge(asset.legacyExecute(), injected, entry.mode()));
            }
            case "CastStart" ->
            {
                // A zero-duration wind-up never runs its OnWindupStart (the activator
                // skips it), so a missing WindupSeconds is an authoring error.
                if (asset.windupSeconds() == null)
                {
                    errors.add(where + ": ability '" + asset.getId() + "' has no wind-up (WindupSeconds) to mutate");
                    return;
                }
                asset.setOnWindupStart(merge(asset.onWindupStart(), injected, entry.mode()));
            }
            case "ChannelStart" ->
            {
                ChanneledAction channeled = findRootChanneled(asset);
                if (channeled == null)
                {
                    errors.add(where + ": ability '" + asset.getId() + "' has no root Channeled action to mutate");
                    return;
                }
                channeled.setOnStart(merge(channeled.onStartList(), injected, entry.mode()));
            }
            case "ChannelTick" ->
            {
                ChanneledAction channeled = findRootChanneled(asset);
                if (channeled == null)
                {
                    errors.add(where + ": ability '" + asset.getId() + "' has no root Channeled action to mutate");
                    return;
                }
                channeled.setOnTick(merge(channeled.onTickList(), injected, entry.mode()));
            }
            case "OnEnter", "OnExit" -> errors.add(where + ": Phase '" + entry.phase()
                + "' needs a \"State\" to address");
            default -> errors.add(where + ": unknown Phase '" + entry.phase()
                + "' (OnStart, OnExecute, CastStart, ChannelStart, ChannelTick — or State + "
                + "OnStart/OnExecute/OnEnter/OnExit)");
        }
    }

    /**
     * The clone's root Channeled marker (the channel the timeline runs), or null. It lives in the
     * gate; the legacy one-list form is searched too, since nothing has normalized it yet at
     * modifier time.
     */
    private static ChanneledAction findRootChanneled(AbilityAsset asset)
    {
        for (Action action : asset.effectiveOnStart().actions())
            if (action instanceof ChanneledAction channeled) return channeled;
        for (Action action : asset.legacyExecute().actions())
            if (action instanceof ChanneledAction channeled) return channeled;
        return null;
    }

    private static void applyToState(AbilityAsset asset, ModifierAsset.MutateEntry entry, ActionList injected, String where, List<String> errors)
    {
        String actualKey = null;
        StateDef def = null;
        for (Map.Entry<String, StateDef> assetEntry : asset.states().entrySet())
        {
            if (assetEntry.getKey().equalsIgnoreCase(entry.state()))
            {
                actualKey = assetEntry.getKey();
                def = assetEntry.getValue();
                break;
            }
        }
        if (def == null)
        {
            errors.add(where + ": ability '" + asset.getId() + "' has no state '" + entry.state() + "'");
            return;
        }
        String phase = entry.phase() != null ? entry.phase() : "OnExecute";
        // Every branch rebuilds the state from its three lists, so carryFrom() puts back the ones
        // the constructor does not take — including the gate and the legacy body.
        StateDef next = switch (phase)
        {
            case "OnStart", "OnExecute", "Execute" -> new StateDef(def.onExecute(), def.onEnter(), def.onExit());
            case "OnEnter" -> new StateDef(def.onExecute(), merge(def.onEnter(), injected, entry.mode()), def.onExit());
            case "OnExit" -> new StateDef(def.onExecute(), def.onEnter(), merge(def.onExit(), injected, entry.mode()));
            default -> null;
        };
        if (next == null)
        {
            errors.add(where + ": unknown state Phase '" + entry.phase()
                + "' (OnStart, OnExecute, OnEnter, OnExit)");
            return;
        }
        next.carryFrom(def);
        switch (phase)
        {
            case "OnStart" -> next.setOnStart(merge(def.onStart(), injected, entry.mode()));
            case "OnExecute" -> next.setOnExecute(merge(def.onExecute(), injected, entry.mode()));
            case "Execute" -> next.setLegacyExecute(merge(def.legacyExecute(), injected, entry.mode()));
            default -> {}
        }
        // Replacing an existing key keeps its declaration order, so the default state
        // (first declared) never shifts.
        asset.withState(actualKey, next);
    }

    /**
     * Merges at the BSON level ({@link ActionList#concat}) so nothing materializes here:
     * injected actions may hold {@code @Param} refs that only resolve under the variant's
     * link pass in the compile that follows.
     */
    private static ActionList merge(ActionList existing, ActionList injected, ModifierAsset.MutateMode mode)
    {
        return switch (mode)
        {
            case Replace -> injected;
            case Append -> ActionList.concat(existing, injected);
            case Prepend -> ActionList.concat(injected, existing);
        };
    }

    /** Codec round-trip deep copy (same trick as AbilityAsset.cloneViaCodec). */
    private static ActionList copy(ActionList source)
    {
        if (source == null || source.isEmpty()) return ActionList.EMPTY;
        ExtraInfo extra = ExtraInfo.THREAD_LOCAL.get();
        return ActionList.CODEC.decode(ActionList.CODEC.encode(source, extra), extra);
    }

    /** Codec round-trip deep copy of a whole move (its action lists included). */
    private static MoveDef copy(MoveDef source)
    {
        ExtraInfo extra = ExtraInfo.THREAD_LOCAL.get();
        return MoveDef.CODEC.decode(MoveDef.CODEC.encode(source, extra), extra);
    }
}
