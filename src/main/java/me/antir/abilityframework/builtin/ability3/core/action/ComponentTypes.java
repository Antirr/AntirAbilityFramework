package me.antir.abilityframework.builtin.ability3.core.action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentRegistry;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

import java.util.HashMap;
import java.util.Map;

/**
 * Name-to-{@link ComponentType} resolution for the data-driven {@code AddComponent} /
 * {@code RemoveComponent} actions.
 *
 * <p>There is no framework-side component registry and there does not need to be: the engine's
 * {@link ComponentRegistry} already stores the registration name and the {@code BuilderCodec}
 * for every component registered through the {@code (Class, String, BuilderCodec)} overload, and
 * exposes both off the immutable {@code Data} snapshot. This is the same
 * name &rarr; type &rarr; codec path the engine's own entity load uses
 * ({@code Holder.loadComponentsMap}).
 *
 * <p>The engine registry alone is not enough, because a name there is inseparable from disk
 * persistence: the named overload demands a codec, and persistence is decided purely by
 * {@code codec != null}. Naming {@link PullHold} to
 * make it addressable would start persisting a dangling {@code Ref} across a reload.
 *
 * <p>So names resolve in two steps. Attaching or removing a component needs only the
 * {@link ComponentType} — no codec, no engine name — and only <em>authoring field data</em>
 * needs a codec. The framework therefore keeps its own {@link #alias} table for its
 * factory-only components: they become addressable by {@code AddComponent} (bare) and
 * {@code RemoveComponent} while staying non-persistent. Authoring {@code Data}/{@code Set} into
 * one still fails at link, because there genuinely is no codec to decode through.
 */
public final class ComponentTypes
{
    private ComponentTypes() {}

    /** Framework-side names for components the engine registry cannot name without persisting them. */
    private static final Map<String, ComponentType<EntityStore, ? extends Component<EntityStore>>> ALIASES = new HashMap<>();

    /**
     * Registers a JSON-addressable name for a factory-only component. Call during component
     * registration. Engine names win on collision, so an alias may never shadow one.
     */
    public static void alias(String name, ComponentType<EntityStore, ? extends Component<EntityStore>> type)
    {
        if (name == null || name.isEmpty() || type == null) return;
        if (data().getComponentType(name) != null)
            throw new IllegalArgumentException("component alias '" + name + "' collides with an engine-registered component name");

        ComponentType<EntityStore, ? extends Component<EntityStore>> previous = ALIASES.put(name, type);
        if (previous != null && previous != type)
            throw new IllegalArgumentException("duplicate component alias '" + name + "'");
    }

    /**
     * The registry snapshot. Deliberately the {@code _internal_} view: link runs on the asset
     * load path rather than a store thread, and {@code getData()} asserts the store thread.
     * Reads here are lookup-only against an immutable snapshot.
     */
    private static ComponentRegistry.Data<EntityStore> data() {
        return EntityStore.REGISTRY._internal_getData();
    }

    /**
     * Resolves a registered component name, recording a link error (and returning null) when it
     * is missing or unknown. Guards the null name explicitly — the registry maps every
     * factory-only component onto the single {@code null} key, so a null lookup would otherwise
     * return whichever unnamed component registered last.
     */
    @SuppressWarnings("unchecked")
    public static ComponentType<EntityStore, Component<EntityStore>> resolve(LinkContext ctx, String field, String name)
    {
        ctx.push(field);
        try
        {
            if (name == null || name.isEmpty())
            {
                ctx.error("component name is required");
                return null;
            }
            ComponentType<EntityStore, ?> type = data().getComponentType(name);
            if (type == null) type = ALIASES.get(name);
            if (type == null)
            {
                ctx.error("unknown component '" + name + "'");
                return null;
            }
            return (ComponentType<EntityStore, Component<EntityStore>>) type;
        }
        finally
        {
            ctx.pop();
        }
    }

    /**
     * The component's registered codec as a {@link BuilderCodec}, or null when it has none.
     * The named registration overload only accepts a {@code BuilderCodec}, so the cast holds for
     * anything {@link #resolve} can return; the instanceof keeps a future registry change from
     * turning that assumption into a runtime ClassCastException mid-cast.
     */
    @SuppressWarnings("unchecked")
    public static BuilderCodec<Component<EntityStore>> builderCodec(ComponentType<EntityStore, Component<EntityStore>> type)
    {
        Codec<Component<EntityStore>> codec = data().getComponentCodec(type);
        return codec instanceof BuilderCodec<?> builder ? (BuilderCodec<Component<EntityStore>>) builder : null;
    }
}
