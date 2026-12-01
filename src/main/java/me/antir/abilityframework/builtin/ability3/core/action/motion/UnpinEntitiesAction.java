package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Releases {@code Pin} captives — the Entity-tool session end, on demand. Each subject is either a
 * pinned entity (released directly) or a HOLDER whose {@link AbilityData} ref group under
 * {@code Key} lists its captives (every member released, the roster cleared). Subjects are the
 * gathered targets, or {@code ctx.self} when none are gathered — so a construct list can
 * {@code Unpin} its own cargo, and a caster move reaches its constructs through a gather:
 * <pre>{"Type": "ForEachTarget", "Query": {"Type": "Sphere", "Radius": 48.0,
 *  "Filter": {"OwnedByCaster": true, "Group": "pull_proto"}},
 *  "Actions": [{"Type": "Unpin"}]}</pre>
 *
 * <p>Release restores immediately (unfreeze + Movement animation cleared unless the pin kept
 * animations), and the marker lingers un-pinned for {@code ImmunitySeconds} as a re-capture
 * immunity window — otherwise a holder hovering over the released entity would re-grab it the
 * very next pulse.
 */
public class UnpinEntitiesAction implements Action
{
    public static final BuilderCodec<UnpinEntitiesAction> CODEC = BuilderCodec.builder(UnpinEntitiesAction.class, UnpinEntitiesAction::new)
        .append(new KeyedCodec<>("Key", Codec.STRING), (a, v) -> a.key = v != null ? v : "Pinned", a -> a.key)
        .documentation("Holder-side AbilityData ref group naming the held entities (must match the Pin's Key).").add()
        .append(new KeyedCodec<>("ImmunitySeconds", ScaledFloat.CODEC), (a, v) -> a.immunitySeconds = v, a -> a.immunitySeconds)
        .documentation("How long a released entity cannot be re-captured by any Pin (default 1.5s).").add()
        .build();

    private String key = "Pinned";
    private transient int keyIndex;
    private ScaledFloat immunitySeconds = ScaledFloat.of(1.5f);

    @Override
    public void link(LinkContext ctx)
    {
        keyIndex = DataKeys.intern(key);
        immunitySeconds.resolve(ctx, "ImmunitySeconds");
        immunitySeconds.validateRange(ctx, "ImmunitySeconds", 0.0f, 60.0f);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.store == null) return;
        int immunityTicks = ctx.secondsToTicks(ctx.scaled(immunitySeconds));

        if (ctx.targetCount == 0)
        {
            unpinSubject(ctx, ctx.self, immunityTicks);
            return;
        }
        for (int i = 0; i < ctx.targetCount; i++)
            unpinSubject(ctx, ctx.targets[i], immunityTicks);
    }

    /** A subject is a captive (released directly) or a holder (its whole roster released). */
    private void unpinSubject(AbilityContext ctx, Ref<EntityStore> subject, int immunityTicks)
    {
        if (subject == null || !subject.isValid()) return;

        PullHold hold = ctx.store.getComponent(subject, PullHold.getComponentType());
        if (hold != null && hold.pinned)
        {
            release(ctx, subject, hold, immunityTicks);
            return;
        }

        AbilityData data = ctx.store.getComponent(subject, AbilityData.getComponentType());
        if (data == null) return;
        data.forEachRef(ctx.store, keyIndex, ctx.tick(), captive ->
        {
            PullHold captiveHold = ctx.store.getComponent(captive, PullHold.getComponentType());
            if (captiveHold != null && captiveHold.pinned) release(ctx, captive, captiveHold, immunityTicks);
        });
        data.clearRefs(keyIndex);
    }

    private static void release(AbilityContext ctx, Ref<EntityStore> captive, PullHold hold, int immunityTicks)
    {
        PinOps.release(ctx, captive, hold, Math.max(1, immunityTicks));
    }
}
