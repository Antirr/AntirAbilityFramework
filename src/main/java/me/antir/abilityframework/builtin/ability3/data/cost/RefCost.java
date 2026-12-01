package me.antir.abilityframework.builtin.ability3.data.cost;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Requires a live entity reference in an {@link AbilityData} ref slot on the caster (a captured
 * target, a spawned construct): {@code {"Type": "Ref", "Ref": "SpawnedOrb"}}. Affordability = at
 * least one still-live reference under the key; spending clears the whole slot (matching
 * {@code ConsumeRef}'s one-capture-one-use semantics).
 *
 * <p>The cost-pipeline sibling of the {@code ConsumeRef} ACTION: use ConsumeRef when the payload
 * should act on the referenced entity (it seeds it as the target); use this when the reference is
 * purely a requirement — it rides in a multi-cost {@code "Costs"} all-or-nothing gate and shows in
 * the HUD cost preview. Non-scalar — {@link #effectiveAmount} stays 0.
 */
public class RefCost implements IAbilityCost
{
    public static final BuilderCodec<RefCost> CODEC = BuilderCodec.builder(RefCost.class, RefCost::new)
        .append(new KeyedCodec<>("Ref", Codec.STRING, true), (c, v) -> c.ref = v, c -> c.ref)
        .documentation("Ref slot key to require (matching a CaptureRef/spawn stash of the same key).").add()
        .build();

    private String ref = "";
    private transient int keyIndex;

    public RefCost() {}

    public RefCost(String ref) {
        this.ref = ref != null ? ref : "";
    }

    /** The ref slot this cost consumes (UI needs the identity). */
    public String refName() {
        return ref;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (ref.isEmpty()) ctx.error("Ref cost is missing its \"Ref\"");
        else keyIndex = DataKeys.intern(ref);
    }

    @Override
    public boolean canAfford(AbilityContext ctx)
    {
        AbilityData store = ctx.commandBuffer.getComponent(ctx.caster, AbilityData.getComponentType());
        return store != null && store.firstRef(ctx.store, keyIndex, ctx.tick()) != null;
    }

    @Override
    public void spend(AbilityContext ctx)
    {
        AbilityData store = ctx.commandBuffer.getComponent(ctx.caster, AbilityData.getComponentType());
        if (store != null) store.clearRefs(keyIndex);
    }
}
