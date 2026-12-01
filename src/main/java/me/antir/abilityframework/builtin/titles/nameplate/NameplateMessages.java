package me.antir.abilityframework.builtin.titles.nameplate;

import com.hypixel.hytale.server.core.Message;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * Converts composed {@link NameplateText} into a Hytale {@link Message}.
 *
 * <p>This is where per-run colour reaches a player. The engine's floating nameplate takes one
 * colour for the whole plate, but {@link Message} carries colour and style per child, so chat,
 * tooltips and system messages can render every run of the composition in its own colour.
 */
public final class NameplateMessages
{
    private NameplateMessages() {}

    /**
     * Builds a {@link Message} preserving each segment's colour and style.
     *
     * <p>Returns an empty message for empty input, and the single child directly when there is only
     * one, so a one-colour title does not get wrapped in a pointless container.
     */
    @Nonnull
    public static Message toMessage(@Nonnull NameplateText text)
    {
        List<Message> children = new ArrayList<>(text.segments().size());
        for (NameplateSegment segment : text.segments())
        {
            if (segment.isEmpty()) continue;
            children.add(toMessage(segment));
        }

        if (children.isEmpty()) return Message.empty();
        if (children.size() == 1) return children.get(0);
        return Message.join(children.toArray(new Message[0]));
    }

    /**
     * Builds one {@link Message} per segment, for callers assembling a <b>flat</b> child list.
     *
     * <p>Prefer this over {@link #toMessage} when the result is going to be inserted into another
     * message. Colour is only known to survive on direct children of the message being sent; a
     * nested container (what {@link Message#join} produces) has not been shown to render its own
     * children's colours, so keeping the final list flat avoids relying on that.
     */
    @Nonnull
    public static List<Message> toMessages(@Nonnull NameplateText text)
    {
        List<Message> messages = new ArrayList<>(text.segments().size());
        for (NameplateSegment segment : text.segments())
        {
            if (segment.isEmpty()) continue;
            messages.add(toMessage(segment));
        }
        return messages;
    }

    /** Builds a {@link Message} for one segment, applying its colour and style if set. */
    @Nonnull
    public static Message toMessage(@Nonnull NameplateSegment segment)
    {
        Message message = Message.raw(segment.text());
        if (segment.color() != null) message = message.color(segment.color());
        if (segment.bold()) message = message.bold(true);
        if (segment.italic()) message = message.italic(true);
        return message;
    }

    /**
     * Parses colour markup and converts it in one step, for callers holding a raw config string
     * rather than an already-composed {@link NameplateText}.
     */
    @Nonnull
    public static Message parse(@Nonnull String markup) {
        return toMessage(NameplateFormatter.parse(markup));
    }
}
