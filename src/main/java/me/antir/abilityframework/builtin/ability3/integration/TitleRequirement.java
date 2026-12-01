package me.antir.abilityframework.builtin.ability3.integration;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockContext;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;

/**
 * Met when the entity holds a given title (AntirTitles): {"Type": "Title", "Title": "special_grade"}.
 * Lives in the framework's integration package (which already compiles against AntirTitles) and is
 * registered only by {@link TitlesIntegration} after AntirTitles is confirmed on the classpath, so
 * its AntirTitles imports never load when the plugin is absent.
 */
public class TitleRequirement implements UnlockRequirement
{
    public static final BuilderCodec<TitleRequirement> CODEC = BuilderCodec.builder(TitleRequirement.class, TitleRequirement::new)
        .append(new KeyedCodec<>("Title", Codec.STRING, true), (r, v) -> r.titleId = v, r -> r.titleId).add()
        .build();

    private String titleId;

    @Override
    public void link(LinkContext ctx)
    {
        if (titleId == null || titleId.isEmpty()) ctx.error("Title requirement is missing its \"Title\"");
    }

    @Override
    public boolean isMet(UnlockContext ctx)
    {
        TitleComponent titles = ctx.reader().getComponent(ctx.entity, TitleComponent.getComponentType());
        return titles != null && titles.hasTitle(titleId);
    }

    @Override
    public String describe() {
        return titleId != null ? "Title: " + titleId.replace('_', ' ') : null;
    }
}
