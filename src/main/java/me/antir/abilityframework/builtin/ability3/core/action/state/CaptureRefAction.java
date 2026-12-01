package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

import java.util.UUID;

/**
 * Captures a reference to an entity onto the caster's {@link AbilityData} under a named key — the
 * "remember who I hit / what I summoned" primitive. A later move reads it back with {@link ConsumeRefAction}
 * and acts on it DIRECTLY, with no world scan.
 *
 * <p>{@code Ref} picks WHAT to capture ({@code Targets} default — the gathered victim; {@code Caster};
 * {@code Self}); the reference is stored on {@code ctx.self} (the caster on a plain cast). {@code Append:false}
 * (default) makes the slot a single reference (replaced each capture); {@code Append:true} grows it into a
 * group. {@code DurationSeconds} lapses the entry (0 = until consumed / the entity dies).
 *
 * <pre>{ "Type": "CaptureRef", "Key": "LastHit", "Ref": "Targets", "DurationSeconds": 8 }</pre>
 */
public class CaptureRefAction implements Action
{
    public static final BuilderCodec<CaptureRefAction> CODEC = BuilderCodec.builder(CaptureRefAction.class, CaptureRefAction::new)
        .append(new KeyedCodec<>("Key", Codec.STRING, true), (a, v) -> a.key = v, a -> a.key)
        .documentation("Slot key to store the reference under (read back by a ConsumeRef of the same Key).").add()
        .append(new KeyedCodec<>("Ref", Anchor.CODEC), (a, v) -> a.ref = v != null ? v : Anchor.Targets, a -> a.ref)
        .documentation("What to capture: Targets (default, the gathered victim), Caster, or Self.").add()
        .append(new KeyedCodec<>("DurationSeconds", ScaledFloat.CODEC), (a, v) -> a.durationSeconds = v, a -> a.durationSeconds)
        .documentation("How long the reference stays valid; 0 = until consumed or the entity dies.").add()
        .<Boolean>append(new KeyedCodec<>("Append", Codec.BOOLEAN), (a, v) -> a.append = v != null && v, a -> a.append)
        .documentation("Add to the slot as a group member instead of replacing it (default false).").add()
        .build();

    private String key = "";
    private transient int keyIndex;
    private Anchor ref = Anchor.Targets;
    private ScaledFloat durationSeconds = ScaledFloat.of(0.0f);
    private boolean append;

    public CaptureRefAction() {}

    /** Code-authoring: {@code new CaptureRefAction("Grabbed").ref(Anchor.Targets)}. */
    public CaptureRefAction(String key) { this.key = key != null ? key : ""; }

    public CaptureRefAction ref(Anchor ref) { this.ref = ref; return this; }
    public CaptureRefAction durationSeconds(float seconds) { this.durationSeconds = ScaledFloat.of(seconds); return this; }
    public CaptureRefAction append(boolean append) { this.append = append; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (key.isEmpty()) { ctx.error("CaptureRef is missing its \"Key\""); return; }
        keyIndex = DataKeys.intern(key);
        durationSeconds.resolve(ctx, "DurationSeconds");
        durationSeconds.validateRange(ctx, "DurationSeconds", 0.0f, Float.MAX_VALUE);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.self == null || !ctx.self.isValid()) return;

        float duration = ctx.scaled(durationSeconds);
        long expiry = duration > 0.0f ? ctx.tick() + ctx.secondsToTicks(duration) : 0L;

        AbilityData store = ctx.ensureComponent(ctx.self, AbilityData.getComponentType());
        switch (ref)
        {
            case Caster -> store(store, ctx, ctx.caster, expiry, true);
            case Self -> store(store, ctx, ctx.self, expiry, true);
            case Targets ->
            {
                boolean replace = !append;
                for (int i = 0; i < ctx.targetCount; i++)
                    if (store(store, ctx, ctx.targets[i], expiry, replace)) replace = false;
            }
        }
    }

    /** @return true if the entity was stored (had a UUID). */
    private boolean store(AbilityData store, AbilityContext ctx, Ref<EntityStore> entity, long expiry, boolean replace)
    {
        if (entity == null || !entity.isValid()) return false;
        UUIDComponent id = ctx.commandBuffer.getComponent(entity, UUIDComponent.getComponentType());
        if (id == null) return false;
        UUID uuid = id.getUuid();
        if (replace) store.setRef(keyIndex, uuid, expiry);
        else store.addRef(keyIndex, uuid, expiry);
        return true;
    }
}
