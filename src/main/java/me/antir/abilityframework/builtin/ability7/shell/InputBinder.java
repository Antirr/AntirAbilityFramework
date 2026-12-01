package me.antir.abilityframework.builtin.ability7.shell;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.Interactions;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import me.antir.abilityframework.data.HeldKeys;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.compile.Tokens;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.Bake;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.Decks;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;
import me.antir.abilityframework.builtin.ability7.system.Ability7Systems;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The only writer of the engine's per-entity {@code Interactions} component (D5): the Synced tier.
 *
 * <p>Whenever the bake, a var, a cast or a cooldown changes what a key should do, it recomputes each
 * key's root: the offered moves on that key, most specific first, with synced conditions already
 * decided, predicted conditions as native steps and server conditions as a round trip at the gate. A
 * move that is cooling or unaffordable gets the denied chain, so the press is refused instantly instead
 * of animating and then cancelling. The chains are shared by content (see {@link ShellCompiler}); what
 * makes them this player's is the binding table it writes beside them ({@link CastState#keyMoves}).
 *
 * <p>Generated ids are {@code ab:}-prefixed. The component is saved with the player, so
 * {@link #sweep} strips any {@code ab:} binding on join; nothing can strand a stale binding (the
 * gen-5 failure).
 */
public final class InputBinder extends EntityTickingSystem<EntityStore>
{
    /** With costs on a key, affordability is rechecked this often (stats regenerate silently). */
    private static final int COST_RECHECK_TICKS = 10;
    /** How often to look again while generated roots are still loading. */
    private static final int REGISTRATION_RETRY_TICKS = 3;

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return Query.and(Ability7.abilitySetType(), Player.getComponentType());
    }

    @Nonnull
    @Override
    public Set<Dependency<EntityStore>> getDependencies() {
        return Set.of(new SystemDependency<>(Order.AFTER, Ability7Systems.FlushSystem.class));
    }

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        AbilitySet set = chunk.getComponent(index, Ability7.abilitySetType());
        if (set == null) return;
        long now = store.getExternalData().getWorld().getTick();
        if (set.defocusSlot >= 0 && (now >= set.defocusAt || now >= set.defocusEarly))
            settleDefocus(store, commandBuffer, chunk.getReferenceTo(index), set, now < set.defocusAt);
        if (set.leaseSlot >= 0 && now >= set.leaseAt) settleLease(store, commandBuffer, chunk.getReferenceTo(index), set);
        int focused = set.focus >= 0 ? KeyRouting.instanceAt(set, set.focus) : -1;
        if (focused != set.focusedInstance) left(store, commandBuffer, chunk.getReferenceTo(index), set, focused);
        // A different item in hand changes which keys are the item's (HeldKeys). There is no held-item event, so
        // the id is compared every tick, which is one lookup.
        ItemStack stack = InventoryComponent.getItemInHand(store, chunk.getReferenceTo(index));
        String heldId = ItemStack.isEmpty(stack) ? null : stack.getItemId();
        if (!Objects.equals(heldId, set.boundHeld))
        {
            set.boundHeld = heldId;
            set.markDirty(AbilitySet.DIRTY_BIND);
        }
        if (!set.isDirty(AbilitySet.DIRTY_BIND) && now < set.nextBindTick) return;
        Bake.bake(set);
        set.clearDirty(AbilitySet.DIRTY_BIND);
        bind(store, commandBuffer, chunk.getReferenceTo(index), set, now);
    }

    /**
     * Applies a tap of the focused slot key once its window passed: the ability is put down, so the mouse keys go
     * back to innate abilities and the held item. Not while the ability still has a cast running, since then the
     * press was a hold (a chant) or came in the middle of one (a mid-hold arm).
     *
     * @param early before the window closes (a slot key whose move presses at once): a cast still running may yet prove
     *              a hold, so it is looked at again next tick; a double tap on offer leaves it to the window
     */
    private static void settleDefocus(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                      AbilitySet set, boolean early)
    {
        int k = set.defocusSlot;
        int slot = KeyRouting.instanceAt(set, k);
        if (early)
        {
            if (running(commandBuffer, ref, set, slot, false)) return;
            if (slot >= 0 && Casts.doubleTapOffered(store, commandBuffer, ref, set, slot, KeyRouting.slotKey(k)))
            {
                set.defocusEarly = Long.MAX_VALUE;
                return;
            }
        }
        set.defocusSlot = -1;
        if (set.focus != k || running(commandBuffer, ref, set, slot, false)) return;
        set.focus(-1);
        Casts.trace("focus: slot %d put down%s", k + 1, early ? " early" : "");
    }

    /**
     * Judges a slot key press that focused its ability (see {@link ShellInteractions.Focus}). Once the hold would have
     * committed: nothing of the slot key running means it was a tap, and the focus stays; a slot key move running (a
     * chant, a channel) means it was a hold, and the focus is handed back once the ability has nothing running at all
     * (a Summon held over the chant keeps it), as if the hold had never focused it. Checked every tick until then. Not
     * when the hold banked a double tap (a chant arming Maximum): the focus stays for that and the Summon it feeds, so the
     * bar does not drop the ability only for the double tap to pick it straight back up.
     */
    private static void settleLease(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, AbilitySet set)
    {
        int k = set.leaseSlot;
        if (set.focus != k)
        {
            set.leaseSlot = -1;
            return;
        }
        int slot = KeyRouting.instanceAt(set, k);
        if (!set.leaseHeld)
        {
            if (running(commandBuffer, ref, set, slot, true)) set.leaseHeld = true;
            else set.leaseSlot = -1;
            return;
        }
        if (running(commandBuffer, ref, set, slot, false)) return;
        set.leaseSlot = -1;
        if (slot >= 0 && Casts.doubleTapOffered(store, commandBuffer, ref, set, slot, KeyRouting.slotKey(k)))
        {
            Casts.trace("focus: slot %d kept after its hold, a double tap is on offer", k + 1);
            return;
        }
        set.focus(-1);
        Casts.trace("focus: slot %d handed back after its hold", k + 1);
    }

    /**
     * The focus moved (another slot key, a put-down, a bar change): the ability it left runs its {@code Focus.OnLeave},
     * so what it held for the mouse keys (Pull Orb's orb in hand) is let go rather than stranded behind another
     * ability; then the ability it came onto runs its {@code Focus.OnEnter} (a technique's hand sign while selected).
     */
    private static void left(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, AbilitySet set, int focused)
    {
        int was = set.focusedInstance;
        set.focusedInstance = focused;
        if (was >= 0 && was < set.count() && set.get(was).resolved != null) runFocusHook(store, commandBuffer, ref, set, was, set.get(was).resolved.onUnfocus, "left");
        if (focused >= 0 && focused < set.count() && set.get(focused).resolved != null) runFocusHook(store, commandBuffer, ref, set, focused, set.get(focused).resolved.onFocus, "entered");
    }

    private static void runFocusHook(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, AbilitySet set, int slot,
                                     Hook hook, String what)
    {
        if (hook.isEmpty()) return;
        A7World world = store.getResource(Ability7.worldType());
        if (!world.canNest()) return;
        EffectContext ctx = world.acquire();
        try
        {
            ctx.castFrame(store, commandBuffer, ref, set, slot, null, null, -1);
            ctx.clearTargets();
            hook.run(ctx);
            Casts.trace("focus: %s %s", set.get(slot).id, what);
        }
        finally
        {
            world.release(ctx);
        }
    }

    /** Whether the ability in instance slot {@code slot} has a cast on any lane ({@code slotKey}: a move on its slot key). */
    static boolean running(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, AbilitySet set, int slot, boolean slotKey)
    {
        CastState cast = commandBuffer.getComponent(ref, Ability7.castStateType());
        if (cast == null || slot < 0) return false;
        for (int i = 0; i < CastState.LANES; i++)
        {
            CastState.Lane lane = cast.lane(i);
            if (lane.idle() || lane.slot != slot) continue;
            CompiledMove m = slotKey ? Casts.activeMove(set, lane) : null;
            if (!slotKey || (m != null && KeyRouting.onSlotKey(m))) return true;
        }
        return false;
    }

    /** The item in hand, or null for a bare hand. */
    @Nullable
    private static Item heldItem(Store<EntityStore> store, Ref<EntityStore> ref)
    {
        ItemStack stack = InventoryComponent.getItemInHand(store, ref);
        return ItemStack.isEmpty(stack) ? null : stack.getItem();
    }

    static void bind(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, AbilitySet set, long now)
    {
        CastState cast = commandBuffer.getComponent(ref, Ability7.castStateType());
        if (cast == null) return;
        long nextCheck = Long.MAX_VALUE;

        // Per key, the abilities that may own it in priority order (see KeyRouting: under focus an innate claimer,
        // then the loadout slot's ability for a slot key; the focused ability, then the rest, for any other).
        // The first one with a move on the key whose synced condition holds takes it. Learned abilities that are
        // neither equipped nor Innate claim nothing.
        set.loadout(Ability7.config().loadoutTotal());
        Map<InteractionType, List<KeyRouting.Route>> routes = KeyRouting.routes(set);
        // The held item speaks for its own keys (HeldKeys: anything it binds, and the whole hand for a kit item),
        // so a pickaxe keeps Pick and Primary, and a kit item's Ability2/Ability3 are not fought over.
        Item held = heldItem(store, ref);
        routes.keySet().removeIf(key -> HeldKeys.owns(held, key));

        Map<InteractionType, String> desired = new EnumMap<>(InteractionType.class);
        int[][] table = new int[InteractionType.VALUES.length][];
        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        A7World world = store.getResource(Ability7.worldType());
        for (Map.Entry<InteractionType, List<KeyRouting.Route>> e : routes.entrySet())
        {
            InteractionType key = e.getKey();
            for (KeyRouting.Route route : e.getValue())
            {
                long[] next = { nextCheck };
                if (bindKey(store, commandBuffer, ref, set, cast, world, now, tps, key, route, desired, table, next))
                {
                    nextCheck = next[0];
                    break;
                }
                nextCheck = next[0];
            }
        }
        // The cycle key steps the loadout bar whenever no ability offers a move on it.
        InteractionType cycleKey = Ability7.config().cycleKey();
        if (cycleKey != null && !desired.containsKey(cycleKey) && !HeldKeys.owns(held, cycleKey) && cycles(set))
            desired.put(cycleKey, ShellCompiler.cycleRoot());
        // A door or an NPC takes the Use key first, until the ability on it is focused: then every press is the ability's.
        String use = desired.get(InteractionType.Use);
        if (use != null && !use.equals(ShellCompiler.stopRoot()) && !useFocused(set)) desired.put(InteractionType.Use, ShellCompiler.nativeUseFirst(use));
        // Roots register on another thread (see ShellCompiler). Binding one the client cannot resolve
        // yet would send it an unknown id, so wait and try again in a few ticks, keeping what is bound.
        for (String root : desired.values())
        {
            if (ShellCompiler.isReady(root)) continue;
            set.nextBindTick = now + REGISTRATION_RETRY_TICKS;
            return;
        }
        set.nextBindTick = nextCheck;
        // The table goes with the chains: a gate reads the candidate it is by index.
        System.arraycopy(table, 0, cast.keyMoves, 0, table.length);
        apply(commandBuffer, ref, desired);
    }

    /**
     * Binds {@code key} to {@code route}'s ability, if it offers anything there.
     *
     * @return false when none of its moves on the key is offered (the next candidate gets the key)
     */
    private static boolean bindKey(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, AbilitySet set,
                                   CastState cast, A7World world, long now, int tps, InteractionType key, KeyRouting.Route route,
                                   Map<InteractionType, String> desired, int[][] table, long[] nextOut)
    {
        long nextCheck = nextOut[0];
        {
            int slot = route.slot();
            AbilitySet.Instance inst = set.get(slot);
            CompiledAbility ab = inst.resolved;
            // The loadout slot's own ability on its slot key: the press focuses it even with nothing to press.
            boolean slotKey = route.focus();

            // A toggled move running on this key: the key now turns it off.
            if (toggledOn(set, cast, slot, key) != null)
            {
                desired.put(key, ShellCompiler.stopRoot());
                return true;
            }

            List<CompiledMove> moves = route.moves();
            boolean tap = KeyRouting.hasDoubleTap(ab, moves);
            float slow = Bake.chargeSlowScale(ab, inst.params);
            // A slot key of an ability that takes the focus holds before its charge, so a tap only focuses; the first move offered decides.
            boolean commits = slotKey && KeyRouting.focusable(ab);
            int holdTicks = 0;
            List<ShellCompiler.Entry> entries = new ArrayList<>();
            IntArrayList packed = new IntArrayList();
            EffectContext ctx = world.acquire().castFrame(store, commandBuffer, ref, set, slot, null, null, -1);
            try
            {
                for (CompiledMove m : moves)
                {
                    if (!inst.moveEnabled(m.index)) continue;
                    ctx.move = m;
                    if (!syncedHolds(m, ctx)) continue;
                    // A trigger row (a Required deck) with no card is not offered: the key falls to the next move, or to nothing.
                    if (!Decks.offered(set, inst, m)) continue;
                    if (m.comboAfter >= 0)
                    {
                        // A combo follow-up is offered only inside its window; rebind when it closes.
                        long closes = Casts.comboClosesAt(store, commandBuffer, ref, set, slot, m, now);
                        if (closes <= now) continue;
                        nextCheck = Math.min(nextCheck, closes);
                    }
                    Casts.Refusal r = Casts.canCast(store, commandBuffer, ref, set, cast, slot, m.index);
                    boolean refused = r == Casts.Refusal.COOLDOWN || r == Casts.Refusal.COST || r == Casts.Refusal.DISABLED
                        || r == Casts.Refusal.NOT_READY || r == Casts.Refusal.SILENCED || r == Casts.Refusal.SEALED;
                    if (r == Casts.Refusal.COOLDOWN) nextCheck = Math.min(nextCheck, readyAt(inst, m));
                    // The stun marks the set dirty when it lifts; the deadline is the backstop.
                    if (r == Casts.Refusal.SILENCED) nextCheck = Math.min(nextCheck, Casts.silencedUntil(commandBuffer, ref, now));
                    if (r == Casts.Refusal.SEALED) nextCheck = Math.min(nextCheck, Casts.sealLifts(commandBuffer, ref));
                    if (m.costStats.length > 0) nextCheck = Math.min(nextCheck, now + COST_RECHECK_TICKS);
                    // A press pattern lapses on a clock: rebind then, so a special the client was offered is taken back.
                    if (m.token != Tokens.NONE) nextCheck = Math.min(nextCheck, Decks.pressesLapse(inst, tps));
                    if (commits && entries.isEmpty()) holdTicks = ShellCompiler.slotHoldTicks(m, ctx, Decks.charges(set, inst, m));
                    String body = refused ? null : ShellCompiler.body(m, ctx, slow, new Decks.Owner(set, inst, now, tps), holdTicks);
                    entries.add(ShellPrewarm.entry(m, entries.size(), refused, tap, body));
                    packed.add(CastState.pack(slot, m.index));
                }
            }
            finally
            {
                world.release(ctx);
            }
            nextOut[0] = nextCheck;
            // A slot key focuses its ability even when it has nothing to press (a bow drawn on Primary).
            if (entries.isEmpty() && !slotKey) return false;
            desired.put(key, slotKey ? ShellCompiler.focusRoot(entries, holdTicks) : ShellCompiler.keyRoot(entries));
            table[key.ordinal()] = packed.toIntArray();
            return true;
        }
    }

    /** Whether Use is a slot key and the ability in its slot is the focused one. */
    private static boolean useFocused(AbilitySet set)
    {
        int k = KeyRouting.slotIndex(InteractionType.Use);
        return KeyRouting.focusMode() && k >= 0 && set.focus == k && KeyRouting.focused(set) >= 0;
    }

    /** Whether there is another bar to go to: more than one, and something equipped on any (a player with no loadout keeps the key). */
    private static boolean cycles(AbilitySet set)
    {
        if (Ability7.config().barCount() < 2) return false;
        for (String id : set.loadout(Ability7.config().loadoutTotal()))
        {
            if (id != null && !id.isEmpty()) return true;
        }
        return false;
    }

    private static boolean syncedHolds(CompiledMove m, EffectContext ctx)
    {
        for (int a = 0; a < m.whenTiers.length; a++)
        {
            if (m.whenTiers[a] == 1 && !m.whenExprs[a].test(ctx)) return false;
        }
        return true;
    }

    private static long readyAt(AbilitySet.Instance inst, CompiledMove m)
    {
        if (m.index >= inst.readyTick.length) return Long.MAX_VALUE;
        long at = inst.readyTick[m.index];
        if (m.charges > 0 && inst.poolCharges[m.index] <= 0) at = Math.max(at, inst.poolNextTick[m.index] > 0 ? inst.poolNextTick[m.index] : Long.MAX_VALUE);
        return at;
    }

    /** The toggled ({@code Until: Press}) move of this ability running Active on {@code key}, if any. */
    @Nullable
    private static CompiledMove toggledOn(AbilitySet set, @Nullable CastState cast, int slot, InteractionType key)
    {
        if (cast == null) return null;
        for (CastState.Lane lane : cast.lanes)
        {
            if (lane.slot != slot || lane.phase != CastState.ACTIVE) continue;
            CompiledMove m = Casts.activeMove(set, lane);
            if (m != null && m.until == CompiledMove.Until.PRESS && KeyRouting.claims(set, slot, m, key)) return m;
        }
        return null;
    }

    /** Writes the diff; only {@code ab:} bindings are ever removed, so other systems' bindings survive. */
    private static void apply(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, Map<InteractionType, String> desired)
    {
        Interactions current = commandBuffer.getComponent(ref, Interactions.getComponentType());
        if (current == null)
        {
            if (!desired.isEmpty()) commandBuffer.addComponent(ref, Interactions.getComponentType(), new Interactions(new EnumMap<>(desired)));
            return;
        }
        for (InteractionType type : InteractionType.VALUES)
        {
            String want = desired.get(type);
            String have = current.getInteractionId(type);
            if (want != null)
            {
                if (!want.equals(have)) current.setInteractionId(type, want);
            }
            else if (have != null && have.startsWith(ShellCompiler.PREFIX)) current.removeInteractionId(type);
        }
    }

    /** Strips every {@code ab:} binding: on join (the component persisted) and on disconnect. */
    public static void sweep(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        Interactions current = access.getComponent(ref, Interactions.getComponentType());
        if (current == null) return;
        for (InteractionType type : InteractionType.VALUES)
        {
            String have = current.getInteractionId(type);
            if (have != null && have.startsWith(ShellCompiler.PREFIX)) current.removeInteractionId(type);
        }
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        if (set != null) set.markDirty(AbilitySet.DIRTY_BIND);
    }
}
