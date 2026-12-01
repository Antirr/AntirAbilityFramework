package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.SummonCommands;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTaming;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import java.util.function.Consumer;

/**
 * Commands the caster's living summons (design: the "tell my summon what to do" verb):
 *
 * <ul>
 *   <li>{@code Attack} — send them at the first target (supply the looked-at entity via a Ray
 *       query before this action); they path to and attack it.</li>
 *   <li>{@code Assist} — flip them to self-managed assist mode: they auto-aggro whatever the
 *       owner hits or is hit by (driven by the assist system).</li>
 *   <li>{@code Passive} — clear assist and stand them down.</li>
 * </ul>
 *
 * <pre>
 * { "Type": "ForEachTarget", "Query": { "Type": "Ray", "Distance": 40 },
 *   "Actions": [ { "Type": "CommandSummon", "Mode": "Attack" } ] }
 * { "Type": "CommandSummon", "Mode": "Assist", "Group": "summon_wolf" }
 * </pre>
 */
public class CommandSummonAction implements Action
{
    public enum Mode
    {
        Attack,
        Assist,
        Passive;

        public static final EnumCodec<Mode> CODEC = new EnumCodec<>(Mode.class);
    }

    public static final BuilderCodec<CommandSummonAction> CODEC = BuilderCodec.builder(CommandSummonAction.class, CommandSummonAction::new)
        .append(new KeyedCodec<>("Mode", Mode.CODEC), (a, v) -> a.mode = v, a -> a.mode).add()
        .append(new KeyedCodec<>("Group", Codec.STRING), (a, v) -> a.group = v, a -> a.group)
        .documentation("Restrict to one summon group; omit to command all your summons.").add()
        .build();

    private Mode mode = Mode.Attack;
    private String group = "";

    @Override
    public void execute(AbilityContext ctx)
    {
        SummonTracker tracker = ctx.commandBuffer.getComponent(ctx.caster, SummonTracker.getComponentType());
        if (tracker == null)
        {
            notify(ctx, "You have no summons to command.");
            return;
        }

        switch (mode)
        {
            case Attack ->
            {
                if (ctx.targetCount == 0)
                {
                    notify(ctx, "No target in sight.");
                    return;
                }
                Ref<EntityStore> target = ctx.targets[0];
                int[] sent = {0};
                visit(ctx, tracker, summon ->
                {
                    if (SummonCommands.directAttack(ctx.commandBuffer, summon, target)) sent[0]++;
                });
                notify(ctx, "Sent " + sent[0] + " summon(s) to attack.");
            }
            case Assist ->
            {
                visit(ctx, tracker, summon -> setAssist(ctx, summon, true));
                notify(ctx, "Your summons will assist you.");
            }
            case Passive ->
            {
                visit(ctx, tracker, summon ->
                {
                    setAssist(ctx, summon, false);
                    SummonCommands.standDown(ctx.commandBuffer, summon);
                });
                notify(ctx, "Your summons stand down.");
            }
        }
    }

    private void visit(AbilityContext ctx, SummonTracker tracker, Consumer<Ref<EntityStore>> consumer)
    {
        if (group == null || group.isEmpty()) tracker.forEach(ctx.store, consumer);
        else tracker.forEachInGroup(ctx.store, group, consumer);
    }

    private static void setAssist(AbilityContext ctx, Ref<EntityStore> summon, boolean value)
    {
        SummonTaming taming = ctx.commandBuffer.getComponent(summon, SummonTaming.getComponentType());
        if (taming != null) taming.assist = value;
    }

    private static void notify(AbilityContext ctx, String text)
    {
        PlayerRef player = ctx.commandBuffer.getComponent(ctx.caster, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw(text));
    }
}
