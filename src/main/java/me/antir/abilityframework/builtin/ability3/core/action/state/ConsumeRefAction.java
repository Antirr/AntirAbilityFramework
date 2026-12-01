package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.joml.Vector3d;
import org.joml.Vector4d;

/**
 * Reads a reference {@link CaptureRefAction} stashed under {@code Key} on the caster's {@link AbilityData}
 * and, on a hit, seeds it as the current target so the following actions act on it — the "use up what I
 * captured" verb. A plain component read, NOT a world search.
 *
 * <p>Hit → the reference is emitted as the target and, with {@code Consume:true} (default), the slot is
 * cleared so one capture affords one use. Miss → the inline {@code OnFail} actions run and the cast ABORTS
 * ({@code ctx.result}), so nothing after this runs.
 *
 * <pre>{ "Type": "ConsumeRef", "Key": "LastHit",
 *   "OnFail": [ { "Type": "Notify", "Text": "Nothing to chase - land a hit first." } ] }</pre>
 */
public class ConsumeRefAction implements Action
{
    public static final BuilderCodec<ConsumeRefAction> CODEC = BuilderCodec.builder(ConsumeRefAction.class, ConsumeRefAction::new)
        .append(new KeyedCodec<>("Key", Codec.STRING, true), (a, v) -> a.key = v, a -> a.key)
        .documentation("Slot key to read (matching a CaptureRef of the same Key).").add()
        .<Boolean>append(new KeyedCodec<>("Consume", Codec.BOOLEAN), (a, v) -> a.consume = v == null || v, a -> a.consume)
        .documentation("Clear the slot on a hit so it can't fire again until the next capture (default true).").add()
        .<Boolean>append(new KeyedCodec<>("Emit", Codec.BOOLEAN), (a, v) -> a.emit = v == null || v, a -> a.emit)
        .documentation("Seed the captured entity as the target for the following actions (default true); false = presence check only.").add()
        .<Boolean>append(new KeyedCodec<>("All", Codec.BOOLEAN), (a, v) -> a.all = v != null && v, a -> a.all)
        .documentation("Seed every reference in the slot (a captured group) instead of just the first (default false).").add()
        .append(new KeyedCodec<>("OnFail", ActionList.CODEC), (a, v) -> a.onFail = v, a -> a.onFail)
        .documentation("Actions run when nothing is captured; the cast then aborts so nothing after this runs.").add()
        .build();

    private String key = "";
    private transient int keyIndex;
    private boolean consume = true;
    private boolean emit = true;
    private boolean all = false;
    private ActionList onFail = ActionList.EMPTY;

    public ConsumeRefAction() {}

    /** Code-authoring: {@code new ConsumeRefAction("Grabbed").onFail(...)}. */
    public ConsumeRefAction(String key) { this.key = key != null ? key : ""; }

    public ConsumeRefAction emit(boolean emit) { this.emit = emit; return this; }
    public ConsumeRefAction consumeSlot(boolean consume) { this.consume = consume; return this; }
    public ConsumeRefAction all(boolean all) { this.all = all; return this; }
    public ConsumeRefAction onFail(Action... actions) { this.onFail = ActionList.of(actions); return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (key.isEmpty()) { ctx.error("ConsumeRef is missing its \"Key\""); return; }
        keyIndex = DataKeys.intern(key);
        onFail.link(ctx, "OnFail");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        onFail.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.self == null || !ctx.self.isValid()) { fail(ctx); return; }
        AbilityData store = ctx.commandBuffer.getComponent(ctx.self, AbilityData.getComponentType());
        long tick = ctx.tick();

        boolean any = false;
        if (store != null)
        {
            if (all)
            {
                boolean[] hit = { false };
                store.forEachRef(ctx.store, keyIndex, tick, entity -> { if (emit) emit(ctx, entity); hit[0] = true; });
                any = hit[0];
            }
            else
            {
                Ref<EntityStore> entity = store.firstRef(ctx.store, keyIndex, tick);
                if (entity != null)
                {
                    if (emit) emit(ctx, entity);
                    any = true;
                }
            }
            if (any && consume) store.clearRefs(keyIndex);
        }

        if (!any) fail(ctx);
    }

    private void fail(AbilityContext ctx)
    {
        onFail.run(ctx);
        ctx.fail(FailReason.MISSING_REF, "ConsumeRef");
    }

    private static void emit(AbilityContext ctx, Ref<EntityStore> entity)
    {
        TransformComponent t = ctx.store.getComponent(entity, TransformComponent.getComponentType());
        Vector3d p = t != null ? new Vector3d(t.getPosition()) : new Vector3d();
        ctx.addTarget(entity, new Vector4d(p.x, p.y, p.z, 0.0));
    }
}
