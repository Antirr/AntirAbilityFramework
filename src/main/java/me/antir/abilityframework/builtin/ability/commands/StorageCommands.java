package me.antir.abilityframework.builtin.ability.commands;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.ability.components.AbilityUnlocksComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.data.leveling.Leveling;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockGate;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockGates;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocking;

import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.subject;
import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.describe;
import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.tickOf;
import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.tpsOf;

import java.util.ArrayList;
import java.util.List;

/**
 * The library half of {@code /ability}: learn, unlearn, list, xp, level, locked. Every subcommand
 * takes {@code --target=<player>}.
 */
public final class StorageCommands
{
    static final String ALL = "all";

    private StorageCommands() {}

    // ======================== SHARED ========================
    /** Evaluated at suggest time, so a reload shows up. */
    static SuggestArgType abilityIds() {
        return new SuggestArgType("ability", "<ability-id>", ProgramRegistry::ids);
    }

    static SuggestArgType abilityIdsOrAll()
    {
        return new SuggestArgType("ability", "<ability-id>|all", () ->
        {
            List<String> ids = new ArrayList<>(ProgramRegistry.ids());
            ids.add(ALL);
            return ids;
        });
    }

    /** As {@code "Bar/slot"} strings, read from the loadout (the only owner of that fact). */
    private static String[] whereEquipped(Ref<EntityStore> subject, String abilityId)
    {
        AbilityLoadoutComponent loadout = subject.getStore().getComponent(subject, AbilityLoadoutComponent.getComponentType());
        return loadout != null ? loadout.whereEquipped(abilityId) : new String[0];
    }

    /** The requirements an ability's gate is still waiting on, as one readable clause. */
    static String describeUnmet(Ref<EntityStore> subject, String abilityId, long tick)
    {
        UnlockGate gate = Unlocking.gateOf(abilityId);
        if (gate.isOpen()) return "nothing";

        List<String> unmet = gate.unmet(new RequirementContext().begin(subject.getStore(), subject, tick));
        return unmet.isEmpty() ? "nothing" : String.join(", ", unmet);
    }

    // ======================== LEARN ========================
    /**
     * {@code /ability learn <ability|all> [--level=1] [--source=] [--force]}
     *
     * <p>{@code --source} records a revocable system claim ({@code "trait:Six_Eyes"}); without it the
     * player owns the ability outright. The Unlock gate is honoured unless {@code --force} (or "all").
     */
    public static class LearnCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id, or 'all'", ArgTypes.STRING)
            .withSuggestionOverride(abilityIdsOrAll());
        private final DefaultArg<Integer> levelArg = this.withDefaultArg("level",
            "Level to learn at; never lowers an ability already known at a higher level", ArgTypes.INTEGER, 1, "1");
        private final OptionalArg<String> sourceArg = this.withOptionalArg("source",
            "Record a revocable system claim (\"trait:Six_Eyes\") instead of the player's own", ArgTypes.STRING);
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to act on; defaults to you", ArgTypes.PLAYER_REF);
        private final DefaultArg<Boolean> forceArg = this.withDefaultArg("force",
            "Waive the ability's Unlock gate and open every gated move with it", ArgTypes.BOOLEAN, false, "false");

