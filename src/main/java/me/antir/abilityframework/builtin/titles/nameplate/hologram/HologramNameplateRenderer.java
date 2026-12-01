package me.antir.abilityframework.builtin.titles.nameplate.hologram;

import me.antir.abilityframework.util.MountSeats;
import com.hypixel.hytale.builtin.mounts.MountedComponent;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.NonSerialized;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import org.joml.Vector3f;
import com.hypixel.hytale.protocol.MovementControllerType;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.entity.entities.ProjectileComponent;
import com.hypixel.hytale.server.core.entity.nameplate.Nameplate;
import com.hypixel.hytale.server.core.modules.entity.component.Intangible;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.protocol.Color;
import me.antir.abilityframework.builtin.titles.nameplate.NameplateColors;
import me.antir.abilityframework.builtin.titles.nameplate.NameplateRenderer;
import me.antir.abilityframework.builtin.titles.nameplate.NameplateService;
import me.antir.abilityframework.builtin.titles.nameplate.NameplateText;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Renders a nameplate as a stack of invisible entities mounted to the owner — one per contributor
 * line — instead of a single string on the owner itself.
 *
 * <p>This buys two things the engine nameplate cannot do:
 * <ul>
 *   <li><b>Real multiple lines.</b> The native nameplate is one string and renders {@code '\n'} as
 *       a stray glyph, so grade/title/name had to be squashed onto one line. Each line is now its
 *       own entity at its own height.</li>
 *   <li><b>Visible to its owner.</b> The client hides your own nameplate in third person. A
 *       hologram is a separate entity, so it is not subject to that and you can read your own.</li>
 * </ul>
 *
 * <p><b>Mounted, not repositioned.</b> Each hologram carries a {@link MountedComponent} pointing at
 * the owner, so the client interpolates it along with whatever it is attached to. Driving position
 * from a server tick instead — the obvious alternative — visibly lags behind the player.
 *
 * <p>The owner's own {@link Nameplate} text is cleared while holograms are up, otherwise the text
 * renders twice.
 *
 * <p><b>Colour.</b> Each line is its own {@code Nameplate}, so each line gets its own colour (the
 * line's {@link NameplateText#dominantColor()}): the grade line in the grade's colour, the title
 * line in its accent, the name in the client default. A line still cannot mix colours. The
 * owner's own, empty, plate keeps the whole plate's colour ({@link NameplateService#plateColor})
 * because the engine copies a player's plate colour onto their map player-list entry.
 */
public final class HologramNameplateRenderer implements NameplateRenderer
{
    /** Height of the lowest line above the owner's origin. */
    private final float baseHeight;

    /** Vertical gap between stacked lines. */
    private final float lineHeight;

    /** Whether to build stacks for non-players too. */
    private final boolean includeNpcs;

    /** Whether each contributor gets its own line, or all of them are squashed onto one. */
    private final boolean multiLine;

    /**
     * Whether a player may see their own nameplate.
     *
     * <p>When off, that player falls back to the engine's own nameplate, which the client hides
     * from the entity the camera is attached to while still showing it to everyone else — exactly
     * the requested behaviour, and the only way to get it. There is no per-viewer hiding available
     * for a hologram: the engine's hidden-entity filter only applies to entities carrying a
     * {@code PlayerRef}, which a hologram does not.
     *
     * <p><b>Consequence:</b> this forces a single line for that player, because the engine
     * nameplate is one string. Multi-line and hidden-from-owner cannot both hold at once.
     */
    private final boolean showToOwner;

    /** Owner → its hologram line entities, top line first. */
    private static final Map<Ref<EntityStore>, List<Ref<EntityStore>>> STACKS = new ConcurrentHashMap<>();

    public HologramNameplateRenderer() {
        this(1.755f, 0.32f, false, true, true);
    }

    public HologramNameplateRenderer(float baseHeight, float lineHeight, boolean includeNpcs,
                                     boolean multiLine, boolean showToOwner)
    {
        this.baseHeight = baseHeight;
        this.lineHeight = lineHeight;
        this.includeNpcs = includeNpcs;
        this.multiLine = multiLine;
        this.showToOwner = showToOwner;
    }

    /** True when this configuration cannot honour multi-line, because hiding from the owner wins. */
    public boolean multiLineSuppressed() {
        return multiLine && !showToOwner;
    }

    @Nonnull @Override public String id() { return "hologram_stack"; }

    // ======================== RENDER ========================
    @Override
    public void render(@Nonnull NameplateRenderContext ctx, @Nonnull NameplateText text) {
        render(ctx, text, text.isBlank() ? List.of() : List.of(text));
    }

    @Override
    public void render(@Nonnull NameplateRenderContext ctx, @Nonnull NameplateText text,
                       @Nonnull List<NameplateText> lines)
    {
        Store<EntityStore> store = ctx.store();
        Ref<EntityStore> owner = ctx.ref();

        boolean isPlayer = store.getComponent(owner, PlayerRef.getComponentType()) != null;
        Color plateColor = NameplateColors.toProtocol(NameplateService.plateColor(lines));
        if (!isPlayer && !includeNpcs)
        {
            // NPCs keep the plain single-line plate — they are numerous, and the third-person
            // problem this solves only affects the player looking at themselves.
            tearDown(ctx, store, owner);
            writeNative(ctx, text.plain(), plateColor);
            return;
        }

        if (isPlayer && !showToOwner)
        {
            // Fall back to the engine nameplate: the client hides it from its own owner while still
            // showing it to everyone else, which is the only mechanism that does this. Costs
            // multi-line, since that plate is a single string.
            tearDown(ctx, store, owner);
            writeNative(ctx, text.plain(), plateColor);
            return;
        }

        List<Line> texts = new ArrayList<>(lines.size());
        if (multiLine)
        {
            for (NameplateText line : lines)
            {
                String plain = line.plain();
                if (!plain.isBlank()) texts.add(new Line(plain, NameplateColors.toProtocol(line.dominantColor())));
            }
        }
        else
        {
            String plain = text.plain();
            if (!plain.isBlank()) texts.add(new Line(plain, plateColor));
        }

        // The owner's own plate stays empty so the stack is not duplicated underneath it, but keeps
        // the plate colour: for a player that is what tints their name in the map's player list.
        writeNative(ctx, "", plateColor);
        syncStack(ctx, store, owner, texts);
    }

    /**
     * Brings the owner's hologram stack in line with {@code texts}: updates the lines that already
     * exist, spawns any that are missing, and removes the surplus.
     *
     * <p>Reusing entities rather than rebuilding the stack matters — respawning every refresh would
     * make the text visibly blink whenever a grade or title changed.
     */
    private void syncStack(@Nonnull NameplateRenderContext ctx, @Nonnull Store<EntityStore> store,
                           @Nonnull Ref<EntityStore> owner, @Nonnull List<Line> texts)
    {
        List<Ref<EntityStore>> stack = STACKS.computeIfAbsent(owner, k -> new ArrayList<>());

        synchronized (stack)
        {
            stack.removeIf(ref -> !ref.isValid());

            for (int i = stack.size() - 1; i >= texts.size(); i--)
            {
                despawn(ctx, store, stack.remove(i));
            }

            for (int i = 0; i < texts.size(); i++)
            {
                // Index 0 is the top line, so it sits highest in the stack.
                float height = baseHeight + (texts.size() - 1 - i) * lineHeight;

                if (i < stack.size()) updateLine(ctx, store, stack.get(i), texts.get(i), height);
                else
                {
                    Ref<EntityStore> spawned = spawn(ctx, store, owner, texts.get(i), i, height);
                    if (spawned != null) stack.add(spawned);
                }
            }

            if (stack.isEmpty()) STACKS.remove(owner);
        }
    }

    private static void updateLine(@Nonnull NameplateRenderContext ctx, @Nonnull Store<EntityStore> store,
                                   @Nonnull Ref<EntityStore> hologram, @Nonnull Line line, float height)
    {
        Nameplate nameplate = store.getComponent(hologram, Nameplate.getComponentType());
        if (nameplate != null)
        {
            nameplate.setText(line.text());
            nameplate.setColor(line.color());
        }

        MountedComponent mounted = store.getComponent(hologram, MountedComponent.getComponentType());
        if (mounted != null && mounted.getAttachmentOffset().y() != height)
        {
            // Replacing the component rather than mutating the offset in place: the offset is
            // exposed read-only, and a fresh component is flagged for network resend anyway.
            MountedComponent replacement = MountedComponent.forEntity(requireOwner(store, hologram), mounted.getSeatIndex(), mounted.getAnchorNodeName(),
                    new Vector3f(0f, height, 0f), MovementControllerType.Mount);

            // Buffered when rendering from a system — the store rejects a direct put while processing.
            CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();
            if (commandBuffer != null) commandBuffer.putComponent(hologram, MountedComponent.getComponentType(), replacement);
            else store.putComponent(hologram, MountedComponent.getComponentType(), replacement);
        }
    }

    @Nullable
    private static Ref<EntityStore> requireOwner(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> hologram)
    {
        NameplateHologramComponent marker = store.getComponent(hologram, NameplateHologramComponent.getComponentType());
        return marker == null ? null : marker.getOwnerRef();
    }

    // ======================== SPAWN / DESPAWN ========================
    @Nullable
    private static Ref<EntityStore> spawn(@Nonnull NameplateRenderContext ctx, @Nonnull Store<EntityStore> store,
                                          @Nonnull Ref<EntityStore> owner, @Nonnull Line line,
                                          int lineIndex, float height)
    {
        TransformComponent ownerTransform = store.getComponent(owner, TransformComponent.getComponentType());
        if (ownerTransform == null) return null;

        Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
        holder.addComponent(NetworkId.getComponentType(),
                new NetworkId(store.getExternalData().takeNextNetworkId()));
        holder.addComponent(TransformComponent.getComponentType(),
                new TransformComponent(new org.joml.Vector3d(ownerTransform.getPosition()), new Rotation3f(0f, 0f, 0f)));
        holder.ensureComponent(UUIDComponent.getComponentType());
        Nameplate nameplate = new Nameplate(line.text());
        nameplate.setColor(line.color());
        holder.addComponent(Nameplate.getComponentType(), nameplate);
        holder.addComponent(NameplateHologramComponent.getComponentType(),
                new NameplateHologramComponent(owner, lineIndex));
        holder.addComponent(ProjectileComponent.getComponentType(), new ProjectileComponent("Projectile"));
        // The Projectile appearance brings a hitbox, and it sits at head height on the owner. Without
        // Intangible the third-person crosshair ray hits it and the client aims the head at a point
        // inches from the face. ProjectileComponent.assembleDefaultProjectile adds it too.
        holder.ensureComponent(Intangible.getComponentType());

        // Never persisted — a restart rebuilds the stack from the live nameplate.
        holder.addComponent(EntityStore.REGISTRY.getNonSerializedComponentType(), NonSerialized.get());

        holder.addComponent(MountedComponent.getComponentType(),
                MountSeats.forEntity(owner, new Vector3f(0f, height, 0f), MovementControllerType.Mount));

        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();
        Ref<EntityStore> hologram = commandBuffer != null
                ? commandBuffer.addEntity(holder, AddReason.SPAWN)
                : store.addEntity(holder, AddReason.SPAWN);

        // Mounted, so physics must not also push it around. On the buffered path this has to be
        // buffered too: the ref is only a promise until the buffer flushes, so a direct store call
        // would fail both the processing guard and the ref validation.
        if (commandBuffer != null) commandBuffer.tryRemoveComponent(hologram, Velocity.getComponentType());
        else store.tryRemoveComponent(hologram, Velocity.getComponentType());
        return hologram;
    }

    private static void despawn(@Nonnull NameplateRenderContext ctx, @Nonnull Store<EntityStore> store,
                                @Nonnull Ref<EntityStore> hologram)
    {
        if (!hologram.isValid()) return;

        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();
        if (commandBuffer != null) commandBuffer.removeEntity(hologram, RemoveReason.REMOVE);
        else store.removeEntity(hologram, RemoveReason.REMOVE);
    }

    /**
     * Removes any stack this owner still has, for when they switch to the native plate. Without
     * this, turning the feature off would leave the old lines floating above them.
     */
    private static void tearDown(@Nonnull NameplateRenderContext ctx, @Nonnull Store<EntityStore> store,
                                 @Nonnull Ref<EntityStore> owner)
    {
        List<Ref<EntityStore>> stack = STACKS.remove(owner);
        if (stack == null) return;

        synchronized (stack)
        {
            for (Ref<EntityStore> hologram : stack) despawn(ctx, store, hologram);
        }
    }

    // ======================== CLEANUP ========================
    /**
     * Removes an owner's whole stack and restores their plain nameplate. Call when the feature is
     * switched off, or when the owner leaves.
     */
    public static void clear(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> owner,
                             @Nullable String restoreText)
    {
        List<Ref<EntityStore>> stack = STACKS.remove(owner);
        if (stack != null)
        {
            synchronized (stack)
            {
                for (Ref<EntityStore> hologram : stack)
                {
                    if (hologram.isValid()) store.removeEntity(hologram, RemoveReason.REMOVE);
                }
            }
        }

        if (restoreText != null)
        {
            Nameplate nameplate = store.getComponent(owner, Nameplate.getComponentType());
            if (nameplate != null) nameplate.setText(restoreText);
        }
    }

    /** Forgets owners whose entity is gone, so the registry cannot leak across reconnects. */
    public static void pruneInvalid()
    {
        STACKS.keySet().removeIf(ref -> !ref.isValid());
    }

    public static int trackedOwners() {
        return STACKS.size();
    }

    // ======================== HELPERS ========================
    /** One hologram line: its text and its colour ({@code null} = client default). */
    private record Line(@Nonnull String text, @Nullable Color color)
    {}

    /**
     * Writes {@code text} and {@code color} to the owner's native nameplate, honouring the context's
     * ensure flag. The colour is written even when {@code null}, so a removed tint clears.
     */
    private static void writeNative(@Nonnull NameplateRenderContext ctx, @Nonnull String text, @Nullable Color color)
    {
        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();

        Nameplate nameplate;
        if (commandBuffer != null)
        {
            nameplate = ctx.ensure()
                    ? commandBuffer.ensureAndGetComponent(ctx.ref(), Nameplate.getComponentType())
                    : ctx.store().getComponent(ctx.ref(), Nameplate.getComponentType());
        }
        else
        {
            nameplate = ctx.ensure()
                    ? ctx.store().ensureAndGetComponent(ctx.ref(), Nameplate.getComponentType())
                    : ctx.store().getComponent(ctx.ref(), Nameplate.getComponentType());
        }

        if (nameplate != null)
        {
            nameplate.setText(text);
            nameplate.setColor(color);
        }
    }
}
