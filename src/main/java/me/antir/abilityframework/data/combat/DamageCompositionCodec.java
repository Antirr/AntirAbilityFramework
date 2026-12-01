package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.EmptyExtraInfo;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.NumberSchema;
import com.hypixel.hytale.codec.schema.config.ObjectSchema;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.data.combat.DamageComposition.Emission;
import me.antir.abilityframework.data.combat.DamageComposition.ModifierOp;
import me.antir.abilityframework.data.combat.DamageComposition.CauseModifier;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonDouble;
import org.bson.BsonString;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Reads and writes a {@link DamageComposition} block, where the KEYS are the damage causes.
 *
 * <p>Hand-rolled because that is a shape no {@code BuilderCodec} can express: its whole model is a
 * closed list of keys, and here every key that is not one of the reserved few is a cause id with an
 * amount. Only {@code decode} and {@code encode} are written — {@link Codec} defaults
 * {@code decodeJson} to reading a generic BSON value and handing it to {@code decode}, so the JSON
 * path costs nothing extra and cannot drift from the BSON one.
 */
final class DamageCompositionCodec implements Codec<DamageComposition>
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    static final String KEY_CAUSES = "Causes";
    static final String KEY_PRIMARY = "Primary";
    static final String KEY_TYPE = "Type";
    static final String KEY_EMIT = "Emit";
    static final String KEY_MODIFIERS = "Modifiers";
    /**
     * Reserved for the same reason the rest are, and a sub-block rather than a spelling of the outer
     * keys because a share and a part are different claims about the same cause. Nesting them makes
     * that a structural distinction rather than a convention a reader has to remember.
     */
    static final String KEY_SHARES = "Shares";
    /**
     * Reserved like the rest, and it has to be: every unreserved key in this block is read as a
     * damage cause, so without this line a hit that declared its channel would log "unreadable
     * DamageComposition key" at load for every asset that authored one.
     */
    static final String KEY_CHANNEL = "Channel";

    @Override
    public DamageComposition decode(BsonValue bsonValue, ExtraInfo extraInfo)
    {
        if (Codec.isNullBsonValue(bsonValue)) return null;

        // The bare form is the array (or a lone string): tags, no amounts, no settings.
        if (bsonValue.isArray()) return new DamageComposition(readIds(bsonValue).toArray(String[]::new));
        if (bsonValue.isString()) return new DamageComposition(bsonValue.asString().getValue());
        if (!bsonValue.isDocument()) return null;

        DamageComposition types = new DamageComposition();
        List<String> tagIds = new ArrayList<>(2);
        List<String> partIds = new ArrayList<>(2);
        List<Float> partAmounts = new ArrayList<>(2);

        for (Map.Entry<String, BsonValue> entry : bsonValue.asDocument().entrySet())
        {
            String key = entry.getKey();
            BsonValue value = entry.getValue();
            switch (key)
            {
                case KEY_CAUSES -> tagIds.addAll(readIds(value));
                case KEY_PRIMARY -> types.primaryCauseId = value.isString() ? value.asString().getValue() : null;
                case KEY_CHANNEL -> types.setChannelId(value.isString() ? value.asString().getValue() : null);
                case KEY_TYPE -> {
                    types.emission = readEnum(Emission.CODEC, value, Emission.Fuse);
                    types.emissionAuthored = true;
                }
                case KEY_EMIT -> types.emitRaw = readEmit(value);
                case KEY_MODIFIERS -> types.modifiers = readModifiers(value);
                case KEY_SHARES -> readShares(value, types);
                default ->
                {
                    // A $-prefixed comment key is a convention across every asset in this project,
                    // and a damage cause is never spelled with a leading dollar.
                    if (key.startsWith("$")) continue;
                    if (value.isNumber())
                    {
                        partIds.add(key);
                        partAmounts.add((float) value.asNumber().doubleValue());
                    }
                    else LOGGER.atWarning().log("Ignoring unreadable damage-type key '%s'", key);
                }
            }
        }

        types.causeIds = tagIds.toArray(String[]::new);
        types.amountedIds = partIds.toArray(String[]::new);
        types.amountValues = new float[partAmounts.size()];
        for (int i = 0; i < partAmounts.size(); i++) types.amountValues[i] = partAmounts.get(i);
        return types;
    }

    @Nonnull
    @Override
    public BsonValue encode(@Nonnull DamageComposition types, ExtraInfo extraInfo)
    {
        BsonDocument document = new BsonDocument();
        if (types.emission != Emission.Fuse) document.put(KEY_TYPE, new BsonString(types.emission.name()));
        if (types.primaryCauseId != null && !types.primaryCauseId.isEmpty())
            document.put(KEY_PRIMARY, new BsonString(types.primaryCauseId));
        if (types.channelId != null && !types.channelId.isEmpty())
            document.put(KEY_CHANNEL, new BsonString(types.channelId));

        for (int i = 0; i < types.amountedIds.length; i++)
            document.put(types.amountedIds[i], new BsonDouble(types.amountValues[i]));

        if (types.shareIds.length > 0)
        {
            BsonDocument shares = new BsonDocument();
            for (int i = 0; i < types.shareIds.length; i++)
                shares.put(types.shareIds[i], new BsonDouble(types.shareValues[i]));
            document.put(KEY_SHARES, shares);
        }

        if (types.causeIds.length > 0) document.put(KEY_CAUSES, toArray(types.causeIds));

        if (types.emitRaw != null)
        {
            BsonArray groups = new BsonArray();
            for (String[] group : types.emitRaw) groups.add(toArray(group));
            document.put(KEY_EMIT, groups);
        }

        if (types.modifiers.length > 0)
        {
            BsonDocument mods = new BsonDocument();
            for (CauseModifier modifier : types.modifiers)
            {
                BsonArray pair = new BsonArray();
                pair.add(new BsonDouble(modifier.amount()));
                pair.add(new BsonString(modifier.op().name()));
                mods.put(modifier.causeId(), pair);
            }
            document.put(KEY_MODIFIERS, mods);
        }
        return document;
    }

    @Nonnull
    @Override
    public Schema toSchema(@Nonnull SchemaContext context)
    {
        ObjectSchema schema = new ObjectSchema();
        schema.setTitle("Damage causes this hit counts as, optionally with the amount belonging to each");
        schema.setAdditionalProperties(new NumberSchema());
        return schema;
    }

    // ======================== READERS ========================
    private static BsonArray toArray(@Nonnull String[] ids)
    {
        BsonArray out = new BsonArray();
        for (String id : ids) out.add(new BsonString(id));
        return out;
    }

    private static List<String> readIds(@Nullable BsonValue value)
    {
        List<String> out = new ArrayList<>(2);
        if (value == null) return out;
        if (value.isString()) out.add(value.asString().getValue());
        else if (value.isArray())
        {
            for (BsonValue element : value.asArray())
            {
                if (element.isString()) out.add(element.asString().getValue());
            }
        }
        return out;
    }

    /**
     * {@code { "Fire": 0.3, "Technique": 0.7 }} — causes to relative weights.
     *
     * <p>Read into their own arrays rather than into the amounted parts: only the RATIO between them
     * is ever used, so the numbers are not amounts and storing them where amounts live would make a
     * hit weigh whatever the file happened to type.
     */
    private static void readShares(@Nullable BsonValue value, @Nonnull DamageComposition types)
    {
        if (value == null || !value.isDocument()) return;

        List<String> ids = new ArrayList<>(2);
        List<Float> weights = new ArrayList<>(2);
        for (Map.Entry<String, BsonValue> entry : value.asDocument().entrySet())
        {
            if (entry.getKey().startsWith("$")) continue;
            if (!entry.getValue().isNumber())
            {
                LOGGER.atWarning().log("Ignoring unreadable damage-type share '%s'", entry.getKey());
                continue;
            }
            ids.add(entry.getKey());
            weights.add((float) entry.getValue().asNumber().doubleValue());
        }

        types.shareIds = ids.toArray(String[]::new);
        types.shareValues = new float[weights.size()];
        for (int i = 0; i < weights.size(); i++) types.shareValues[i] = weights.get(i);
    }

    /** {@code [ [ "A", "B" ], "C" ]} — an array is a group, a bare string is a group of one. */
    @Nullable
    private static String[][] readEmit(@Nullable BsonValue value)
    {
        if (value == null || !value.isArray()) return null;
        List<String[]> groups = new ArrayList<>(2);
        for (BsonValue element : value.asArray())
        {
            List<String> members = readIds(element);
            if (!members.isEmpty()) groups.add(members.toArray(String[]::new));
        }
        return groups.isEmpty() ? null : groups.toArray(String[][]::new);
    }

    /**
     * {@code { "Fire": [ 1.6, "Multiply" ] }}, the object form, or a bare number.
     *
     * <p>A bare number is a MULTIPLY, because that is what a per-type modifier almost always is and
     * spelling the common case twice is how a format stops being worth using.
     */
    @Nonnull
    private static CauseModifier[] readModifiers(@Nullable BsonValue value)
    {
        if (value == null || !value.isDocument()) return CauseModifier.EMPTY_ARRAY;
        List<CauseModifier> out = new ArrayList<>(2);

        for (Map.Entry<String, BsonValue> entry : value.asDocument().entrySet())
        {
            String causeId = entry.getKey();
            if (causeId.startsWith("$")) continue;
            BsonValue spec = entry.getValue();

            if (spec.isNumber())
            {
                out.add(new CauseModifier(causeId, (float) spec.asNumber().doubleValue(), ModifierOp.Multiply));
            }
            else if (spec.isArray() && !spec.asArray().isEmpty())
            {
                BsonArray pair = spec.asArray();
                float amount = pair.get(0).isNumber() ? (float) pair.get(0).asNumber().doubleValue() : 0.0f;
                ModifierOp op = pair.size() >= 2 ? readEnum(ModifierOp.CODEC, pair.get(1), ModifierOp.Multiply) : ModifierOp.Multiply;
                out.add(new CauseModifier(causeId, amount, op));
            }
            else if (spec.isDocument())
            {
                BsonDocument document = spec.asDocument();
                BsonValue amount = document.get("Amount");
                out.add(new CauseModifier(causeId,
                        amount != null && amount.isNumber() ? (float) amount.asNumber().doubleValue() : 0.0f,
                        readEnum(ModifierOp.CODEC, document.get("Op"), ModifierOp.Multiply)));
            }
            else LOGGER.atWarning().log("Ignoring unreadable damage-type modifier '%s'", causeId);
        }
        return out.isEmpty() ? CauseModifier.EMPTY_ARRAY : out.toArray(CauseModifier[]::new);
    }

    /**
     * {@link EnumCodec} THROWS on a name it does not know rather than answering null, which is what
     * turns a misspelled {@code "Type"} into a load error against the file that wrote it.
     */
    private static <T extends Enum<T>> T readEnum(@Nonnull EnumCodec<T> codec, @Nullable BsonValue value, @Nonnull T fallback)
    {
        if (value == null || !value.isString()) return fallback;
        return codec.decode(value, EmptyExtraInfo.EMPTY);
    }
}
