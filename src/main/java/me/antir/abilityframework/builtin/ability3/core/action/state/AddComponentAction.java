package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;
import me.antir.abilityframework.builtin.ability3.core.action.ComponentTypes;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.builder.BuilderField;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.bson.BsonDocument;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Attaches a registered component to the anchor entity, optionally authoring its fields — the
 * generic replacement for writing a new Java action every time an ability needs to stamp a
 * component.
 *
 * <p>Three layers, cheapest first:
 * <ul>
 *   <li>{@code Component} alone — a bare attach. Works for any named or aliased component,
 *       including data-free markers.</li>
 *   <li>{@code Data} — static fields, decoded through the component's own codec, so every field
 *       the component can persist is authorable with the exact JSON keys and types it declares.</li>
 *   <li>{@code Set} — per-cast numeric overrides applied after {@code Data}, keyed by the same
 *       JSON field names. Each value is a {@link ScaledFloat}: a constant, a per-level array, an
 *       {@code @Param}, or a formula over the runtime variables ({@code level}, {@code charge},
 *       {@code tick}, ...). This is what lets a component whose values depend on the cast —
 *       an expiry tick, a level-scaled multiplier — be authored instead of coded.</li>
 * </ul>
 *
 * <pre>{ "Type": "AddComponent", "Component": "Frozen", "Target": "Targets" }
 *
 * { "Type": "AddComponent", "Component": "AntirSuspension", "Target": "Self",
 *   "Data": { "Reason": "Timeline" },
 *   "Set":  { "ExpiryTick": "tick + 240" } }</pre>
 *
 * <p>One numeric caveat: {@code Set} values carry through {@link ScaledFloat}, which is
 * {@code float}, so a {@code long} field only stays exact below 2^24. That is ~6.5 days of
 * uptime at 30 ticks per second for a field holding an absolute {@code tick} — past that, an
 * authored deadline drifts by a tick or more. Long-lived absolute-tick fields are better set
 * from Java; short-lived ones (the usual case for an ability) are unaffected.
 *
 * <p>Field data requires a codec, so it is only available on components the engine registry
 * names; a framework alias ({@link ComponentTypes}) grants the bare attach only. Both are
 * reported at link, never at runtime.
 */
public class AddComponentAction implements Action
{
    private static final FieldBinding[] NO_BINDINGS = new FieldBinding[0];

