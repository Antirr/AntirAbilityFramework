package me.antir.abilityframework.builtin.ability.data.query.sources;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.selector.HorizontalSelector;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.selector.RaycastSelector;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.selector.Selector;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.selector.SelectorType;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.selector.StabSelector;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.query.IQuerySource;
import me.antir.abilityframework.builtin.ability.data.query.QueryCollector;
import me.antir.abilityframework.builtin.ability.data.query.QueryKind;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * The engine's own hit detection, as a query source.
 *
 * <pre>
 * { "Query": { "Horizontal": { "Length": 100, "EndDistance": 3.0, "Direction": "ToRight" } } }
 * { "Query": { "Stab": { "EndDistance": 4.0, "SweepSeconds": 0.3 } } }
 * { "Query": { "Selector": { "Type": "AOECircle", "Range": 6 } } }
 * </pre>
 *
 * <p>A swept, oriented frustum against real oriented boxes, with the engine's sight provider walking
 * real block hitboxes: exactly what native swings are, and the only source the client also knows.
 *
 * <ul>
 * <li>Each engine selector id is registered as its own key; {@code "Selector"} + {@code Type} is the
 *     longhand, reaching selectors added later.</li>
 * <li>Swept selectors cover only the arc since their last tick, so the window is ticked in slices at
 *     the world tick rate (as the engine does per frame); targets hit by several slices are taken once.
 *     One big tick would be a single slice at the end of the swing.</li>
 * <li>Entities only: an engine selector's block half runs the full hit test per cube position.</li>
 * </ul>
 */
public final class SelectorSource implements IQuerySource
{
    private static final int MIN_STEPS = 2;
    private static final int MAX_STEPS = 12;

    private static final float DEFAULT_SWEEP_SECONDS = 0.25f;

    private final SelectorType selectorType;
    private final float sweepSeconds;
    private final boolean includeCaster;
    private final boolean swept;
    private final boolean occludes;

    public SelectorSource(SelectorType selectorType, float sweepSeconds, boolean includeCaster)
    {
        this.selectorType = selectorType;
        this.sweepSeconds = sweepSeconds;
        this.includeCaster = includeCaster;
        this.swept = selectorType instanceof HorizontalSelector || selectorType instanceof StabSelector;
        // Swept types run the engine's sight provider and raycasts stop at blocks; area selectors test
        // no terrain, so they get the collector's sight walk.
        this.occludes = this.swept || selectorType instanceof RaycastSelector;
    }

    // ======================== AUTHORING ========================
    /** The longhand: {@code { "Selector": { "Type": "Horizontal", … } }}. */
    @Nullable
    public static IQuerySource compile(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String named = Bson.str(config, "Type", null);
        if (named == null || named.isEmpty())
        {
            out.error("Type", "names the engine selector to run — write \"Horizontal\", \"Stab\","
                + " \"Raycast\", \"AOECircle\", \"AOECylinder\" or \"Donut\","
                + " or use the id directly as the query's source key");
            return null;
        }
        return compile(named, body, out);
    }

