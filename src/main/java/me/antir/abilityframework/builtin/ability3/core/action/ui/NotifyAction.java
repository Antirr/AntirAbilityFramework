package me.antir.abilityframework.builtin.ability3.core.action.ui;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.protocol.packets.interface_.NotificationStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.util.NotificationUtil;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Player-facing feedback from inside an ability program: a toast notification (or a
 * chat line) telling the player what the ability just did or switched to — the
 * observability verb for mode toggles like the RCT task selector.
 *
 * <pre>{ "Type": "Notify", "Text": "RCT focus: Vigor", "Secondary": "Channel restores stamina",
 *   "Style": "Success" }</pre>
 */
public class NotifyAction implements Action
{
    public enum Mode
    {
        Toast,
        Chat;

        public static final EnumCodec<Mode> CODEC = new EnumCodec<>(Mode.class);
    }

    public enum Style
    {
        Default,
        Success,
        Warning;

        public static final EnumCodec<Style> CODEC = new EnumCodec<>(Style.class);
    }

    public enum Target
    {
        Caster,
        Targets;

        public static final EnumCodec<Target> CODEC = new EnumCodec<>(Target.class);
    }

    public static final BuilderCodec<NotifyAction> CODEC = BuilderCodec.builder(NotifyAction.class, NotifyAction::new)
        .append(new KeyedCodec<>("Text", Codec.STRING, true), (a, v) -> a.text = v, a -> a.text).add()
        .append(new KeyedCodec<>("Secondary", Codec.STRING), (a, v) -> a.secondary = v, a -> a.secondary)
        .documentation("Toast subtitle line; ignored in Chat mode.").add()
        .append(new KeyedCodec<>("Mode", Mode.CODEC), (a, v) -> a.mode = v, a -> a.mode).add()
        .append(new KeyedCodec<>("Style", Style.CODEC), (a, v) -> a.style = v, a -> a.style).add()
        .append(new KeyedCodec<>("Target", Target.CODEC), (a, v) -> a.target = v, a -> a.target).add()
        .build();

    private String text = "";
    private String secondary;
    private Mode mode = Mode.Toast;
    private Style style = Style.Default;
    private Target target = Target.Caster;

    public NotifyAction() {}

    /** Code-authoring: a toast to the caster. */
    public NotifyAction(String text) { this.text = text; }

    // ---- code-authoring fluent setters ----------
    public NotifyAction target(Target target) { this.target = target; return this; }
    public NotifyAction mode(Mode mode) { this.mode = mode; return this; }
    public NotifyAction style(Style style) { this.style = style; return this; }
    public NotifyAction secondary(String secondary) { this.secondary = secondary; return this; }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (text == null || text.isEmpty()) return;

        if (target == Target.Caster)
        {
            notify(ctx, ctx.caster);
            return;
        }
        for (int i = 0; i < ctx.targetCount; i++) notify(ctx, ctx.targets[i]);
    }

    private void notify(AbilityContext ctx, com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> entity)
    {
        if (entity == null || !entity.isValid()) return;
        PlayerRef player = ctx.commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player == null) return;

        if (mode == Mode.Chat)
        {
            player.sendMessage(Message.raw(text));
            return;
        }
        NotificationUtil.sendNotification(player.getPacketHandler(), Message.raw(text), secondary != null
                && !secondary.isEmpty() ? Message.raw(secondary) : null, null, null,
                switch (style)
                {
                     case Success -> NotificationStyle.Success;
                     case Warning -> NotificationStyle.Warning;
                    default -> NotificationStyle.Default;
                });
    }
}
