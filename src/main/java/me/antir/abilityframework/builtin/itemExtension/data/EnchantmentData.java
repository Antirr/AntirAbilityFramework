package me.antir.abilityframework.builtin.itemExtension.data;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.server.core.Message;

import javax.annotation.Nonnull;

public class EnchantmentData implements IItemExtension
{
    public static final BuilderCodec<EnchantmentData> CODEC = BuilderCodec.builder(EnchantmentData.class, EnchantmentData::new)
            .append(new KeyedCodec<>("Type", Codec.STRING), (enchantment, value) -> enchantment.type = value != null ? value : "", enchantment -> enchantment.type).add()
            .append(new KeyedCodec<>("Level", Codec.INTEGER), (enchantment, value) -> enchantment.level = value != null ? value : 1, enchantment -> enchantment.level).add()
            .build();

    public static final KeyedCodec<EnchantmentData[]> KEYED_CODEC = new KeyedCodec<>(
            "Enchantments", new ArrayCodec<>(CODEC, EnchantmentData[]::new)
    );

    private String type = "";
    private int level = 1;

    @Nonnull
    public String getType() { return type; }

    public int getLevel() { return level; }

    @Nonnull
    @Override
    public Message transformName(@Nonnull Message name)
    {
        return Message.join(name, Message.raw(" " + type + level));
    }
}
