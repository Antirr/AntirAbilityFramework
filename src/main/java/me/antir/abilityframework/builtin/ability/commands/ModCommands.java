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
import me.antir.abilityframework.builtin.ability.components.AbilityModsComponent;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityMod;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.mod.ModGrant;
import me.antir.abilityframework.builtin.ability.data.registry.ModRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.VariantRegistry;

import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.subject;
import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.describe;
import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.tickOf;
import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.tpsOf;


/**
 * The mod half of {@code /ability}: augment, unaugment, and list mods. Every subcommand takes
 * {@code --target=<player>}.
 */
public final class ModCommands
{
    private ModCommands() {}

    // ======================== SHARED ========================
    /** Evaluated at suggest time, so a reload shows up. */
    static SuggestArgType modIds() {
        return new SuggestArgType("mod", "<mod-id>", ModRegistry::ids);
    }

    // ======================== GRANT ========================
    /**
     * {@code /ability augment <mod> [--source=] [--seconds=0] [--stacks=1] [--persist=false] [--target=]}
     *
     * <ul>
     * <li>{@code --source} (default {@code command:<mod>}) is the key {@code /ability unaugment} takes.</li>
     * <li>Indefinite grants are normally not saved (their granter re-derives them on join). A command
     *     has no granter, so {@code --persist} opts in; timed grants always persist.</li>
     * </ul>
     */
    public static class AugmentCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> modArg = this.withRequiredArg("mod", "Mod id", ArgTypes.STRING)
            .withSuggestionOverride(modIds());
        private final OptionalArg<String> sourceArg = this.withOptionalArg("source",
            "The key this is held under; defaults to command:<mod>", ArgTypes.STRING);
        private final DefaultArg<Integer> secondsArg = this.withDefaultArg("seconds",
            "How long to hold it; 0 holds it until it is revoked", ArgTypes.INTEGER, 0, "0");
        private final DefaultArg<Integer> stacksArg = this.withDefaultArg("stacks",
            "How many stacks this source holds; capped by the mod's own Stacking.Max",
            ArgTypes.INTEGER, 1, "1");
        private final DefaultArg<Boolean> persistArg = this.withDefaultArg("persist",
            "Save an indefinite grant with the entity, so it survives a relog", ArgTypes.BOOLEAN, false, "false");
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to act on; defaults to you", ArgTypes.PLAYER_REF);

        public AugmentCommand()
        {
            super("augment", "Apply an ability mod to somebody (--seconds= for a timed one, --stacks= for several)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            PlayerRef targetPlayer = this.targetArg.get(context);
            Ref<EntityStore> subject = subject(context, targetPlayer, ref);
            if (subject == null) return;

            String modId = this.modArg.get(context);
            AbilityMod mod = ModRegistry.of(modId);
            if (mod == null)
            {
                // Not refused: the row takes effect once the file loads.
                context.sendMessage(Message.raw("No compiled mod '" + modId
                    + "'. Granting it anyway — it takes effect when its file loads."));
            }

            String source = this.sourceArg.get(context);
            if (source == null || source.isEmpty()) source = "command:" + modId;

            int seconds = Math.max(0, this.secondsArg.get(context));
            int stacks = Math.max(1, this.stacksArg.get(context));
            boolean persist = Boolean.TRUE.equals(this.persistArg.get(context));
            boolean placed = ModGrant.of(source, modId).stacks(stacks).seconds(seconds).persist(persist || seconds > 0)
                .grant(subject.getStore(), subject, tickOf(subject), tpsOf(subject));

            if (!placed)
            {
                context.sendMessage(Message.raw("Could not apply " + modId + "."));
                return;
            }

            // The resulting total across sources, after the mod's cap.
            int held = mod != null
                ? AbilityApi.modStacks(subject.getStore(), subject, modId, tickOf(subject), tpsOf(subject))
                : stacks;

            StringBuilder out = new StringBuilder("Applied ")
                .append(mod != null ? mod.displayName(held) : modId)
                .append(" to ").append(describe(targetPlayer)).append(" as ").append(source);
            if (stacks > 1) out.append(", ").append(stacks).append(" stacks");
            out.append(seconds > 0 ? " for " + seconds + "s." : ", held until revoked.");
            if (seconds <= 0 && !persist) out.append(" NOT saved — it is gone on relog; add --persist=true to keep it.");
            if (mod != null)
            {
                out.append(" It reaches ").append(mod.targets()).append('.');
                if (mod.stacks()) out.append(" They now hold ").append(held).append(" of ")
                    .append(mod.maxStacks()).append('.');
                else if (stacks > 1) out.append(" It does not stack, so only one of those counts.");
            }
            context.sendMessage(Message.raw(out.toString()));
        }
    }

