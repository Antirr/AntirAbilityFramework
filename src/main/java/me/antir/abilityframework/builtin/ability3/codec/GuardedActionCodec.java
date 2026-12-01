package me.antir.abilityframework.builtin.ability3.codec;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.control.GuardedAction;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.util.Set;

/**
 * Wraps the action registry so ANY action may carry an inline {@code "OnFail"} block. When an
 * action object has an {@code OnFail} key, the decoded action is wrapped in a
 * {@link GuardedAction} that runs the block if the action fails. Actions that read {@code OnFail}
 * themselves ({@code ForEachTarget}, {@code Optional}) are left alone. Actions with no
 * {@code OnFail} decode exactly as before — no wrapper, no overhead.
 *
 * <p>Each element is buffered to BSON first so the {@code OnFail} key can be peeked before the
 * type dispatch runs; the key is stripped from the copy handed to the inner registry so the
 * action's own codec never sees it.
 */
public final class GuardedActionCodec implements Codec<Action>
{
    /** Action types that consume an {@code OnFail} key in their own codec — never wrapped. */
    private static final Set<String> SELF_GUARDING = Set.of("ForEachTarget", "Optional");

    private final Codec<Action> actions;

    public GuardedActionCodec(Codec<Action> actions)
    {
        this.actions = actions;
    }

    @Override
    public Action decode(@Nonnull BsonValue value, ExtraInfo extraInfo)
    {
        if (!value.isDocument()) return actions.decode(value, extraInfo);
        BsonDocument doc = value.asDocument();
        BsonValue onFail = doc.get("OnFail");
        if (onFail == null || selfGuarding(doc)) return actions.decode(value, extraInfo);

        BsonDocument clean = doc.clone();
        clean.remove("OnFail");
        Action inner = actions.decode(clean, extraInfo);
        ActionList handler = ActionList.CODEC.decode(onFail, extraInfo);
        return new GuardedAction(inner, handler);
    }

    @Nonnull
    @Override
    public BsonValue encode(Action action, ExtraInfo extraInfo)
    {
        if (action instanceof GuardedAction guarded)
        {
            BsonValue encoded = actions.encode(guarded.inner(), extraInfo);
            encoded.asDocument().put("OnFail", ActionList.CODEC.encode(guarded.onFail(), extraInfo));
            return encoded;
        }
        return actions.encode(action, extraInfo);
    }

    @Override
    public Action decodeJson(@Nonnull RawJsonReader reader, ExtraInfo extraInfo) throws IOException
    {
        // Buffer the element to BSON so OnFail can be peeked before the "Type" dispatch (no streaming peek).
        return decode(RawJsonReader.readBsonValue(reader), extraInfo);
    }

    @Nonnull
    @Override
    public Schema toSchema(@Nonnull SchemaContext context)
    {
        return actions.toSchema(context);
    }

    private static boolean selfGuarding(BsonDocument doc)
    {
        BsonValue type = doc.get("Type");
        return type != null && type.isString() && SELF_GUARDING.contains(type.asString().getValue());
    }
}
