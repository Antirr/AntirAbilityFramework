package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.core.runner.SuspensionOps;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import java.util.function.Supplier;

/**
 * Suspend / Resume / ToggleSuspend on every gathered target (design doc 8.4):
 * {"Type": "ToggleSuspend", "Channels": ["Motion", "Actions"]}. Channel names resolve
 * to a bitmask at link; default is All.
 */
public class SuspendAction implements Action
{
    public static final BuilderCodec<SuspendAction> SUSPEND_CODEC = codec(SuspensionOps.Op.SUSPEND);
    public static final BuilderCodec<SuspendAction> RESUME_CODEC = codec(SuspensionOps.Op.RESUME);
    public static final BuilderCodec<SuspendAction> TOGGLE_CODEC = codec(SuspensionOps.Op.TOGGLE);

    private static BuilderCodec<SuspendAction> codec(SuspensionOps.Op op)
    {
        Supplier<SuspendAction> supplier = () -> new SuspendAction(op);
        return BuilderCodec.builder(SuspendAction.class, supplier::get)
            .append(new KeyedCodec<>("Channels", Codec.STRING_ARRAY), (a, v) -> a.channels = v, a -> a.channels).add()
            .build();
    }

    private final SuspensionOps.Op op;
    private String[] channels = new String[0];
    private int channelMask = Suspension.ALL;

    public SuspendAction(SuspensionOps.Op op)
    {
        this.op = op;
    }

    /** Code-authoring: {@code SuspendAction.resume("Actions", "Reservoir", "Behaviors")} (the "Resume" action). */
    public static SuspendAction resume(String... channels)
    {
        SuspendAction a = new SuspendAction(SuspensionOps.Op.RESUME);
        a.channels = channels != null ? channels : new String[0];
        return a;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (channels.length == 0) {
            channelMask = Suspension.ALL;
            return;
        }
        int mask = 0;
        for (String channel : channels) {
            int bit = Suspension.channelBit(channel);
            if (bit == 0) {
                ctx.push("Channels");
                ctx.error("unknown suspension channel '" + channel + "'");
                ctx.pop();
            }
            mask |= bit;
        }
        channelMask = mask;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        for (int i = 0; i < ctx.targetCount; i++)
            SuspensionOps.change(ctx.commandBuffer, ctx.targets[i], channelMask, ctx.tick(), ctx.tps(), op);
    }
}
