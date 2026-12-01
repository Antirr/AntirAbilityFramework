package me.antir.abilityframework.builtin.skillTree.data.effect;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;

import javax.annotation.Nullable;

/**
 * Puts a persistent {@link AttributeModifier} on the buyer, keyed by node and rank so the tree owns
 * exactly what it granted — a trait or title touching the same attribute is a separate key and is
 * untouched by a tree revoke.
 *
 * <p>{@code AdjustBase} instead moves the attribute's BASE value permanently, which is the shape a
 * "+2 Speed forever" node usually wants: it survives the death/respawn wipe on its own and shows up
 * as the player's own number rather than as a buff. Reversed on revoke by subtracting the same delta.
 *
 * <pre>{@code
 * { "Type": "AttributeModifier", "Attribute": "CurseEnergyControl", "Amount": 2 }
 * { "Type": "AttributeModifier", "Attribute": "Speed", "Amount": 0.15, "CalculationType": "Multiplicative" }
 * { "Type": "AttributeModifier", "Attribute": "Toughness", "Amount": 5, "AdjustBase": true }
 * }</pre>
 */
public class AttributeModifierEffect implements ISkillNodeEffect
{
    public static final BuilderCodec<AttributeModifierEffect> CODEC;

    private String attributeId = "";
    private double amount;
    private AttributeModifier.ModifierOp op = AttributeModifier.ModifierOp.ADDITIVE;
    private AttributeModifier.ModifierTarget target = AttributeModifier.ModifierTarget.VALUE;
    private boolean adjustBase;

    public AttributeModifierEffect() {}

    public String getAttributeId() {
        return attributeId;
    }

    public double getAmount() {
        return amount;
    }

    public boolean isAdjustBase() {
        return adjustBase;
    }

    /** How the amount composes — a UI previewing "current + amount" has to check this first. */
    public AttributeModifier.ModifierOp getOp() {
        return op;
    }

    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node) {
        apply(ref, store, commandBuffer, node, 1);
    }

    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                      ISkillNode node, int level)
    {
        if (attributeId.isEmpty() || amount == 0) return;

        if (adjustBase)
        {
            AttributeService.adjustBase(ref, commandBuffer, attributeId, amount);
            return;
        }

        // KEEP: the node stays bought across a death, and nothing re-applies a skill-tree grant on
        // respawn — a CLEAR modifier would silently evaporate the first time the player died.
        AttributeService.putModifier(ref, commandBuffer, attributeId, key(node, level),
                new AttributeModifier(amount, op, target, AttributeModifier.PersistenceType.KEEP));
    }

    @Override
    public void remove(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node) {
        remove(ref, store, commandBuffer, node, 1);
    }

    @Override
    public void remove(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                       ISkillNode node, int level)
    {
        if (attributeId.isEmpty() || amount == 0) return;

        if (adjustBase) AttributeService.adjustBase(ref, commandBuffer, attributeId, -amount);
        else AttributeService.removeModifier(ref, commandBuffer, attributeId, key(node, level));
    }

    @Nullable
    @Override
    public String describe()
    {
        if (attributeId.isEmpty()) return null;

        String sign = amount >= 0 ? "+" : "";
        String value = op == AttributeModifier.ModifierOp.MULTIPLICATIVE
                ? sign + Math.round(amount * 100) + "%"
                : sign + trim(amount);
        return value + " " + attributeId;
    }

    /**
     * Rank-scoped, so a levelable node's ranks stack instead of overwriting one another — each rank
     * is its own effect instance but they all see the same node.
     */
    private static String key(ISkillNode node, int level) {
        return "skilltree:" + node.getDisplayName() + ":" + level;
    }

    private static String trim(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    static
    {
        CODEC = BuilderCodec.builder(AttributeModifierEffect.class, AttributeModifierEffect::new)
                .append(new KeyedCodec<>("Attribute", Codec.STRING), (e, v) -> e.attributeId = v != null ? v : "", e -> e.attributeId)
                .documentation("Attribute type id, e.g. CurseEnergyControl / Speed / Toughness.").add()
                .append(new KeyedCodec<>("Amount", Codec.DOUBLE), (e, v) -> e.amount = v != null ? v : 0d, e -> e.amount)
                .documentation("Signed magnitude. For Multiplicative this is the fraction added (0.15 = +15%).").add()
                .append(new KeyedCodec<>("CalculationType", new EnumCodec<>(AttributeModifier.ModifierOp.class)),
                        (e, v) -> e.op = v != null ? v : AttributeModifier.ModifierOp.ADDITIVE, e -> e.op)
                .documentation("Additive (default), Multiplicative or Override. Ignored when AdjustBase is set.").add()
                .append(new KeyedCodec<>("Target", new EnumCodec<>(AttributeModifier.ModifierTarget.class)),
                        (e, v) -> e.target = v != null ? v : AttributeModifier.ModifierTarget.VALUE, e -> e.target)
                .documentation("Value (default) or Base — which side of the attribute the modifier lands on. Ignored when AdjustBase is set.").add()
                .append(new KeyedCodec<>("AdjustBase", Codec.BOOLEAN), (e, v) -> e.adjustBase = v != null && v, e -> e.adjustBase)
                .documentation("Move the BASE value by Amount instead of installing a keyed modifier.").add()
                .build();
    }
}
