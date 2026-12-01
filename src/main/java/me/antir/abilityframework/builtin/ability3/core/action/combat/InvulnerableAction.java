package me.antir.abilityframework.builtin.ability3.core.action.combat;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.Invulnerable;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Grants i-frames: the engine {@link Invulnerable} marker component for {@code Seconds},
 * then removes it — the action form of an entity effect's {@code "Invulnerable": true}
 * (the dodge's 0.25s window), so a dash ability can compose its protection inline instead
 * of shipping an effect asset. Overlapping grants EXTEND: each grant records the latest
 * expiry and only the final expiry actually strips the component (the native effect's
 * {@code OverlapBehavior: Extend}).
 *
 * <p>Entities that are already permanently invulnerable (component present with no
 * recorded expiry) are left untouched.
 *
 * <pre>{ "Type": "Invulnerable", "Seconds": 0.25 }</pre>
 */
public class InvulnerableAction implements Action
{
    /** ref index → expiry tick of the latest ability-granted window. */
    private static final ConcurrentHashMap<Integer, Long> EXPIRY = new ConcurrentHashMap<>();

    public static final BuilderCodec<InvulnerableAction> CODEC = BuilderCodec.builder(InvulnerableAction.class, InvulnerableAction::new)
        .append(new KeyedCodec<>("Seconds", ScaledFloat.CODEC), (a, v) -> a.seconds = v, a -> a.seconds)
        .documentation("How long the i-frames last (default 0.25 — the native dodge window). Scales per level.").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Caster, a -> a.target)
        .documentation("Who becomes invulnerable: Caster (default), Self, or Targets.").add()
        .build();

    private ScaledFloat seconds = ScaledFloat.of(0.25f);
    private Anchor target = Anchor.Caster;

    @Override
    public void link(LinkContext ctx)
    {
        seconds.resolve(ctx, "Seconds");
        seconds.validateRange(ctx, "Seconds", 0.05f, 60.0f);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target)
        {
            case Caster -> grant(ctx, ctx.caster);
            case Self -> grant(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                    grant(ctx, ctx.targets[i]);
            }
        }
    }

    private void grant(AbilityContext ctx, Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return;

        boolean present = ctx.store.getComponent(ref, Invulnerable.getComponentType()) != null;
        // Permanently invulnerable (component present that WE never scheduled) — hands off:
        // stripping it later would break a designer-set flag.
        if (present && !EXPIRY.containsKey(ref.getIndex())) return;

        if (!present) ctx.ensureComponent(ref, Invulnerable.getComponentType());

        int ticks = Math.max(1, ctx.secondsToTicks(ctx.scaled(seconds)));
        long expiry = ctx.tick() + ticks;
        EXPIRY.merge(ref.getIndex(), expiry, Math::max);

        AbilityScheduler scheduler = ctx.store.getResource(AbilityScheduler.getResourceType());
        scheduler.scheduleIn(ctx.tick(), ticks, (store, commandBuffer, tick) ->
        {
            if (!ref.isValid())
            {
                EXPIRY.remove(ref.getIndex());
                return;
            }
            Long latest = EXPIRY.get(ref.getIndex());
            // A newer grant extended the window — its own callback strips the component.
            if (latest != null && latest > tick) return;
            EXPIRY.remove(ref.getIndex());
            commandBuffer.tryRemoveComponent(ref, Invulnerable.getComponentType());
        });
    }
}