    public static final BuilderCodec<AddComponentAction> CODEC = BuilderCodec.builder(AddComponentAction.class, AddComponentAction::new)
        .append(new KeyedCodec<>("Component", Codec.STRING, true), (a, v) -> a.componentName = v, a -> a.componentName)
        .documentation("Registered component name, e.g. \"Frozen\" or \"AntirConstruct\".").add()
        .append(new KeyedCodec<>("Data", Codec.BSON_DOCUMENT), (a, v) -> a.data = v, a -> a.data)
        .documentation("Static field values, decoded through the component's own codec. Omit for a bare attach.").add()
        .append(new KeyedCodec<>("Set", new MapCodec<>(ScaledFloat.CODEC, LinkedHashMap::new)), (a, v) -> a.set = v != null ? v : new LinkedHashMap<>(), a -> a.set)
        .documentation("Per-cast numeric overrides keyed by the component's JSON field name, applied after Data.").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Targets, a -> a.target)
        .documentation("Who to attach to: Targets (default, the gathered buffer), Caster, or Self.").add()
        .build();

    private String componentName;
    private BsonDocument data;
    private Map<String, ScaledFloat> set = new LinkedHashMap<>();
    private Anchor target = Anchor.Targets;

    private transient ComponentType<EntityStore, Component<EntityStore>> type;
    private transient BuilderCodec<Component<EntityStore>> codec;
    private transient FieldBinding[] bindings = NO_BINDINGS;

    @Override
    public void link(LinkContext ctx)
    {
        type = ComponentTypes.resolve(ctx, "Component", componentName);
        if (type == null) return;

        codec = ComponentTypes.builderCodec(type);
        if (codec == null)
        {
            // An alias-only (factory-registered) component: attachable, but there is no codec to
            // decode field data through. Say so here rather than silently dropping the fields.
            if (data != null) fieldError(ctx, "Data");
            if (!set.isEmpty()) fieldError(ctx, "Set");
            return;
        }

        // Decode once at link so malformed data fails the load instead of every cast.
        if (data != null)
        {
            ctx.push("Data");
            try
            {
                codec.decode(data, codec.getSupplier().get(), ExtraInfo.THREAD_LOCAL.get());
            }
            catch (RuntimeException e)
            {
                ctx.error("invalid data for component '" + componentName + "': " + e.getMessage());
            }
            finally
            {
                ctx.pop();
            }
        }

        bindings = set.isEmpty() ? NO_BINDINGS : new FieldBinding[set.size()];
        int slot = 0;
        for (Map.Entry<String, ScaledFloat> entry : set.entrySet())
        {
            bindings[slot++] = FieldBinding.of(ctx, codec, componentName, entry.getKey(), entry.getValue());
        }
    }

    private void fieldError(LinkContext ctx, String field)
    {
        ctx.push(field);
        ctx.error("component '" + componentName + "' has no codec, so its fields can't be authored (bare attach only)");
        ctx.pop();
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (type == null) return;

        switch (target)
        {
            case Caster -> apply(ctx, ctx.caster);
            case Self -> apply(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++) apply(ctx, ctx.targets[i]);
            }
        }
    }

    private void apply(AbilityContext ctx, Ref<EntityStore> entity)
    {
        if (entity == null || !entity.isValid()) return;

        // ensureComponent, never getComponent-then-addComponent: two writers in the same tick
        // would double-add and take down the world thread.
        Component<EntityStore> instance = ctx.ensureComponent(entity, type);
        if (instance == null) return;

        ExtraInfo extraInfo = ExtraInfo.THREAD_LOCAL.get();
        // Re-decode per cast, so re-attaching over a live instance resets it to the authored
        // state rather than leaving stale fields from the previous cast merged in.
        if (data != null && codec != null) codec.decode(data, instance, extraInfo);
        for (FieldBinding binding : bindings)
        {
            if (binding != null) binding.apply(ctx, instance, extraInfo);
        }
    }

    /**
     * One {@code "Set"} entry: a component field addressed by its JSON key and written per cast.
     *
     * <p>Resolution happens at link — the {@link BuilderField} and the numeric conversion are
     * both fixed there, so a cast is a value evaluation and a typed setter call with no lookups,
     * matching the no-strings-at-runtime guarantee the {@link Action} contract rests on.
     * Writing through {@code BuilderField.setValue} rather than the raw field also means the
     * component's own codec validators still run.
     */
    private static final class FieldBinding
    {
        private enum Kind { FLOAT, DOUBLE, INT, LONG, SHORT, BYTE, BOOLEAN }

        private final BuilderField<Component<EntityStore>, Object> field;
        private final Kind kind;
        private final ScaledFloat value;

        private FieldBinding(BuilderField<Component<EntityStore>, Object> field, Kind kind, ScaledFloat value)
        {
            this.field = field;
            this.kind = kind;
            this.value = value;
        }

        static FieldBinding of(LinkContext ctx, BuilderCodec<Component<EntityStore>> codec, String componentName, String key, ScaledFloat value)
        {
            ctx.push("Set." + key);
            try
            {
                BuilderField<Component<EntityStore>, Object> field = find(codec, key);
                if (field == null)
                {
                    ctx.error("component '" + componentName + "' has no field '" + key + "'");
                    return null;
                }
                Kind kind = kindOf(field.getCodec().getChildCodec());
                if (kind == null)
                {
                    ctx.error("field '" + key + "' is not a number or boolean, so it can't be set per cast (author it under \"Data\" instead)");
                    return null;
                }
                value.resolve(ctx, key);
                return new FieldBinding(field, kind, value);
            }
            finally
            {
                ctx.pop();
            }
        }

        /** Walks the codec's inheritance chain; a component's own fields shadow its parent's. */
        @SuppressWarnings("unchecked")
        private static BuilderField<Component<EntityStore>, Object> find(BuilderCodec<?> codec, String key)
        {
            for (BuilderCodec<?> current = codec; current != null; current = current.getParent())
            {
                List<? extends BuilderField<?, ?>> versions = current.getEntries().get(key);
                if (versions != null && !versions.isEmpty())
                {
                    // Entries are ordered by version; the last is the current one.
                    return (BuilderField<Component<EntityStore>, Object>) versions.get(versions.size() - 1);
                }
            }
            return null;
        }

        private static Kind kindOf(Codec<?> codec)
        {
            if (codec == Codec.FLOAT) return Kind.FLOAT;
            if (codec == Codec.DOUBLE) return Kind.DOUBLE;
            if (codec == Codec.INTEGER) return Kind.INT;
            if (codec == Codec.LONG) return Kind.LONG;
            if (codec == Codec.SHORT) return Kind.SHORT;
            if (codec == Codec.BYTE) return Kind.BYTE;
            if (codec == Codec.BOOLEAN || codec == Codec.NULLABLE_BOOLEAN) return Kind.BOOLEAN;
            return null;
        }

        void apply(AbilityContext ctx, Component<EntityStore> instance, ExtraInfo extraInfo)
        {
            float scaled = ctx.scaled(value);
            Object boxed = switch (kind)
            {
                case FLOAT -> scaled;
                case DOUBLE -> (double) scaled;
                case INT -> Math.round(scaled);
                case LONG -> (long) Math.floor(scaled);
                case SHORT -> (short) Math.round(scaled);
                case BYTE -> (byte) Math.round(scaled);
                case BOOLEAN -> scaled != 0.0f;
            };
            field.setValue(instance, boxed, extraInfo);
        }
    }
}
