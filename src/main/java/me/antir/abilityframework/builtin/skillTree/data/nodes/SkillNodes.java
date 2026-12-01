package me.antir.abilityframework.builtin.skillTree.data.nodes;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.ObjectSchema;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.assetstore.AssetExtraInfo;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementCompile;
import me.antir.abilityframework.builtin.skillTree.requirement.SkillNodeRequirement;
import me.antir.abilityframework.builtin.skillTree.data.effect.ISkillNodeEffect;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The node-kind registry and the shared decoding helpers every kind uses.
 *
 * <p>Kinds are selected by a {@code "Type"} key and built by a registered factory, so a downstream
 * project can add its own node without {@code SkillTreeData}, the service, the sweep or the UI
 * knowing it exists — they all speak {@link ISkillNode}.
 */
public final class SkillNodes
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Shared empty arrays — a plain node has no per-rank gates and may grant nothing. */
    public static final IRequirement[] NO_REQUIREMENTS = IRequirement.EMPTY_ARRAY;
    public static final ISkillNodeEffect[] NO_EFFECTS = new ISkillNodeEffect[0];

    /** Kind used when a node declares no {@code Type}. */
    public static final String DEFAULT_TYPE = "Simple";

    /** Builds one node kind from its JSON document. */
    public interface NodeFactory
    {
        ISkillNode decode(BsonDocument doc, ExtraInfo extraInfo);
    }

    private static final Map<String, NodeFactory> NODE_TYPES = new HashMap<>();

    static
    {
        registerNodeType(DEFAULT_TYPE, SimpleNode::decodeSimple);
        registerNodeType("Levelable", LevelableNode::decode);
        registerNodeType("Mirror", MirrorNode::decode);
    }

    private SkillNodes() {}

    /** Registers a node kind. Call at module setup, before trees load. */
    public static void registerNodeType(String type, NodeFactory factory)
    {
        if (type != null && !type.isEmpty() && factory != null) NODE_TYPES.put(type, factory);
    }

    /**
     * The polymorphic node codec: reads {@code Type} and delegates to that kind's factory.
     *
     * <p>An unknown kind falls back to {@link #DEFAULT_TYPE} rather than dropping the entry — a
     * typo should cost the node's special behaviour, not silently delete it from the tree and
     * shift every {@code ParentIndex} after it.
     */
    public static final Codec<ISkillNode> CODEC = new Codec<>()
    {
        @Override
        public ISkillNode decode(@Nonnull BsonValue bsonValue, @Nonnull ExtraInfo extraInfo)
        {
            BsonDocument doc = bsonValue.asDocument();

            String type = DEFAULT_TYPE;
            BsonValue typeValue = doc.get("Type");
            if (typeValue != null && typeValue.isString()) type = typeValue.asString().getValue();

            NodeFactory factory = NODE_TYPES.get(type);
            if (factory == null)
            {
                LOGGER.atWarning().log("[SkillTree] unknown node Type '%s' — falling back to %s", type, DEFAULT_TYPE);
                factory = NODE_TYPES.get(DEFAULT_TYPE);
            }
            return factory.decode(doc, extraInfo);
        }

        @Nonnull
        @Override
        public BsonValue encode(@Nonnull ISkillNode node, @Nonnull ExtraInfo extraInfo)
        {
            BsonDocument doc = new BsonDocument();
            if (node instanceof SimpleNode simple) simple.encodeTo(doc, extraInfo);
            return doc;
        }

        @Override
        @SuppressWarnings("deprecation")
        public ISkillNode decodeJson(@Nonnull RawJsonReader reader, @Nonnull ExtraInfo extraInfo) throws IOException
        {
            // Buffer the whole JSON object to BsonDocument, then reuse the BSON decode path.
            // RawJsonReader.readBsonDocument consumes from '{' through '}', leaving the reader
            // positioned for the next array element or closing ']'.
            return decode(RawJsonReader.readBsonDocument(reader), extraInfo);
        }

        @Nonnull
        @Override
        public Schema toSchema(@Nonnull SchemaContext context)
        {
            ObjectSchema schema = new ObjectSchema();
            schema.setAdditionalProperties(true); // kind-specific fields are inline
            return schema;
        }
    };

    // ======================== SHARED DECODING ========================
    /**
     * Reads a node/rank's effects. Accepts either {@code "Effects": [ {...}, {...} ]} or the
     * single-object {@code "Effect": {...}} shorthand, since most nodes grant exactly one thing.
     */
    public static ISkillNodeEffect[] decodeEffects(BsonDocument doc, ExtraInfo extraInfo)
    {
        BsonValue many = doc.get("Effects");
        if (many != null && many.isArray())
        {
            List<ISkillNodeEffect> parsed = new ArrayList<>();
            for (BsonValue entry : many.asArray())
            {
                if (entry == null || !entry.isDocument()) continue;
                ISkillNodeEffect effect = ISkillNodeEffect.CODEC.decode(entry, extraInfo);
                if (effect != null) parsed.add(effect);
            }
            return parsed.isEmpty() ? NO_EFFECTS : parsed.toArray(new ISkillNodeEffect[0]);
        }

        BsonValue one = doc.get("Effect");
        if (one != null && one.isDocument())
        {
            ISkillNodeEffect effect = ISkillNodeEffect.CODEC.decode(one, extraInfo);
            if (effect != null) return new ISkillNodeEffect[] { effect };
        }
        return NO_EFFECTS;
    }

    /**
     * Reads a node or rank's {@code Requirements} through the UNLOCK layer's vocabulary — the same
     * one an ability's {@code Unlock} block compiles through, so a kind is registered once and a
     * tree can ask anything an ability can.
     *
     * <p>The authored {@code { "Type": "<Kind>", … }} shape is one of the two {@code UnlockCompiler}
     * accepts, so nothing in a tree file had to change when this moved off ability3's codec table.
     *
     * <p>Diagnostics are logged rather than thrown, and a requirement that could not be built is
     * DROPPED. That is the unlock layer's own rule: a gate that lost a conjunct is wrong in the
     * permissive direction, where a tree that refused to load takes every node with it.
     */
    public static IRequirement[] decodeRequirements(BsonValue array, ExtraInfo extraInfo)
    {
        if (array == null || !array.isArray()) return NO_REQUIREMENTS;

        // The tree this node belongs to, so a "SkillNode" gate inside it may omit its "Tree". The
        // asset key IS the tree id, and one asset decodes on one thread — see withDefaultTree.
        String treeId = extraInfo instanceof AssetExtraInfo<?> asset && asset.getKey() != null
            ? String.valueOf(asset.getKey())
            : null;

        RequirementCompile compile = new RequirementCompile(treeId != null ? treeId : "SkillTree");
        IRequirement[] requirements = SkillNodeRequirement.withDefaultTree(treeId,
            () -> compile.requirements(array, "Requirements"));

        for (String error : compile.errors())
            LOGGER.atWarning().log("[SkillTree] %s", error);

        return requirements;
    }
}
