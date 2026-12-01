package me.antir.abilityframework.builtin.ability3.core.query;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.exception.CodecException;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.selector.HorizontalSelector;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.selector.Selector;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.selector.SelectorType;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.selector.StabSelector;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructFilter;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.bson.BsonValue;

import java.io.IOException;

/**
 * Wraps the engine's interaction hit detection — the exact machinery unarmed/sword
 * swings use (design doc 12). Engine selector types can be used DIRECTLY as the query
 * "Type" (shorthand, registered via {@link #SHORTHAND_CODEC}):
 *
 * <pre>
 * "Query": { "Type": "Horizontal", "Length": 100, "EndDistance": 3.0, "Direction": "ToRight" }
 * "Query": { "Type": "Raycast", "Distance": 20 }
 * </pre>
 *
 * The longhand form sets the wrapper options (sweep duration, self-inclusion):
 *
 * <pre>
 * "Query": { "Type": "Selector", "SweepSeconds": 0.4, "IncludeSelf": false,
 *            "Selector": { "Type": "Stab", ... } }
 * </pre>
 *
 * Engine types: Horizontal and Stab (swept frustum + line of sight), Raycast,
 * AOECircle, AOECylinder. Swept types are ticked in tick-rate slices across the
 * SweepSeconds window within one gather (each engine tick only covers the arc swept
 * since the previous one), deduplicating targets hit by multiple slices.
 */
public class SelectorQuery implements TargetQuery
{
    /**
     * Engine SelectorType dispatch re-keyed onto "Type": the engine's map codec
     * dispatches on "Id", but our whole DSL (and the query registry around this)
     * uses "Type". Resolves the per-selector codec from the engine registry by the
     * "Type" value and delegates, so JSON stays uniform.
     */
    private static final Codec<SelectorType> SELECTOR_BY_TYPE = new Codec<>()
    {
        @Override
        public SelectorType decode(BsonValue bsonValue, ExtraInfo extraInfo)
        {
            BsonValue id = bsonValue.asDocument().get("Type");
            Codec<? extends SelectorType> codec = id != null && id.isString()
                ? SelectorType.CODEC.getCodecFor(id.asString().getValue()) : null;
            if (codec == null) throw new CodecException("Unknown engine selector \"Type\": " + id);
            extraInfo.ignoreUnusedKey("Type");
            try
            {
                return codec.decode(bsonValue, extraInfo);
            }
            finally
            {
                extraInfo.popIgnoredUnusedKey();
            }
        }

        @Override
        public BsonValue encode(SelectorType selector, ExtraInfo extraInfo)
        {
            org.bson.BsonDocument doc = SelectorType.CODEC.encode(selector, extraInfo).asDocument();
            BsonValue id = doc.remove("Id");
            if (id != null) doc.put("Type", id);
            return doc;
        }

        @Override
        public SelectorType decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException
        {
            reader.mark();
            Codec<? extends SelectorType> codec = null;
            if (RawJsonReader.seekToKey(reader, "Type")) codec = SelectorType.CODEC.getCodecFor(reader.readString());
            reader.reset();
            if (codec == null) throw new CodecException("Unknown engine selector \"Type\"", reader, extraInfo, null);
            extraInfo.ignoreUnusedKey("Type");
            try
            {
                return codec.decodeJson(reader, extraInfo);
            }
            finally
            {
                extraInfo.popIgnoredUnusedKey();
            }
        }

        @Override
        public Schema toSchema(SchemaContext context) {
            return SelectorType.CODEC.toSchema(context);
        }
    };

    public static final BuilderCodec<SelectorQuery> CODEC = BuilderCodec.builder(SelectorQuery.class, SelectorQuery::new)
        .append(new KeyedCodec<>("Selector", SELECTOR_BY_TYPE, true), (q, v) -> q.selectorType = v, q -> q.selectorType)
        .documentation("An engine selector config, dispatched on its own \"Type\" key.").add()
        .append(new KeyedCodec<>("SweepSeconds", Codec.FLOAT), (q, v) -> q.sweepSeconds = v, q -> q.sweepSeconds)
        .documentation("Nominal duration of the swing the selector sweep represents.").add()
        .append(new KeyedCodec<>("IncludeSelf", Codec.BOOLEAN), (q, v) -> q.includeSelf = v, q -> q.includeSelf).add()
        .append(new KeyedCodec<>("Filter", ConstructFilter.CODEC), (q, v) -> q.filter = v, q -> q.filter).add()
        .build();

