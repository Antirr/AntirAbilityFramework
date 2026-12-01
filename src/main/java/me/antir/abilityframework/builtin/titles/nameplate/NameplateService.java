package me.antir.abilityframework.builtin.titles.nameplate;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.nameplate.Nameplate;
import com.hypixel.hytale.server.core.modules.entity.component.DisplayNameComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Composes an entity's floating nameplate from a set of registered
 * {@link NameplateContributor}s and hands the result to a {@link NameplateRenderer}.
 *
 * <p>This is the single shared nameplate surface for the whole plugin stack:
 * AntirTitles contributes the equipped title, ArcaneContent the grade,
 * SwordTaleOnline the level, etc. Each plugin registers a contributor in its
 * {@code setup()} and calls {@link #refresh} whenever its data changes.
 *
 * <h2>Colour</h2>
 * Composition is colour-aware end to end: contributors emit {@link NameplateSegment}s and the
 * service joins them into a {@link NameplateText}. The engine plate takes ONE colour for the
 * whole plate, so the renderers reduce each plate (or each hologram line) to a single colour via
 * {@link NameplateText#dominantColor()} / {@link #plateColor}. For players that colour also
 * tints their name in the map's player list. Per-run colour is still available to callers
 * ({@link #compose}) for surfaces that can draw it, like chat.
 *
 * <h2>Native-nameplate limitations</h2>
 * The engine nameplate is a single <b>global</b> string with one optional colour, broadcast
 * identically to every viewer — no per-run colour, no icon, no per-viewer text. Two consequences
 * callers must know:
 * <ul>
 *   <li>There is no "show my nameplate to myself only" — visibility is all-or-nothing
 *       for every viewer.</li>
 *   <li>For <b>players</b>, the engine's {@code NameplateRefChangeSystem} overwrites
 *       the nameplate text whenever {@code DisplayNameComponent} changes, so callers
 *       must {@link #refresh} again after any display-name change.</li>
 * </ul>
 *
 * <p>Thread model: {@link #refresh} reads and writes component fields in place and
 * must be called on the world thread (from event/system handlers), never off-thread.
 */
public final class NameplateService
{
    private static final NameplateService INSTANCE = new NameplateService();

    /** Order of the built-in base-name section. Contributors sort around this. */
    public static final int NAME_ORDER = 0;

    /**
     * Separator between contributor sections. The native engine nameplate is a SINGLE-LINE plain
     * string — {@code '\n'} is not a line break there, it renders as a stray {@code '?'} glyph — so
     * sections are joined on one line. True multi-line stacking needs a renderer that does not
     * depend on the native {@link Nameplate} component.
     */
    private static final String SEGMENT_SEPARATOR = "  ";

    /** Copy-on-write so plugin setup() registration races with nothing at runtime. */
    private final List<NameplateContributor> contributors = new CopyOnWriteArrayList<>();

    private volatile NameplateRenderer renderer = new NativeNameplateRenderer();

    private NameplateService()
    {
        // The base name (username / NPC display name) is itself a contributor so
        // ordering with title/grade/level is uniform.
        register(new NameContributor());
    }

    @Nonnull
    public static NameplateService get() { return INSTANCE; }

    // ======================== REGISTRATION ========================
    /**
     * Registers a contributor. Idempotent by {@link NameplateContributor#id()} —
     * re-registering the same id replaces the previous instance. Safe to call from
     * plugin {@code setup()}.
     */
    public void register(@Nonnull NameplateContributor contributor)
    {
        contributors.removeIf(c -> c.id().equals(contributor.id()));
        contributors.add(contributor);
        contributors.sort(Comparator.comparingInt(NameplateContributor::order));
    }

    /**
     * Installs the renderer used by every subsequent {@link #refresh}. Replaces the default
     * {@link NativeNameplateRenderer}. Contributors are unaffected — they always emit colour,
     * and the renderer decides what to do with it.
     */
    public void setRenderer(@Nonnull NameplateRenderer renderer) {
        this.renderer = renderer;
    }

    @Nonnull
    public NameplateRenderer getRenderer() {
        return renderer;
    }

    // ======================== REFRESH ========================
    /**
     * Recomposes the entity's nameplate and renders it. With the default renderer this is a no-op
     * for entities that have no {@link Nameplate} (the engine attaches one to players
     * automatically; NPCs need one ensured first — see {@link #ensureNameplate}).
     */
    public void refresh(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref)
    {
        render(new NameplateRenderer.NameplateRenderContext(store, ref, null, false));
    }

    /**
     * Command-buffer variant for use from systems (RefSystem/RefChangeSystem/ticking). Ensures the
     * entity has a display component — creating one for NPCs that lack it — and renders into it.
     * This is the correct path inside systems: a plain {@code store.getComponent(Nameplate)} would
     * miss an NPC with no nameplate yet (leaving it blank forever), and structural adds from a
     * system must route through the buffer.
     *
     * <p>Composition reads contributor components from the {@code store}, so call this once the
     * driving component (e.g. MobLevel) is actually present in the store — e.g. from a
     * {@code RefChangeSystem}'s {@code onComponentAdded}.
     */
    public void refresh(@Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Store<EntityStore> store,
                        @Nonnull Ref<EntityStore> ref)
    {
        render(new NameplateRenderer.NameplateRenderContext(store, ref, commandBuffer, true));
    }

    /**
     * Ensures the entity has a display component (attaching one if absent) and then renders,
     * using the command buffer for the structural add. Use for NPCs from systems, which the
     * engine does not give a nameplate by default.
     */
    public void ensureNameplate(@Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Store<EntityStore> store,
                                @Nonnull Ref<EntityStore> ref)
    {
        refresh(commandBuffer, store, ref);
    }

    /**
     * Store-direct ensure+render, for contexts where direct structural writes are safe — spawn
     * postSpawn callbacks and event handlers (NOT inside a ticking/ref system).
     */
    public void ensureNameplate(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref)
    {
        render(new NameplateRenderer.NameplateRenderContext(store, ref, null, true));
    }

    private void render(@Nonnull NameplateRenderer.NameplateRenderContext ctx)
    {
        // Composed once and handed over both ways: flattened for the engine nameplate, and split by
        // contributor for renderers that can stack lines.
        List<NameplateText> lines = composeLines(ctx.store(), ctx.ref());
        renderer.render(ctx, flatten(lines), lines);
    }

    // ======================== COMPOSITION ========================
    /**
     * Runs every contributor for the entity and joins the non-empty sections, preserving each
     * section's colour. Exposed so colour-capable surfaces (chat prefixes, UI panels) can render
     * the same composition the nameplate uses.
     */
    @Nonnull
    public NameplateText compose(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref) {
        return flatten(composeLines(store, ref));
    }

    /**
     * Runs every contributor and returns their sections separately, one entry per non-blank
     * contributor in {@link NameplateContributor#order()} order.
     *
     * <p>Contributor boundaries are exactly where line breaks belong, so a renderer that can stack
     * lines (one display entity per line) uses this, while the engine nameplate — a single string
     * with no line breaks — uses {@link #compose}.
     */
    @Nonnull
    public List<NameplateText> composeLines(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref)
    {
        NameplateContext ctx = buildContext(store, ref);

        List<NameplateText> lines = new ArrayList<>(contributors.size());
        for (NameplateContributor contributor : contributors)
        {
            NameplateText section;
            try
            {
                section = contributor.contributeSegments(ctx);
            }
            catch (RuntimeException ex)
            {
                // A misbehaving contributor must never blank out everyone's nameplate.
                continue;
            }

            if (section == null || section.isBlank()) continue;
            lines.add(section);
        }

        return lines;
    }

    /** Joins composed lines onto one line, for surfaces that cannot break lines. */
    @Nonnull
    private static NameplateText flatten(@Nonnull List<NameplateText> lines)
    {
        if (lines.isEmpty()) return NameplateText.empty();
        if (lines.size() == 1) return lines.get(0);

        List<NameplateSegment> segments = new ArrayList<>();
        for (NameplateText line : lines)
        {
            if (!segments.isEmpty()) segments.add(NameplateSegment.of(SEGMENT_SEPARATOR));
            segments.addAll(line.segments());
        }
        return new NameplateText(segments).compact();
    }

    /**
     * The single colour for a plate built from {@code lines}, for surfaces that take one colour for
     * everything: the one-string engine plate, and the player's name in the map's player list.
     *
     * <p>The first line, in contributor {@link NameplateContributor#order()} order, that has a
     * {@link NameplateText#dominantColor()} decides. Order already encodes what leads the plate
     * (grade, then title, then name), so whatever reads first sets the tint. The built-in name
     * section is uncoloured, so a plate with no coloured section returns {@code null} and the
     * client draws its default colour.
     */
    @Nullable
    public static String plateColor(@Nonnull List<NameplateText> lines)
    {
        for (NameplateText line : lines)
        {
            String color = line.dominantColor();
            if (color != null) return color;
        }
        return null;
    }

    /** Convenience: the composed nameplate flattened to plain text. */
    @Nonnull
    public String composePlain(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref) {
        return compose(store, ref).plain();
    }

    @Nonnull
    private NameplateContext buildContext(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref)
    {
        PlayerRef playerRef = store.getComponent(ref, PlayerRef.getComponentType());
        boolean isPlayer = playerRef != null;

        String name = "";
        DisplayNameComponent display = store.getComponent(ref, DisplayNameComponent.getComponentType());
        if (display != null)
        {
            Message message = display.getDisplayName();
            if (message != null) name = message.getAnsiMessage();
        }
        if ((name == null || name.isEmpty()) && playerRef != null) name = playerRef.getUsername();
        if (name == null) name = "";

        return new NameplateContext(store, ref, isPlayer, name);
    }

    /**
     * Built-in contributor that emits the entity's base name at {@link #NAME_ORDER}.
     *
     * <p>Emits the name as a literal segment rather than routing it through
     * {@link NameplateFormatter}: usernames and NPC display names are untrusted text, and a
     * player called {@code <red>} must render as those characters, not recolour their own plate.
     */
    private static final class NameContributor implements NameplateContributor
    {
        @Nonnull @Override public String id() { return "name"; }
        @Override public int order() { return NAME_ORDER; }

        @Nonnull
        @Override
        public NameplateText contributeSegments(@Nonnull NameplateContext ctx)
        {
            String name = ctx.name();
            if (name.isBlank()) return NameplateText.empty();
            return NameplateText.of(name);
        }
    }
}
