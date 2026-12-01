package me.antir.abilityframework.builtin.ability3.core.action.fx;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import java.util.logging.Level;

/** Logs a message (and echoes it to a player caster). Handy for hot-reload smoke tests. */
public class DebugLogAction implements Action
{
    private final HytaleLogger logger = HytaleLogger.forEnclosingClass();

    public static final BuilderCodec<DebugLogAction> CODEC = BuilderCodec.builder(DebugLogAction.class, DebugLogAction::new)
        .append(new KeyedCodec<>("Message", Codec.STRING, true), (a, v) -> a.message = v, a -> a.message).add()
        .build();

    private String message = "";

    public DebugLogAction() {}

    public DebugLogAction(String message)
    {
        this.message = message;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        logger.at(Level.INFO).log("[%s] %s", ctx.program.id, message);
        PlayerRef player = ctx.commandBuffer.getComponent(ctx.caster, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw("[" + ctx.program.id + "] " + message));
    }
}