    /**
     * Shorthand codec: decodes the SAME object straight through the engine's selector
     * dispatch (re-keyed onto our "Type"; the ids match), wrapped with default
     * options. Registered in the query registry once per engine selector id.
     */
    public static final Codec<SelectorQuery> SHORTHAND_CODEC = new Codec<>()
    {
        @Override
        public SelectorQuery decode(BsonValue bsonValue, ExtraInfo extraInfo)
        {
            return new SelectorQuery(SELECTOR_BY_TYPE.decode(bsonValue, extraInfo));
        }

        @Override
        public BsonValue encode(SelectorQuery query, ExtraInfo extraInfo) {
            return SELECTOR_BY_TYPE.encode(query.selectorType, extraInfo);
        }

        @Override
        public SelectorQuery decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException {
            return new SelectorQuery(SELECTOR_BY_TYPE.decodeJson(reader, extraInfo));
        }

        @Override
        public Schema toSchema(SchemaContext context) {
            return SELECTOR_BY_TYPE.toSchema(context);
        }
    };

    private SelectorType selectorType;
    private float sweepSeconds = 0.25f;
    private boolean includeSelf;
    private ConstructFilter filter;

    public SelectorQuery() {}

    public SelectorQuery(SelectorType selectorType)
    {
        this.selectorType = selectorType;
    }

    public SelectorQuery(SelectorType selectorType, float sweepSeconds, boolean includeSelf)
    {
        this.selectorType = selectorType;
        this.sweepSeconds = sweepSeconds;
        this.includeSelf = includeSelf;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (selectorType == null) ctx.error("Selector query is missing its \"Selector\"");
        if (sweepSeconds <= 0.0f)
        {
            ctx.push("SweepSeconds");
            ctx.error("must be > 0");
            ctx.pop();
        }
    }

    @Override
    public void gather(AbilityContext ctx)
    {
        Ref<EntityStore> anchor = anchorRef(ctx);
        // Runtime selectors are stateful per swing; one fresh instance per gather.
        Selector selector = selectorType.newSelector();
        // Swept selectors cover only the arc segment swept SINCE THE LAST tick (the
        // frustum is one slice, rotated to the slice's trailing edge) — a single tick
        // with time == runTime is one giant slice rotated to the END of the arc, which
        // misses everything in front of the attacker. Emulate the engine's per-frame
        // ticking instead: slice the window at the world tick rate and select after
        // every slice; non-swept selectors (Raycast, AOE) need just one pass.
        int steps = selectorType instanceof HorizontalSelector || selectorType instanceof StabSelector
            ? Math.clamp(Math.round(sweepSeconds * ctx.tps()), 2, 12) : 1;
        for (int i = 1; i <= steps; i++)
        {
            selector.tick(ctx.commandBuffer, anchor, sweepSeconds * i / steps, sweepSeconds);
            selector.selectTargetEntities(ctx.commandBuffer, anchor,
                // The executor reuses its hit-location vector; addTarget copies it.
                (target, hitLocation) -> addUnique(ctx, target, hitLocation),
                target -> accept(ctx, target));
        }
    }

    /**
     * Construct-driven lists aim from the construct when it can host a selector
     * (transform + head rotation + model, all asserted by the engine's runtime
     * selectors); otherwise — and for plain casts — from the caster.
     */
    private static Ref<EntityStore> anchorRef(AbilityContext ctx)
    {
        if (AbilityContext.sameEntity(ctx.self, ctx.caster)) return ctx.caster;
        boolean hostable = ctx.commandBuffer.getComponent(ctx.self, TransformComponent.getComponentType()) != null
            && ctx.commandBuffer.getComponent(ctx.self, HeadRotation.getComponentType()) != null
            && ctx.commandBuffer.getComponent(ctx.self, ModelComponent.getComponentType()) != null;
        return hostable ? ctx.self : ctx.caster;
    }

    /** Multiple sweep slices can hit the same entity; keep the first hit location. */
    private static void addUnique(AbilityContext ctx, Ref<EntityStore> target, org.joml.Vector4d hitLocation)
    {
        for (int i = 0; i < ctx.targetCount; i++)
            if (AbilityContext.sameEntity(ctx.targets[i], target)) return;
        ctx.addTarget(target, hitLocation);
    }

    private boolean accept(AbilityContext ctx, Ref<EntityStore> target)
    {
        if (!includeSelf && AbilityContext.sameEntity(target, ctx.caster)) return false;
        if (!AbilityContext.sameEntity(ctx.self, ctx.caster) && AbilityContext.sameEntity(target, ctx.self))
            return false;
        return filter == null || filter.test(ctx, target);
    }
}
