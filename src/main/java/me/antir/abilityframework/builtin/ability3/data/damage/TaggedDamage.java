package me.antir.abilityframework.builtin.ability3.data.damage;

import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;

public class TaggedDamage
{
    public static final MetaKey<TaggedDamage> META_KEY = Damage.META_REGISTRY.registerMetaObject();

    private Int2FloatMap damageMap;

    public Int2FloatMap getDamageMap() {
        return damageMap;
    }

    public float getDamageByTag(int tagIndex) {
        return damageMap.get(tagIndex);
    }
}
