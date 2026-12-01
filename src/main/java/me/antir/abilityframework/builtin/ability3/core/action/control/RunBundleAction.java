package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.BsonDocumentCodec;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.bundle.Bundle;
import me.antir.abilityframework.builtin.ability3.data.bundle.BundleRegistry;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.bson.BsonDocument;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Inlines a reusable {@link Bundle} (loaded from {@code Abilities/Bundles/*.json}). {@code Set}
 * supplies per-reference param overrides, so several abilities share one effect definition while
 * tweaking specific values (damage, animation, selector, colour, …).
 *
 * <p>Resolved at LINK time: the bundle is expanded ({@code defaults} + {@code Set}, with {@code "$name"}
 * substitution and arithmetic folding) into a child {@link ActionList} that is linked and then compiled
 * as a nested block (like {@code If}'s branches) — so it joins the caller's flat instruction array with
 * no per-cast cost. A cycle guard breaks a bundle that (transitively) references itself.
 *
 * <pre>{ "Type": "RunBundle", "Bundle": "SwordStrike",
 *   "Set": { "mult": 1.4, "anim": "SwingLeft", "color": "#33ccff" } }</pre>
 */
public class RunBundleAction implements Action
{
    /** Visited-key chain on this thread; compilation is single-threaded per recompile. */
    private static final ThreadLocal<Set<String>> INLINING = ThreadLocal.withInitial(LinkedHashSet::new);
    private static final int MAX_INLINE_DEPTH = 32;

    public static final BuilderCodec<RunBundleAction> CODEC = BuilderCodec.builder(RunBundleAction.class, RunBundleAction::new)
        .append(new KeyedCodec<>("Bundle", Codec.STRING, true), (a, v) -> a.bundle = v != null ? v : "", a -> a.bundle)
        .documentation("Id of a bundle in Abilities/Bundles.")
        .add()
        .append(new KeyedCodec<>("Set", new BsonDocumentCodec()), (a, v) -> a.set = v, a -> a.set)
        .documentation("Param overrides applied over the bundle's defaults.")
        .add()
        .build();

    private String bundle = "";
    private BsonDocument set;
    private transient ActionList resolved = ActionList.EMPTY;

    @Override
    public void link(LinkContext ctx)
    {
        if (bundle == null || bundle.isEmpty())
        {
            ctx.error("RunBundle is missing its \"Bundle\"");
            return;
        }
        Bundle b = BundleRegistry.get(bundle);
        if (b == null)
        {
            ctx.error("RunBundle references unknown bundle '" + bundle + "'");
            return;
        }

        Set<String> active = INLINING.get();
        if (active.contains(bundle))
        {
            ctx.error("RunBundle cycle detected at '" + bundle + "' (chain: " + active + ")");
            return;
        }
        if (active.size() >= MAX_INLINE_DEPTH)
        {
            ctx.error("RunBundle nesting exceeded " + MAX_INLINE_DEPTH + " at '" + bundle + "'");
            return;
        }

        resolved = b.resolve(set);
        active.add(bundle);
        try {
            resolved.link(ctx, "Bundle:" + bundle);
        }
        finally {
            active.remove(bundle);
        }
    }

    @Override
    public void compileChildren(ProgramBuilder builder) {
        resolved.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx) {
        resolved.run(ctx);
    }
}
