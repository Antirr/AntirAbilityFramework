package me.antir.abilityframework.builtin.attributes.network;

import io.netty.buffer.ByteBuf;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier.ModifierOp;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier.ModifierTarget;

import javax.annotation.Nonnull;

/**
 * Wire-format representation of an {@link AttributeModifier}.
 *
 * <p>Fixed 10 bytes: {@code op(1) + target(1) + amount(8LE)}.
 *
 * <p>Op values: ADDITIVE=0, MULTIPLICATIVE=1, OVERRIDE=2.<br>
 * Target values: BASE=0, VALUE=1.
 */
public class AttributeModifierPacket
{
    public static final int SIZE = 10;

    public ModifierOp op;
    public ModifierTarget target;
    public double amount;

    public AttributeModifierPacket() {}

    public AttributeModifierPacket(@Nonnull ModifierOp op, @Nonnull ModifierTarget target, double amount)
    {
        this.op = op;
        this.target = target;
        this.amount = amount;
    }

    public void serialize(@Nonnull ByteBuf buf)
    {
        buf.writeByte(op.ordinal());
        buf.writeByte(target.ordinal());
        buf.writeDoubleLE(amount);
    }

    @Nonnull
    public static AttributeModifierPacket deserialize(@Nonnull ByteBuf buf, int offset)
    {
        AttributeModifierPacket p = new AttributeModifierPacket();
        int opOrd = buf.getByte(offset) & 0xFF;
        int targetOrd = buf.getByte(offset + 1) & 0xFF;
        p.op = opOrd < ModifierOp.values().length ? ModifierOp.values()[opOrd] : ModifierOp.ADDITIVE;
        p.target = targetOrd < ModifierTarget.values().length ? ModifierTarget.values()[targetOrd] : ModifierTarget.VALUE;
        p.amount = buf.getDoubleLE(offset + 2);
        return p;
    }
}