    /** The shorthand (source key is the selector id), resolved via the engine codec map at compile time. */
    @Nullable
    public static IQuerySource compile(String engineId, @Nullable BsonValue body, AbilityCompile out)
    {
        Codec<? extends SelectorType> codec = SelectorType.CODEC.getCodecFor(engineId);
        if (codec == null)
        {
            out.error("Type", "'" + engineId + "' is not an engine selector");
            return null;
        }

        BsonDocument config = Bson.asDoc(body);
        float sweepSeconds = Bson.f(config, "SweepSeconds", DEFAULT_SWEEP_SECONDS);
        if (sweepSeconds <= 0.0f)
        {
            out.error("SweepSeconds", "is how long the swing this stands for takes; it has to be positive");
            return null;
        }
        boolean includeCaster = Bson.bool(config, "IncludeCaster", false);

        // Strip our own keys and comment keys before the engine codec sees the document.
        BsonDocument engineConfig = config == null ? new BsonDocument() : Bson.copy(config).asDocument();
        engineConfig.remove("Type");
        engineConfig.remove("SweepSeconds");
        engineConfig.remove("IncludeCaster");
        engineConfig.keySet().removeIf(Bson::isComment);

        // Not null (an unknown key would NPE) and not a plain ExtraInfo (it discards unknown keys),
        // so typos are reported as typos.
        Unknowns info = new Unknowns();
        try
        {
            SelectorType selectorType = codec.decode(engineConfig, info);
            if (selectorType == null)
            {
                out.error("'" + engineId + "' decoded to nothing");
                return null;
            }
            return new SelectorSource(selectorType, sweepSeconds, includeCaster);
        }
        catch (RuntimeException e)
        {
            out.error("'" + engineId + "' could not be read: " + e);
            return null;
        }
        finally
        {
            // In finally: validation throws after reading (usually about the required field the
            // typo left unset), and the typo itself is the more useful report.
            for (String unknown : info.getUnknownKeys())
                out.error(unknown, "is not a field of the " + engineId + " selector");
        }
    }

    @Override
    public int kinds() {
        return QueryKind.ENTITY.bit();
    }

    @Override
    public boolean resolvesOcclusion() {
        return this.occludes;
    }

    // ======================== EXECUTION ========================
    @Override
    public void collect(QueryCollector out)
    {
        if (!out.wants(QueryKind.ENTITY)) return;

        AbilityContext ctx = out.context();
        // Engine selectors need a command buffer; a context outside a tick finds nothing.
        CommandBuffer<EntityStore> buffer = ctx.commandBuffer();
        if (buffer == null) return;

        Ref<EntityStore> anchor = ctx.getCasterRef();
        if (!anchor.isValid() || !canHost(ctx, anchor)) return;

        Vector3d origin = Aim.origin(ctx);
        if (origin != null) out.origin(origin.x, origin.y, origin.z);

        // Fresh per sweep (per-swing state). Some types return a shared instance; those are stateless.
        Selector selector = this.selectorType.newSelector();
        int steps = this.swept
            ? Math.clamp(Math.round(this.sweepSeconds * ctx.tps()), MIN_STEPS, MAX_STEPS)
            : 1;

        // Dedupe across slices by ref index (with an order in effect the result fills only at the end).
        IntOpenHashSet seen = new IntOpenHashSet();

        for (int i = 1; i <= steps; i++)
        {
            selector.tick(buffer, anchor, this.sweepSeconds * i / steps, this.sweepSeconds);
            selector.selectTargetEntities(buffer, anchor,
                (target, hit) ->
                {
                    if (target == null || !seen.add(target.getIndex())) return;
                    // The engine reuses the hit vector; copy the doubles out.
                    out.offer(target, hit.x, hit.y, hit.z);
                },
                target -> this.includeCaster || target == null || target.getIndex() != anchor.getIndex());

            if (out.full(QueryKind.ENTITY)) return;
        }
    }

    /** An {@link ExtraInfo} that keeps unknown keys (the base class discards them). */
    private static final class Unknowns extends ExtraInfo
    {
        private final List<String> keys = new ArrayList<>();

        @Override
        protected void recordUnknownKey(String key) {
            this.keys.add(key);
        }

        @Override
        public List<String> getUnknownKeys() {
            return this.keys;
        }
    }

    /**
     * Whether an entity can anchor an engine selector. The engine only asserts these components (an NPE
     * in shipped builds), and constructs often lack a head rotation.
     */
    private static boolean canHost(AbilityContext ctx, Ref<EntityStore> anchor)
    {
        return ctx.getStore().getComponent(anchor, TransformComponent.getComponentType()) != null
            && ctx.getStore().getComponent(anchor, HeadRotation.getComponentType()) != null
            && ctx.getStore().getComponent(anchor, ModelComponent.getComponentType()) != null;
    }
}
