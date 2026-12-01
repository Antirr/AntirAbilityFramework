package me.antir.abilityframework.builtin.ability.data.item;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.server.core.Message;

import me.antir.abilityframework.builtin.ability.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability.data.registry.DefinitionsRegistry;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.itemExtension.data.IItemExtension;
import me.antir.abilityframework.builtin.itemExtension.data.ItemDescriptionBuilder;

import javax.annotation.Nonnull;

/**
 * An item that grants the abilities it names for as long as it is where {@code "Where"} says
 * ({@link Placement}). {@code Augments} changes existing abilities instead.
 *
 * <pre>"AAF_GrantAbility": {
 *     "Where": "Held",
 *     "Grants": [
 *         { "Ability": "Dragon_Bone_Release" },
 *         { "Ability": "Blade_Flash", "Level": 3 }
 *     ]
 * }</pre>
 *
 * <ul>
 * <li>Grants go through {@code AbilityApi.grant}, so the ability's {@code Unlock} gate is waived.</li>
 * <li>Names an id only; to declare an ability inline use {@link ItemAbilityExtension}.</li>
 * </ul>
 */
public final class AbilityGrantExtension implements IItemExtension
{
    public static final class Grant
    {
        public static final Grant[] EMPTY_ARRAY = new Grant[0];

        public static final BuilderCodec<Grant> CODEC = BuilderCodec.builder(Grant.class, Grant::new)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (g, v) -> g.ability = v != null ? v : "", g -> g.ability)
            .documentation("The ability's id: a file, another item's inline declaration, or one built in Java.").add()
            .append(new KeyedCodec<>("Level", Codec.INTEGER), (g, v) -> g.level = v != null ? v : 1, g -> g.level)
            .documentation("The level it is granted at; never below one.").add()
            .build();

        private String ability = "";
        private int level = 1;

        public Grant() {}

        public String ability() {
            return this.ability;
        }

        public int level() {
            return Math.max(1, this.level);
        }

        public boolean isResolved() {
            return !this.ability.isEmpty();
        }
    }

    public static final BuilderCodec<AbilityGrantExtension> CODEC =
        BuilderCodec.builder(AbilityGrantExtension.class, AbilityGrantExtension::new)
            .append(new KeyedCodec<>("Where", Placement.CODEC), (e, v) -> e.where = v != null ? v : Placement.DEFAULT, e -> e.where)
            .documentation("Where the item has to be: Held, Worn, Carried, Any (default), Use, or a named container.").add()
            .append(new KeyedCodec<>("Grants", new ArrayCodec<>(Grant.CODEC, Grant[]::new)),
                (e, v) -> e.grants = v != null ? v : Grant.EMPTY_ARRAY, e -> e.grants)
            .documentation("The abilities this item hands over while it is where it needs to be.").add()
            .build();

    public static final KeyedCodec<AbilityGrantExtension> KEYED_CODEC = new KeyedCodec<>("AAF_GrantAbility", CODEC);

    private Placement where = Placement.DEFAULT;
    private Grant[] grants = Grant.EMPTY_ARRAY;

    public AbilityGrantExtension() {}

    public Placement where() {
        return this.where;
    }

    public Grant[] grants() {
        return this.grants;
    }

    public boolean isEmpty() {
        return this.grants.length == 0;
    }

    public boolean appliesIn(String placeId, ItemPlaces.Kind kind) {
        return this.where.accepts(placeId, kind);
    }

    @Override
    public void describe(@Nonnull ItemDescriptionBuilder out)
    {
        for (Grant grant : this.grants)
        {
            if (!grant.isResolved()) continue;

            // Item text may be baked before abilities compile: fall back to the raw id.
            AbilityAsset definition = DefinitionsRegistry.ABILITIES.definitionOf(grant.ability());
            String declared = definition != null ? Bson.str(definition.getBody(), "DisplayName", "") : "";
            String name = declared != null && !declared.isEmpty() ? declared : grant.ability();
            String suffix = " (" + this.where.describe() + ")";
            out.add(ItemDescriptionBuilder.SECTION_ABILITIES, Message.raw(name + suffix).color("#7FD4FF"));
        }
    }
}
