package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.server.core.inventory.ItemStack;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonDouble;
import org.bson.BsonInt64;
import org.bson.BsonString;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@code "Metadata"} and {@code "Durability"} an item-granting verb writes onto the stack it
 * hands over. The framework does not interpret the marks; the host reads them back.
 *
 * <pre>
 * { "GiveItem": { "Item": "$Construct.Item", "Durability": 0.6,
 *                 "Metadata": { "Constructed": { "Until": { "InMinutes": "$Construct.Minutes" },
 *                                                "Form":  "$Construct.Form" } } } }
 * </pre>
 *
 * Metadata escapes (everything else is written through unchanged):
 * <ul>
 * <li>{@code "$Name"}: the note under that name; an unwritten note omits the key.</li>
 * <li>{@code { "Number": "<formula>" }}: a value resolved when the stamp is applied.</li>
 * <li>{@code { "InSeconds": ... }} / {@code { "InMinutes": ... }}: wall-clock epoch millis that far
 *     from now; zero or less omits the key (never expires).</li>
 * <li>An escape is only an escape when it is the document's only key.</li>
 * </ul>
 * {@code "Durability"} is a fraction of max applied to the current value, never below 1.
 */
public final class ItemStamp
{
    public static final ItemStamp NONE = new ItemStamp(null, null);

    @Nullable
    private final Node metadata;

    /** Fraction of the item's maximum durability. */
    @Nullable
    private final Value durability;

    private ItemStamp(@Nullable Node metadata, @Nullable Value durability)
    {
        this.metadata = metadata;
        this.durability = durability;
    }

    // ======================== AUTHORING ========================
    /** @param field the verb's own key, used to name errors */
    public static ItemStamp of(@Nullable BsonDocument config, String field, AbilityCompile out)
    {
        if (config == null) return NONE;

        BsonValue metadata = Bson.get(config, "Metadata");
        Node compiled = null;
        if (metadata != null && !metadata.isNull())
        {
            if (!metadata.isDocument())
            {
                out.error(field + ".Metadata", "is a document of marks to put on the stack");
                return NONE;
            }
            compiled = compile(metadata, field + ".Metadata", out);
        }

        Value durability = Bson.has(config, "Durability")
            ? out.value(Bson.get(config, "Durability"), field + ".Durability", 1.0f) : null;

        return compiled == null && durability == null ? NONE : new ItemStamp(compiled, durability);
    }

    private static Node compile(BsonValue authored, String field, AbilityCompile out)
    {
        if (authored.isString())
        {
            String text = authored.asString().getValue();
            // Same escape spelling as Note.
            if (text.length() > 1 && text.charAt(0) == '$') return new NoteNode(text.substring(1));
            return new LiteralNode(authored);
        }

        if (authored.isDocument())
        {
            BsonDocument document = authored.asDocument();

            // Only a single-key document can be an escape.
            if (document.size() == 1)
            {
                Node escape = escape(document, field, out);
                if (escape != null) return escape;
            }

            Map<String, Node> children = new LinkedHashMap<>(document.size());
            for (Map.Entry<String, BsonValue> entry : document.entrySet())
                children.put(entry.getKey(), compile(entry.getValue(), field + '.' + entry.getKey(), out));
            return new DocNode(children);
        }

        if (authored.isArray())
        {
            BsonArray array = authored.asArray();
            List<Node> items = new ArrayList<>(array.size());
            for (BsonValue value : array) items.add(compile(value, field, out));
            return new ArrayNode(items);
        }

        return new LiteralNode(authored);
    }

    /** Null when this is a plain document. */
    @Nullable
    private static Node escape(BsonDocument document, String field, AbilityCompile out)
    {
        if (document.containsKey("Number"))
            return new NumberNode(out.value(document.get("Number"), field, 0.0f));
        if (document.containsKey("InSeconds"))
            return new EpochNode(out.value(document.get("InSeconds"), field, 0.0f), 1000.0);
        if (document.containsKey("InMinutes"))
            return new EpochNode(out.value(document.get("InMinutes"), field, 0.0f), 60_000.0);
        return null;
    }

    // ======================== RUNTIME ========================
    /** Returns a new stack ({@code withDurability} copies); the argument is not modified. */
    public ItemStack apply(ItemStack stack, AbilityContext ctx)
    {
        if (this.metadata != null)
        {
            BsonValue document = this.metadata.resolve(ctx);
            if (document != null && document.isDocument() && !document.asDocument().isEmpty())
                stack = new ItemStack(stack.getItemId(), stack.getQuantity(), document.asDocument());
        }

        if (this.durability != null)
        {
            double fraction = this.durability.get(ctx);
            double max = stack.getMaxDurability();
            if (fraction < 1.0 && max > 0.0)
                stack = stack.withDurability(Math.max(1.0, max * Math.max(0.0, fraction)));
        }
        return stack;
    }

    // ======================== THE TREE ========================
    private interface Node
    {
        /** Null leaves the key out. */
        @Nullable
        BsonValue resolve(AbilityContext ctx);
    }

    private record LiteralNode(BsonValue value) implements Node
    {
        @Override
        public BsonValue resolve(AbilityContext ctx) {
            return this.value;
        }
    }

    private record NoteNode(String name) implements Node
    {
        @Override
        @Nullable
        public BsonValue resolve(AbilityContext ctx)
        {
            String text = ctx.note(this.name);
            return text == null || text.isEmpty() ? null : new BsonString(text);
        }
    }

    private record NumberNode(Value value) implements Node
    {
        @Override
        public BsonValue resolve(AbilityContext ctx) {
            return new BsonDouble(this.value.get(ctx));
        }
    }

    /** Wall clock rather than ticks, so an expiry survives a server restart. */
    private record EpochNode(Value value, double millisPerUnit) implements Node
    {
        @Override
        @Nullable
        public BsonValue resolve(AbilityContext ctx)
        {
            double amount = this.value.get(ctx);

            // Zero means "never expires", so the key is omitted rather than stamped as now.
            if (amount <= 0.0) return null;

            return new BsonInt64(System.currentTimeMillis() + (long) (amount * this.millisPerUnit));
        }
    }

    private record DocNode(Map<String, Node> children) implements Node
    {
        @Override
        public BsonValue resolve(AbilityContext ctx)
        {
            BsonDocument out = new BsonDocument();
            for (Map.Entry<String, Node> entry : this.children.entrySet())
            {
                BsonValue value = entry.getValue().resolve(ctx);
                if (value != null) out.put(entry.getKey(), value);
            }
            return out;
        }
    }

    private record ArrayNode(List<Node> items) implements Node
    {
        @Override
        public BsonValue resolve(AbilityContext ctx)
        {
            BsonArray out = new BsonArray();
            for (Node item : this.items)
            {
                BsonValue value = item.resolve(ctx);
                // Null holds the slot so later indexes do not shift.
                out.add(value != null ? value : org.bson.BsonNull.VALUE);
            }
            return out;
        }
    }
}
