package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;

/**
 * Applies (or lifts) a sourced LOCK on every gathered target (design doc
 * docs/domain-barrier-design.md §4): the no-combat rule. Everything is gated except abilities
 * tagged with one of {@code Unless}. The grant is keyed "domain:&lt;castId&gt;" by default so
 * overlapping domains never stomp each other; {@code Source} overrides for non-domain users
 * (Domain Amplification keys "amp:&lt;caster&gt;").
 *
 * <p>{@code Only} accepts the same {@code key=value} composites an asset's "Tags" block expands
 * to, so a domain can lock a whole family with {@code ["Family=Limitless"]}. {@code OnlyIds}
 * narrows to exact abilities instead — the same verb a theft lockout uses.
 */
public class SuppressAbilitiesAction implements Action
{
    public static final BuilderCodec<SuppressAbilitiesAction> CODEC = BuilderCodec.builder(SuppressAbilitiesAction.class, SuppressAbilitiesAction::new)
        .append(new KeyedCodec<>("Unless", new ArrayCodec<>(Codec.STRING, String[]::new)), (a, v) -> a.unless = v, a -> a.unless)
        .documentation("Ability tags exempt from the lock (e.g. [\"Support\"]).").add()
        .append(new KeyedCodec<>("Only", new ArrayCodec<>(Codec.STRING, String[]::new)), (a, v) -> a.only = v, a -> a.only)
        .documentation("Lock ONLY abilities carrying one of these tags — a bare value (\"Technique\") or a "
                + "key=value composite (\"Family=Limitless\"). Empty with no OnlyIds = lock everything.").add()
        .append(new KeyedCodec<>("OnlyIds", new ArrayCodec<>(Codec.STRING, String[]::new)), (a, v) -> a.onlyIds = v, a -> a.onlyIds)
        .documentation("Lock ONLY these exact ability ids; OR-ed with Only.").add()
        .append(new KeyedCodec<>("Remove", Codec.BOOLEAN), (a, v) -> a.remove = v, a -> a.remove).add()
        .append(new KeyedCodec<>("Source", Codec.STRING), (a, v) -> a.source = v, a -> a.source)
        .documentation("Grant key; default domain:<castId> of the running cast.").add()
        .build();

    private String[] unless = new String[0];
    private String[] only = new String[0];
    private String[] onlyIds = new String[0];
    private boolean remove;
    private String source = "";

    private transient Tags unlessTags;
    private transient Tags onlyTags;

    public SuppressAbilitiesAction() {}

    /** Programmatic form for compiled barrier policies. */
    public SuppressAbilitiesAction(String[] unless, boolean remove)
    {
        this.unless = unless;
        this.remove = remove;
    }

    @Override
    public void link(LinkContext ctx)
    {
        unlessTags = Tags.of(unless);
        onlyTags = Tags.of(only);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        String key = source == null || source.isEmpty() ? sourceFor(ctx.castId) : source;
        for (int i = 0; i < ctx.targetCount; i++)
        {
            if (remove) AbilityBooks.removeLock(ctx.commandBuffer, ctx.targets[i], key);
            else AbilityBooks.addLock(ctx.commandBuffer, ctx.targets[i], key, onlyTags, onlyIds, unlessTags);
        }
    }

    /** The grant key a domain cast uses — shared with the collapse-time strip. */
    public static String sourceFor(long castId) {
        return "domain:" + castId;
    }
}
