package me.antir.abilityframework.builtin.ability.data.unlock;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.ArraySchema;
import com.hypixel.hytale.codec.schema.config.ObjectSchema;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import com.hypixel.hytale.logger.HytaleLogger;
import org.bson.BsonArray;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import java.io.IOException;

/**
 * A {@code Requirements} array as a codec, for asset fields read through an engine
 * {@code BuilderCodec} (skill-tree gates, item wield gates). Parsing is {@link UnlockCompiler}'s.
 * Encode is empty: compiled requirements are behaviour, and these assets are never written back.
 */
public final class RequirementsCodec implements Codec<IRequirement[]>
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public static final RequirementsCodec INSTANCE = new RequirementsCodec();

    private RequirementsCodec() {}

    @Override
    public IRequirement[] decode(@Nonnull BsonValue value, @Nonnull ExtraInfo extraInfo)
    {
        RequirementCompile compile = new RequirementCompile(owner(extraInfo));
        IRequirement[] requirements = compile.requirements(value, "Requirements");

        for (String error : compile.errors())
            LOGGER.atWarning().log("[Unlock] %s", error);

        return requirements;
    }

    @Nonnull
    @Override
    public BsonValue encode(@Nonnull IRequirement[] requirements, @Nonnull ExtraInfo extraInfo) {
        return new BsonArray();
    }

    @Override
    @SuppressWarnings("deprecation")
    public IRequirement[] decodeJson(@Nonnull RawJsonReader reader, @Nonnull ExtraInfo extraInfo) throws IOException
    {
        // Buffered to BSON: the compiler reads a document more than once.
        return decode(RawJsonReader.readBsonArray(reader), extraInfo);
    }

    @Nonnull
    @Override
    public Schema toSchema(@Nonnull SchemaContext context)
    {
        ObjectSchema entry = new ObjectSchema();
        entry.setAdditionalProperties(true); // the fields belong to whichever kind was named

        ArraySchema schema = new ArraySchema();
        schema.setItems(entry);
        return schema;
    }

    /** What diagnostics are reported against: the asset key when known. */
    private static String owner(ExtraInfo extraInfo)
    {
        if (extraInfo instanceof AssetExtraInfo<?> asset && asset.getKey() != null) return String.valueOf(asset.getKey());
        return "Requirements";
    }
}
