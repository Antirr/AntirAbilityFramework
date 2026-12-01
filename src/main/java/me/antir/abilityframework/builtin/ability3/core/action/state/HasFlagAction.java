package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.DataScope;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Checks an {@link AbilityData} flag and fails the cast when its presence differs from expected — the
 * flag READER (paired with {@link FlagAction}, the writer). Not a "guard": a plain action that sets
 * {@code ctx.result = FAILED}. {@code {"Type": "HasFlag", "Flag": "BlueFist"}} passes while the flag is
 * present; {@code "Present": false} inverts it (the common "can't cast while X is active" gate).
 * {@code "Subject"} picks whose store to read (default {@code ctx.self}; {@code Targets} = the first
 * gathered target — cross-entity "does the victim carry X"). Uses {@link AbilityData#isActive} so a mode
 * authored either as a flag or as a value ≥ 1 matches.
 */
public class HasFlagAction implements Action
{
    public static final BuilderCodec<HasFlagAction> CODEC = BuilderCodec.builder(HasFlagAction.class, HasFlagAction::new)
        .append(new KeyedCodec<>("Flag", Codec.STRING, true), (a, v) -> a.flag = v, a -> a.flag).add()
        .append(new KeyedCodec<>("Present", Codec.BOOLEAN), (a, v) -> a.present = v == null || v, a -> a.present)
        .documentation("Whether the flag must be present (default true); false passes while it is absent.").add()
        .append(new KeyedCodec<>("Subject", DataScope.CODEC), (a, v) -> a.subject = v != null ? v : DataScope.Self, a -> a.subject).add()
        .build();

    private String flag = "";
    private transient int flagIndex;
    private boolean present = true;
    private DataScope subject = DataScope.Self;

    public HasFlagAction() {}

    /** Code-authoring: {@code new HasFlagAction("BlueAttuned")}, {@code new HasFlagAction("Domain").present(false)}. */
    public HasFlagAction(String flag) { this.flag = flag != null ? flag : ""; }

    public HasFlagAction present(boolean present) { this.present = present; return this; }
    public HasFlagAction subject(DataScope subject) { this.subject = subject; return this; }

    public String flag() {
        return flag;
    }

    /** The interned {@link DataKeys} index this reads; only meaningful after link. */
    public int flagIndex() {
        return flagIndex;
    }

    public boolean present() {
        return present;
    }

    public DataScope subject() {
        return subject;
    }

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (flag.isEmpty()) ctx.error("HasFlag is missing its \"Flag\"");
        else flagIndex = DataKeys.intern(flag);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Ref<EntityStore> ref = subject.resolveSubject(ctx);
        AbilityData store = ref != null && ref.isValid()
            ? ctx.commandBuffer.getComponent(ref, AbilityData.getComponentType()) : null;
        boolean has = store != null && store.isActive(flagIndex);
        if (has != present) ctx.fail(FailReason.FLAG, "HasFlag");
    }
}
