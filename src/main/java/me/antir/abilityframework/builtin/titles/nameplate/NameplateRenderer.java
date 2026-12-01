package me.antir.abilityframework.builtin.titles.nameplate;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Draws a composed {@link NameplateText} for an entity.
 *
 * <p>The seam between "what the nameplate says" (contributors) and "how it is displayed".
 * {@link NameplateService} composes once and hands the result here, so a richer display can be
 * swapped in via {@link NameplateService#setRenderer} without any contributor changing.
 *
 * <p>The default {@link NativeNameplateRenderer} writes {@link NameplateText#plain()} to the
 * engine's {@code Nameplate} component with one plate colour ({@link NameplateService#plateColor}).
 * The engine broadcasts that one string and colour identically to every viewer, and has no
 * per-run colour. A renderer able to draw per-run colour would walk
 * {@link NameplateText#segments()} instead.
 *
 * <p>Implementations are called on the world thread and must not block.
 */
public interface NameplateRenderer
{
    /** Stable id, used for logging and for swapping renderers. */
    @Nonnull
    String id();

    /** Draws {@code text} for the entity described by {@code ctx}. */
    void render(@Nonnull NameplateRenderContext ctx, @Nonnull NameplateText text);

    /**
     * Draws the nameplate with contributor boundaries preserved, so a renderer able to stack lines
     * can put each contributor on its own line.
     *
     * <p>{@code text} is the same content flattened onto one line. The default ignores {@code lines}
     * and renders the flattened form, which is correct for the engine nameplate — it is a single
     * string and treats {@code '\n'} as a stray glyph rather than a break.
     *
     * @param lines one entry per non-blank contributor, in {@link NameplateContributor#order()} order
     */
    default void render(@Nonnull NameplateRenderContext ctx, @Nonnull NameplateText text,
                        @Nonnull java.util.List<NameplateText> lines) {
        render(ctx, text);
    }

    /**
     * Whether this renderer can display per-segment colour (one colour per whole plate does not
     * count — every engine-backed renderer has that). Contributors never need to check
     * this — they always emit colour and the renderer decides — but callers that also drive a
     * colour-capable surface (chat, UI) can use it to stay consistent with the plate.
     */
    default boolean supportsColor() { return false; }

    /**
     * Where and how to draw.
     *
     * @param store          the entity store; safe for reads on the calling thread
     * @param ref            the entity whose nameplate is being drawn
     * @param commandBuffer  present when rendering from inside a system, where structural
     *                       component adds must be routed through the buffer rather than the store
     * @param ensure         {@code true} to attach a missing display component (NPCs get no
     *                       nameplate by default), {@code false} to skip entities that lack one
     */
    record NameplateRenderContext(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                                  @Nullable CommandBuffer<EntityStore> commandBuffer, boolean ensure)
    {}
}