    // ======================== REVOKE ========================
    /** {@code /ability unaugment <source> [--target=]}: lifts by the key the grant was held under. */
    public static class UnaugmentCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> sourceArg = this.withRequiredArg("source",
            "The key the grant is held under", ArgTypes.STRING);
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to act on; defaults to you", ArgTypes.PLAYER_REF);

        public UnaugmentCommand()
        {
            super("unaugment", "Lift an ability mod by the source that granted it");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            PlayerRef targetPlayer = this.targetArg.get(context);
            Ref<EntityStore> subject = subject(context, targetPlayer, ref);
            if (subject == null) return;

            String source = this.sourceArg.get(context);
            boolean lifted = ModGrant.revoke(subject.getStore(), subject, source);
            context.sendMessage(Message.raw(lifted
                ? "Lifted " + source + " from " + describe(targetPlayer) + "."
                : describe(targetPlayer) + " is not holding anything under '" + source + "'."));
        }
    }

    // ======================== LISTING ========================
    /**
     * {@code /ability mods [--target=]}: each row with its targets and stacks, which of the entity's
     * abilities are actually modified, and the server-wide variant count.
     */
    public static class ModListCommand extends AbstractPlayerCommand
    {
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to inspect; defaults to you", ArgTypes.PLAYER_REF);

        public ModListCommand()
        {
            super("mods", "List the ability mods somebody is holding, and what each one reaches");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            PlayerRef targetPlayer = this.targetArg.get(context);
            Ref<EntityStore> subject = subject(context, targetPlayer, ref);
            if (subject == null) return;

            AbilityModsComponent mods = subject.getStore().getComponent(subject, AbilityModsComponent.getComponentType());
            String who = describe(targetPlayer);
            if (mods == null || mods.isEmpty())
            {
                context.sendMessage(Message.raw(who + " is holding no ability mods. "
                    + ModRegistry.count() + " are loaded; " + VariantRegistry.size()
                    + " variants are compiled."));
                return;
            }

            long tick = tickOf(subject);
            int tps = tpsOf(subject);

            StringBuilder out = new StringBuilder(who + " is holding " + mods.size() + " ability mod"
                + (mods.size() == 1 ? "" : "s") + ":");
            for (AbilityModsComponent.Row row : mods.rows())
            {
                out.append("\n  ").append(row.source()).append(" -> ").append(row.modId());
                if (row.stacks() > 1) out.append(" x").append(row.stacks());

                AbilityMod mod = ModRegistry.at(row.modIndex());
                if (mod == null) out.append("  (no compiled mod of that id — inert until it loads)");
                else
                {
                    out.append("  reaches ").append(mod.targets());
                    if (mod.stacks())
                    {
                        // The entity's capped total across sources, not this row's share.
                        int held = mods.stacksOf(row.modIndex(), tick, tps);
                        out.append(", ").append(mod.displayName(held))
                            .append(" (").append(held).append('/').append(mod.maxStacks()).append(')');
                    }
                }

                if (row.lapsed(tick)) out.append(", LAPSED");
                else if (row.until() > 0L) out.append(", ").append(row.remaining(tick) / Math.max(1, tps)).append("s left");
            }

            StringBuilder changed = new StringBuilder();
            for (String abilityId : ProgramRegistry.ids())
            {
                ProgramRegistry.Compiled base = ProgramRegistry.of(abilityId);
                if (base == null) continue;
                if (AbilityPrograms.of(subject.getStore(), subject, base, tick, tps) == base) continue;
                changed.append(changed.length() > 0 ? ", " : "").append(abilityId);
            }

            out.append("\nModified for them: ").append(changed.length() > 0 ? changed : "nothing");
            out.append("\n").append(VariantRegistry.size()).append(" variants compiled server-wide.");
            context.sendMessage(Message.raw(out.toString()));
        }
    }
}
