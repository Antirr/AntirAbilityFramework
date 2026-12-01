package me.antir.abilityframework.builtin.ability.data.actions.ui;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.packets.interface_.NotificationStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.NotificationUtil;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.values.Note;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Tells the player something, from inside the program.
 *
 * <pre>
 * { "Notify": "Reverse Technique failed" }
 * { "Notify": { "Text": "Focus: Limbs", "Secondary": "The channel will mend your body",
 *               "Style": "Success" } }
 * { "Notify": { "Text": "Bound by vow", "Mode": "Chat", "Style": "Warning" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Text"} and {@code "Secondary"} may be literals or {@code "$Note"} references; an empty
 *     headline sends nothing.</li>
 * <li>{@code "Mode"}: {@code Toast} (default) or {@code Chat}. {@code "Style"}: a
 *     {@code NotificationStyle}.</li>
 * <li>Non-players are silently skipped.</li>
 * </ul>
 */
public final class Notify implements IAction
{
    private final Note text;
    private final Note secondary;
    private final boolean chat;
    private final NotificationStyle style;
    private final Subject subject;

    public Notify(Note text, Note secondary, boolean chat, NotificationStyle style, Subject subject)
    {
        this.text = text;
        this.secondary = secondary;
        this.chat = chat;
        this.style = style;
        this.subject = subject;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String text = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Text", "");
        if (text == null || text.isEmpty())
        {
            out.error("Text", "a notification needs something to say");
            return;
        }

        boolean chat = "Chat".equalsIgnoreCase(Bson.str(config, "Mode", "Toast"));
        NotificationStyle style = NotificationStyle.Default;
        if (Bson.has(config, "Style"))
        {
            style = Bson.enumOf(NotificationStyle.class, config, "Style");
            if (style == null)
            {
                out.error("Style", "'" + Bson.str(config, "Style", "") + "' is not a notification style");
                return;
            }
        }

        String secondary = Bson.str(config, "Secondary", "");
        out.emit(new Notify(Note.of(text), Note.of(secondary), chat, style,
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        PlayerRef player = ctx.getComponent(target, PlayerRef.getComponentType());
        if (player == null) return;

        // An unwritten reference reads empty: say nothing.
        String headline = this.text.get(ctx);
        if (headline.isEmpty()) return;

        if (this.chat)
        {
            player.sendMessage(Message.raw(headline));
            return;
        }

        String detail = this.secondary.get(ctx);
        NotificationUtil.sendNotification(player.getPacketHandler(), Message.raw(headline),
            detail.isEmpty() ? null : Message.raw(detail), null, null, this.style);
    }
}
