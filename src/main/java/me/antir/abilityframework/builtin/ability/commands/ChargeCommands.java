package me.antir.abilityframework.builtin.ability.commands;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractTargetEntityCommand;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.ChargeStatus;
import me.antir.abilityframework.builtin.ability.api.StandingCharge;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * The charge half of {@code /ability}: shows what is held ({@link ChargeStatus}) and banked
 * ({@link StandingCharge}), and sets a build-up by hand. Targets come from
 * {@link AbstractTargetEntityCommand}.
 *
 * <pre>
 * /ability charge                            what this entity is holding and carrying
 * /ability charge --set=2                    stand at two steps in the All group
 * /ability charge --set=2 --group=Pull_Orb on that group instead
 * /ability charge --set=0 --group=Pull_Orb drop that group's build-up
 * /ability charge --decay=5 --group=...      five seconds per step
 * </pre>
 *
 * <p>{@code --group} takes any charge group name ({@code ChargeGroups}); omitted it means {@code All},
 * the group every ability reads on top of its own.
 */
public final class ChargeCommands
{
    private ChargeCommands() {}

    public static final class ChargeCommand extends AbstractTargetEntityCommand
    {
        private final OptionalArg<Integer> setArg = this.withOptionalArg("set",
            "Steps to stand at; 0 drops the build-up entirely", ArgTypes.INTEGER);
        private final OptionalArg<String> groupArg = this.withOptionalArg("group",
            "Charge group to read or write — an ability id, a shared name, or All (the default)",
            ArgTypes.STRING);
        private final OptionalArg<Float> decayArg = this.withOptionalArg("decay",
            "Seconds one step survives; 0 makes it stand until it is spent", ArgTypes.FLOAT);

        public ChargeCommand()
        {
            super("charge", "Show or set an entity's ability charge");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            Integer steps = this.setArg.get(context);
            String groupName = this.groupArg.get(context);
            Float decay = this.decayArg.get(context);
            boolean writing = steps != null || decay != null;

            // Interned, not looked up, so a group nothing compiled can still be written.
            int group = groupName != null && !groupName.isEmpty()
                ? ChargeGroups.intern(groupName) : ChargeGroups.ALL;

            long tick = world.getTick();
            int tps = Math.max(1, world.getTps());

            for (Ref<EntityStore> target : entities)
            {
                if (target == null || !target.isValid()) continue;

                if (writing) write(store, target, group, steps, decay);
                report(context, store, target, tick, tps);
            }
        }

        // ======================== WRITING ========================
        /**
         * Zero goes through {@link ChargeGroups#clear}: a half-cleared group (decay without a count)
         * is a state the decay sweep cannot read.
         */
        private static void write(Store<EntityStore> store, Ref<EntityStore> target, int group,
                                  @Nullable Integer steps, @Nullable Float decay)
        {
            AbilityDataComponent data = store.getComponent(target, AbilityDataComponent.getComponentType());
            if (data == null)
            {
                // Do not attach a component just to hold zeroes.
                if (steps != null && steps <= 0 && decay == null) return;

                data = new AbilityDataComponent();
                // Straight to the store (outside a tick), so the report below sees it.
                store.putComponent(target, AbilityDataComponent.getComponentType(), data);
            }

            if (steps != null && steps <= 0)
            {
                ChargeGroups.clear(data, group);
                return;
            }

            if (steps != null) data.set(ChargeGroups.charge(group), steps);
            if (decay != null)
            {
                float seconds = Math.max(0.0f, decay);
                // Both: the sweep re-arms the clock from the step length after each drop.
                data.set(ChargeGroups.step(group), seconds);
                data.set(ChargeGroups.left(group), seconds);
            }
        }

        // ======================== READING ========================
        private static void report(CommandContext context, Store<EntityStore> store, Ref<EntityStore> target,
                                   long tick, int tps)
        {
            String who = "Entity " + target.getIndex();

            ChargeStatus holding = ChargeStatus.of(store, target, tick);
            if (holding != null)
            {
                String move = holding.move().isEmpty() ? "Execute" : holding.move();
                String step = holding.name(holding.charge());
                context.sendMessage(Message.raw(who + " — holding " + holding.abilityId() + " \"" + move + "\": "
                    + holding.charge() + "/" + holding.steps() + " steps"
                    + (step.isEmpty() ? "" : ", on \"" + step + "\"")
                    + (holding.isHanging() ? ", hanging" : ", " + percent(holding.stepFraction()) + " through it")
                    + ", held " + String.format("%.1f", holding.heldSeconds(tps)) + "s"
                    + (holding.firesOnRelease() ? "" : ", releasing would CANCEL")));
            }

            // Every group, not just the tallest: own and shared build-ups can coexist.
            List<StandingCharge> standing = new ArrayList<>();
            StandingCharge.collect(store, target, standing);
            for (StandingCharge row : standing)
            {
                context.sendMessage(Message.raw(who + " — standing: " + row.abilityId() + " "
                    + row.charge() + (row.steps() > 0 ? "/" + row.steps() : "") + " steps"
                    + (row.fades()
                        ? ", next drops in " + String.format("%.1f", row.secondsLeft())
                          + "s (" + String.format("%.1f", row.stepSeconds()) + "s a step)"
                        : ", stands until spent")));
            }

            if (holding == null && standing.isEmpty())
                context.sendMessage(Message.raw(who + " — no charge."));
        }

        private static String percent(float fraction) {
            return Math.round(fraction * 100.0f) + "%";
        }
    }
}