        public LearnCommand()
        {
            super("learn", "Learn an ability (--source= for a revocable claim, --force to waive its Unlock)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            PlayerRef targetPlayer = this.targetArg.get(context);
            Ref<EntityStore> subject = subject(context, targetPlayer, ref);
            if (subject == null) return;

            String abilityId = this.abilityArg.get(context);
            Integer authored = this.levelArg.get(context);
            int level = authored != null ? Math.max(1, authored) : 1;
            String source = this.sourceArg.get(context);
            long tick = tickOf(subject);
            String who = describe(targetPlayer);
            String claim = source != null ? " as " + source : "";

            if (ALL.equalsIgnoreCase(abilityId))
            {
                List<String> ids = ProgramRegistry.ids();
                if (ids.isEmpty())
                {
                    context.sendMessage(Message.raw("No abilities have compiled — nothing to learn."));
                    return;
                }
                // "all" waives every gate.
                AbilityStorageComponent storage = subject.getStore().getComponent(subject, AbilityStorageComponent.getComponentType());
                if (storage == null)
                {
                    context.sendMessage(Message.raw(who + " cannot hold abilities."));
                    return;
                }
                int before = storage.getCount();
                for (String id : ids)
                    AbilityApi.grant(subject.getStore(), subject, tick, id, level, source);

                context.sendMessage(Message.raw("Learned " + (storage.getCount() - before) + " new abilities for "
                    + who + " at level " + level + claim + " (" + ids.size() + " known in total)."));
                return;
            }

            if (ProgramRegistry.of(abilityId) == null)
            {
                // Not refused: the row keeps its id and resolves on the next reload.
                context.sendMessage(Message.raw("No compiled ability '" + abilityId
                    + "'. Learning it anyway — it resolves when its file loads."));
            }

            // Not ensured: a merely claimed subject must not gain an empty library.
            AbilityStorageComponent storage = subject.getStore().getComponent(subject, AbilityStorageComponent.getComponentType());
            boolean fresh = storage == null || !storage.knows(abilityId);

            LearnedAbility row = Boolean.TRUE.equals(this.forceArg.get(context))
                ? AbilityApi.grant(subject.getStore(), subject, tick, abilityId, level, source)
                : AbilityApi.learn(subject.getStore(), subject, tick, abilityId, level, source);

            // Re-resolved: the learn may have attached the library.
            storage = subject.getStore().getComponent(subject, AbilityStorageComponent.getComponentType());
            if (storage == null || !storage.knows(row.key()))
            {
                context.sendMessage(Message.raw("Claimed " + row.id() + " for " + who + claim
                    + ", but its Unlock gate is not met: "
                    + describeUnmet(subject, row.id(), tick) + ". Pass --force to waive it."));
                return;
            }
            context.sendMessage(Message.raw((fresh ? "Learned " : "Updated ") + row.id()
                + " for " + who + " at level " + row.level() + claim + "."));
        }
    }

    // ======================== UNLEARN ========================
    /**
     * {@code /ability unlearn <ability|all> [--source=]}
     *
     * <p>Without {@code --source} the row goes outright; with it only that claim is dropped, and the
     * row survives while anything else claims it.
     */
    public static class UnlearnCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id, or 'all'", ArgTypes.STRING)
            .withSuggestionOverride(abilityIdsOrAll());
        private final OptionalArg<String> sourceArg = this.withOptionalArg("source",
            "Drop only this claim; the ability survives if anything else still claims it", ArgTypes.STRING);
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to act on; defaults to you", ArgTypes.PLAYER_REF);

