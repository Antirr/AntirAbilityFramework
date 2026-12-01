package me.antir.abilityframework.builtin.titles.nameplate;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.server.core.entity.nameplate.Nameplate;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.List;

/**
 * The default renderer: writes the nameplate to the engine's native {@link Nameplate} component.
 *
 * <p>The engine plate is one string plus one optional RGB colour for the whole plate
 * ({@code Nameplate.setColor}), broadcast identically to every viewer. So the text goes in as
 * {@link NameplateText#plain()} and the colour is reduced to one by
 * {@link NameplateService#plateColor}: the first section, in contributor order, that carries a
 * colour tints the plate. For players the engine also copies that colour onto their entry in the
 * map's player list.
 *
 * <p>The colour is always written, {@code null} included, so a plate whose coloured section went
 * away (grade removed, title unequipped) falls back to the client default instead of keeping a
 * stale tint.
 */
public final class NativeNameplateRenderer implements NameplateRenderer
{
    @Nonnull @Override public String id() { return "native"; }

    @Override
    public void render(@Nonnull NameplateRenderContext ctx, @Nonnull NameplateText text)
    {
        write(ctx, text, text.dominantColor());
    }

    @Override
    public void render(@Nonnull NameplateRenderContext ctx, @Nonnull NameplateText text,
                       @Nonnull List<NameplateText> lines)
    {
        // Chosen from the unflattened lines: on the flattened text the longest section would win,
        // so a long title could out-tint the grade that leads the plate.
        write(ctx, text, NameplateService.plateColor(lines));
    }

    private static void write(@Nonnull NameplateRenderContext ctx, @Nonnull NameplateText text, String color)
    {
        Nameplate nameplate = resolve(ctx);
        if (nameplate == null) return;

        nameplate.setText(text.plain());
        nameplate.setColor(NameplateColors.toProtocol(color));
    }

    /**
     * Resolves the entity's {@link Nameplate}, honouring {@code ensure} and routing a structural
     * add through the command buffer when one is present (a system may not add components to the
     * store directly).
     */
    private static Nameplate resolve(@Nonnull NameplateRenderContext ctx)
    {
        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();

        if (commandBuffer != null)
        {
            return ctx.ensure()
                    ? commandBuffer.ensureAndGetComponent(ctx.ref(), Nameplate.getComponentType())
                    : ctx.store().getComponent(ctx.ref(), Nameplate.getComponentType());
        }

        return ctx.ensure()
                ? ctx.store().ensureAndGetComponent(ctx.ref(), Nameplate.getComponentType())
                : ctx.store().getComponent(ctx.ref(), Nameplate.getComponentType());
    }
}