        public UnlearnCommand()
        {
            super("unlearn", "Forget an ability, or with --source= drop just that claim on it");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            PlayerRef targetPlayer = this.targetArg.get(context);
            Ref<EntityStore> subject = subject(context, targetPlayer, ref);
            if (subject == null) return;

            String abilityId = this.abilityArg.get(context);
            String source = this.sourceArg.get(context);
            String who = describe(targetPlayer);
            // Never ensured: forgetting must not attach a library.
            AbilityStorageComponent storage = subject.getStore().getComponent(subject, AbilityStorageComponent.getComponentType());
            if (storage == null || storage.isEmpty())
            {
                context.sendMessage(Message.raw(who.equals("you") ? "You know no abilities." : who + " knows no abilities."));
                return;
            }

            if (ALL.equalsIgnoreCase(abilityId))
            {
                // Through AbilityApi, not the component, so OnRevoked runs.
                if (source != null)
                {
                    int dropped = AbilityApi.revokeAll(subject.getStore(), subject, source);
                    context.sendMessage(Message.raw("Revoked " + source + " from " + who
                        + "; " + dropped + " abilities dropped, " + storage.getCount() + " left."));
                    return;
                }
                // Snapshot first: unlearning mutates the row array.
                List<String> ids = new ArrayList<>(storage.getCount());
                for (int i = 0; i < storage.getCount(); i++)
                    ids.add(storage.rowAt(i).id());

                for (String id : ids)
                    AbilityApi.unlearn(subject.getStore(), subject, id);

                context.sendMessage(Message.raw("Unlearned " + ids.size() + " abilities for " + who + "."));
                return;
            }

            if (source != null)
            {
                LearnedAbility row = storage.getRow(abilityId);
                if (row == null)
                {
                    context.sendMessage(Message.raw(who + " does not know " + abilityId + "."));
                    return;
                }
                boolean held = row.hasSource(source);
                boolean dropped = AbilityApi.revoke(subject.getStore(), subject, abilityId, source);
                if (dropped)
                    context.sendMessage(Message.raw("Revoked " + source + " from " + abilityId + " — nothing else claimed it, so it is gone."));
                else if (held)
                    context.sendMessage(Message.raw("Revoked " + source + " from " + abilityId + " — other claims keep it."));
                else
                    context.sendMessage(Message.raw(source + " has no claim on " + abilityId + "."));
                return;
            }

            if (AbilityApi.unlearn(subject.getStore(), subject, abilityId))
                context.sendMessage(Message.raw("Unlearned " + abilityId + " for " + who + "."));
            else
                context.sendMessage(Message.raw(who + " does not know " + abilityId + "."));
        }
    }

    // ======================== LIST ========================
    /** {@code /ability storage}: the whole library with level, xp, equip slots and claims. */
    public static class StorageListCommand extends AbstractPlayerCommand
    {
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to inspect; defaults to you", ArgTypes.PLAYER_REF);

        public StorageListCommand()
        {
            super("storage", "List every ability an entity knows, with level, xp and claims");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            PlayerRef targetPlayer = this.targetArg.get(context);
            Ref<EntityStore> subject = subject(context, targetPlayer, ref);
            if (subject == null) return;

            String who = describe(targetPlayer);
            AbilityStorageComponent storage = subject.getStore().getComponent(subject, AbilityStorageComponent.getComponentType());
            if (storage == null || storage.isEmpty())
            {
                context.sendMessage(Message.raw(who.equals("you") ? "You know no abilities." : who + " knows no abilities."));
                return;
            }

            context.sendMessage(Message.raw("Abilities (" + storage.getCount() + " of "
                + ProgramRegistry.count() + " compiled):"));
            for (int i = 0; i < storage.getCount(); i++)
            {
                LearnedAbility row = storage.rowAt(i);
                StringBuilder line = new StringBuilder("  ").append(row.id()).append("  lv").append(row.level());
                Leveling leveling = AbilityApi.leveling(subject.getStore(), subject, row.key());
                if (leveling.levels())
                {
                    line.append('/').append(leveling.maxLevel());
                    float needed = leveling.toNext(row.level());
                    if (needed > 0.0f) line.append("  xp ").append(Math.round(row.experience()))
                        .append('/').append(Math.round(needed));
                    else line.append("  mastered");
                }
                else if (row.experience() > 0.0f) line.append("  xp ").append(Math.round(row.experience()));
                if (!row.isEnabled()) line.append("  [off]");
                if (row.has(LearnedAbility.FLAG_FAVOURITE)) line.append("  [pinned]");

                String[] where = whereEquipped(subject, row.id());
                if (where.length > 0) line.append("  [").append(String.join(", ", where)).append(']');

                line.append("  ").append(claims(row));
                if (ProgramRegistry.of(row.key()) == null) line.append("  — no compiled ability, held until it loads");

                context.sendMessage(Message.raw(line.toString()));
            }
        }

        private static String claims(LearnedAbility row)
        {
            String[] sources = row.getSources();
            if (sources.length == 0) return row.isPlayerOwned() ? "(learned)" : "(unclaimed)";

            StringBuilder out = new StringBuilder("(");
            if (row.isPlayerOwned()) out.append("learned, ");
            for (int i = 0; i < sources.length; i++)
            {
                if (i > 0) out.append(", ");
                out.append(sources[i]);
            }
            return out.append(')').toString();
        }
    }

    // ======================== PROGRESSION ========================
    /**
     * {@code /ability xp <ability> <amount> [--target=]}
     *
     * <p>Goes through the normal experience funnel (event, curve, {@code OnLevelUp}). A negative
     * amount unwinds the same curve, so {@code -700} exactly undoes {@code 700}.
     */
    public static class XpCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<Integer> amountArg = this.withRequiredArg("amount",
            "Experience to bank; negative takes it back and unlevels through the curve", ArgTypes.INTEGER);
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to act on; defaults to you", ArgTypes.PLAYER_REF);

        public XpCommand()
        {
            super("xp", "Grant ability experience (negative to take it back), through the curve and its level hooks");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            PlayerRef targetPlayer = this.targetArg.get(context);
            Ref<EntityStore> subject = subject(context, targetPlayer, ref);
            if (subject == null) return;

            String abilityId = this.abilityArg.get(context);
            Integer authored = this.amountArg.get(context);
            float amount = authored != null ? authored : 0.0f;
            String who = describe(targetPlayer);

            AbilityStorageComponent storage = subject.getStore().getComponent(subject, AbilityStorageComponent.getComponentType());
            LearnedAbility row = storage != null ? storage.getRow(abilityId) : null;
            if (row == null)
            {
                context.sendMessage(Message.raw(who + " does not know " + abilityId + "."));
                return;
            }

            Leveling leveling = AbilityApi.leveling(subject.getStore(), subject, row.key());
            if (!leveling.levels())
            {
                context.sendMessage(Message.raw(row.id() + " has no experience curve — it declares no"
                    + " Leveling.XpToNext, or no MaxLevel above 1. Use /ability level instead."));
                return;
            }

            int before = row.level();
            if (amount < 0.0f)
            {
                if (before <= 1 && row.experience() <= 0.0f)
                {
                    context.sendMessage(Message.raw(row.id() + " is at level 1 with an empty bar for "
                        + who + " — there is nothing left to take."));
                    return;
                }

                int lost = AbilityApi.drainExperience(subject.getStore(), subject,
                    tickOf(subject), tpsOf(subject), row.key(), -amount);

                StringBuilder line = new StringBuilder("Took ").append(Math.round(-amount))
                    .append(" xp from ").append(row.id()).append(" for ").append(who);
                if (lost > 0) line.append(" — level ").append(before).append(" down to ").append(row.level()).append('.');
                else line.append(" — now ").append(Math.round(row.experience())).append('/')
                    .append(Math.round(leveling.toNext(row.level()))).append(" toward level ")
                    .append(row.level() + 1).append('.');
                context.sendMessage(Message.raw(line.toString()));
                return;
            }

            if (row.level() >= leveling.maxLevel())
            {
                context.sendMessage(Message.raw(row.id() + " is already at its cap of "
                    + leveling.maxLevel() + " for " + who + "."));
                return;
            }

            int gained = AbilityApi.grantExperience(subject.getStore(), subject,
                tickOf(subject), tpsOf(subject), row.key(), amount);

            StringBuilder line = new StringBuilder("Granted ").append(Math.round(amount))
                .append(" xp to ").append(row.id()).append(" for ").append(who);
            if (gained > 0) line.append(" — level ").append(before).append(" to ").append(row.level()).append('.');
            else line.append(" — now ").append(Math.round(row.experience())).append('/')
                .append(Math.round(leveling.toNext(row.level()))).append(" toward level ")
                .append(row.level() + 1).append('.');
            context.sendMessage(Message.raw(line.toString()));
        }
    }

    /**
     * {@code /ability level <ability> <level> [--target=]}
     *
     * <p>A positive level raises outright, bypassing the curve, and never demotes. A negative value
     * lowers by that many levels, closing moves whose unlock no longer holds and running
     * {@code OnLevelDown}.
     */
    public static class LevelCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<Integer> levelArg = this.withRequiredArg("level",
            "Level to raise it to, clamped to MaxLevel; negative lowers it by that many levels", ArgTypes.INTEGER);
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to act on; defaults to you", ArgTypes.PLAYER_REF);

        public LevelCommand()
        {
            super("level", "Set an ability's level outright, or lower it with a negative, running its level hooks");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            PlayerRef targetPlayer = this.targetArg.get(context);
            Ref<EntityStore> subject = subject(context, targetPlayer, ref);
            if (subject == null) return;

            String abilityId = this.abilityArg.get(context);
            Integer authored = this.levelArg.get(context);
            String who = describe(targetPlayer);

            if (authored != null && authored < 0)
            {
                lower(context, subject, abilityId, -authored, who);
                return;
            }

            int level = authored != null ? Math.max(1, authored) : 1;
            LearnedAbility row = AbilityApi.setLevel(subject.getStore(), subject,
                tickOf(subject), tpsOf(subject), abilityId, level);
            if (row == null)
            {
                context.sendMessage(Message.raw(who + " neither knows nor is waiting on " + abilityId + "."));
                return;
            }

            AbilityStorageComponent storage = subject.getStore().getComponent(subject, AbilityStorageComponent.getComponentType());
            if (storage == null || !storage.knows(row.key()))
            {
                context.sendMessage(Message.raw(row.id() + " is still waiting on its Unlock gate for "
                    + who + "; it will arrive at level " + row.level() + " when the gate opens."));
                return;
            }

            int cap = AbilityApi.leveling(subject.getStore(), subject, row.key()).maxLevel();
            context.sendMessage(Message.raw(row.id() + " is now level " + row.level() + " of " + cap
                + " for " + who + (row.level() < level ? " (clamped to its cap)." : ".")));
        }

        /** Lowers a learned row only; a claim still waiting on its gate has nothing to give back. */
        private static void lower(CommandContext context, Ref<EntityStore> subject, String abilityId,
                                  int levels, String who)
        {
            AbilityStorageComponent storage = subject.getStore().getComponent(subject, AbilityStorageComponent.getComponentType());
            LearnedAbility row = storage != null ? storage.getRow(abilityId) : null;
            if (row == null)
            {
                context.sendMessage(Message.raw(who + " does not know " + abilityId
                    + " — only a learned ability can be unlevelled."));
                return;
            }

            int before = row.level();
            if (before <= 1)
            {
                context.sendMessage(Message.raw(row.id() + " is already at level 1 for " + who + "."));
                return;
            }

            int lost = AbilityApi.lowerLevel(subject.getStore(), subject,
                tickOf(subject), tpsOf(subject), row.key(), before - levels);

            context.sendMessage(Message.raw(row.id() + " is back to level " + row.level() + " for " + who
                + " — " + lost + (lost == 1 ? " level" : " levels") + " given back"
                + (before - levels < 1 ? " (floored at level 1)." : ".")));
        }
    }

    // ======================== LOCKED ========================
    /**
     * {@code /ability locked}: claims waiting on their Unlock gate, plus still-gated moves of known
     * abilities (recorded only as missing bits in {@code unlockedMoves}), each with what it needs.
     */
    public static class LockedCommand extends AbstractPlayerCommand
    {
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to inspect; defaults to you", ArgTypes.PLAYER_REF);

        public LockedCommand()
        {
            super("locked", "List everything an entity is waiting on an Unlock gate for, and what it still needs");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            PlayerRef targetPlayer = this.targetArg.get(context);
            Ref<EntityStore> subject = subject(context, targetPlayer, ref);
            if (subject == null) return;

            long tick = tickOf(subject);
            String who = describe(targetPlayer);
            int lines = 0;

            AbilityUnlocksComponent unlocks = subject.getStore().getComponent(subject, AbilityUnlocksComponent.getComponentType());
            if (unlocks != null && !unlocks.isEmpty())
            {
                context.sendMessage(Message.raw("Claimed but locked (" + unlocks.count() + "):"));
                for (LearnedAbility row : unlocks.rows())
                {
                    context.sendMessage(Message.raw("  " + row.id() + "  lv" + row.level()
                        + "  needs: " + describeUnmet(subject, row.id(), tick)));
                    lines++;
                }
            }

            AbilityStorageComponent storage = subject.getStore().getComponent(subject, AbilityStorageComponent.getComponentType());
            if (storage != null)
            {
                RequirementContext requirements = new RequirementContext().begin(subject.getStore(), subject, tick);
                for (LearnedAbility row : storage.getRows())
                {
                    UnlockGates gates = Unlocking.gatesOf(row.key());
                    long pending = gates.gatedMask() & ~row.unlockedMoves();
                    if (pending == 0L) continue;

                    ProgramRegistry.Compiled compiled = ProgramRegistry.of(row.key());
                    while (pending != 0L)
                    {
                        int move = Long.numberOfTrailingZeros(pending);
                        pending &= pending - 1;

                        String name = compiled != null && move < compiled.moveNames().length
                            ? compiled.moveNames()[move] : "#" + move;
                        List<String> unmet = gates.move(move).unmet(requirements);
                        context.sendMessage(Message.raw("  " + row.id() + "/" + name + "  needs: "
                            + (unmet.isEmpty() ? "nothing" : String.join(", ", unmet))));
                        lines++;
                    }
                }
            }

            if (lines == 0)
            {
                context.sendMessage(Message.raw(who.equals("you")
                    ? "You are not waiting on any unlocks." : who + " is not waiting on any unlocks."));
            }
        }
    }
}
