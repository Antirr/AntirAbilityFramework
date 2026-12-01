package me.antir.abilityframework.builtin.ability.data.item;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.server.core.Message;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityMod;
import me.antir.abilityframework.builtin.ability.data.registry.ModRegistry;
import me.antir.abilityframework.builtin.itemExtension.data.IItemExtension;
import me.antir.abilityframework.builtin.itemExtension.data.ItemDescriptionBuilder;
import org.bson.BsonDocument;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * An item that grants ability mods for as long as it is held or worn. Changes abilities the bearer
 * already has; {@link AbilityGrantExtension} hands over new ones.
 *
 * <pre>"Extensions": { "Augments": {
 *     "Where": "Any",
 *     "Grants": [
 *         { "Mod": "Empowered_Strikes", "Stacks": 2 },
 *         { "Mod": "Keen_Edge", "Define": {
 *               "DisplayName": "Keen Edge",
 *               "Targets": { "All": [ "Melee" ] },
 *               "Patch": { "Params": { "DamageBonus": 4 } } } }
 *     ]
 * } }</pre>
 *
 * <ul>
 * <li>{@code "Where"}: {@code Held}, {@code Worn} (including containers registered via
 *     {@link WornItems}) or {@code Any} (default).</li>
 * <li>{@code "Mod"}: an {@code Ability/Mods} id. {@code "Define"} writes the mod body inline instead,
 *     registered at load under {@code Mod} or a derived id ({@link ItemAugments}).</li>
 * <li>{@code Define} belongs to the item type; on a stack override it is refused, since registering a
 *     mod recompiles every ability.</li>
 * </ul>
 */
public final class AbilityAugmentExtension implements IItemExtension
{
    /** Where the item has to be for its augments to hold. */
    public enum Carry
    {
        /** In hand: the active hotbar slot, or the tool slot while a tool is out. */
        HELD,
        /** In an equipment slot: the engine's armour, plus any container a host registered. */
        WORN,
        /** Either. The default. */
        ANY;

        public static final EnumCodec<Carry> CODEC = new EnumCodec<>(Carry.class);

        /** {@code held} false means worn. */
        public boolean accepts(boolean held) {
            return this == ANY || (held ? this == HELD : this == WORN);
        }
    }

    /** One mod the item holds. Stacks from all sources add, capped by the mod's {@code Stacking.Max}. */
    public static final class Grant
    {
        public static final Grant[] EMPTY_ARRAY = new Grant[0];

        public static final BuilderCodec<Grant> CODEC = BuilderCodec.builder(Grant.class, Grant::new)
            .append(new KeyedCodec<>("Mod", Codec.STRING), (g, v) -> g.mod = v != null ? v : "", g -> g.mod)
            .documentation("The ability mod's id — an Ability/Mods file, or the id the Define body registers under.").add()
            .append(new KeyedCodec<>("Define", Codec.BSON_DOCUMENT), (g, v) -> g.define = v, g -> g.define)
            .documentation("The mod's whole body written inline instead of shipped as a file (Targets/Priority/Stacking/Patch). Item-type only.").add()
            .append(new KeyedCodec<>("Stacks", Codec.INTEGER), (g, v) -> g.stacks = v != null ? v : 1, g -> g.stacks)
            .documentation("How many stacks this item is worth; the mod file's Stacking.Max caps the sum across every source.").add()
            .build();

        private String mod = "";
        @Nullable
        private BsonDocument define;
        private int stacks = 1;

        /**
         * The id {@link #define}'s body was registered under by {@link ItemAugments}. Null for a file
         * grant, and for an inline grant on a stack override (never registered, never granted).
         */
        @Nullable
        private transient String registeredId;

        public Grant() {}

        /** Empty for an inline grant relying on a derived id. */
        public String mod() {
            return this.mod;
        }

        @Nullable
        public BsonDocument define() {
            return this.define;
        }

        /**
         * The inline body's {@code DisplayName}, or empty. Tooltip fallback: item text is baked before
         * the mod may have compiled into {@link ModRegistry}.
         */
        public String defineName()
        {
            String authored = this.define != null ? Bson.str(this.define, "DisplayName", "") : "";
            return authored != null ? authored : "";
        }

        public int stacks() {
            return Math.max(1, this.stacks);
        }

        public String modId() {
            return this.registeredId != null ? this.registeredId : this.mod;
        }

        void setRegisteredId(String id) {
            this.registeredId = id;
        }

        /** False for an inline body nobody registered. */
        public boolean isResolved() {
            return !modId().isEmpty() && (this.define == null || this.registeredId != null);
        }
    }

    public static final BuilderCodec<AbilityAugmentExtension> CODEC =
        BuilderCodec.builder(AbilityAugmentExtension.class, AbilityAugmentExtension::new)
            .append(new KeyedCodec<>("Where", Carry.CODEC), (e, v) -> e.where = v != null ? v : Carry.ANY, e -> e.where)
            .documentation("Held, Worn or Any (default) — where the item has to be for its augments to hold.").add()
            .append(new KeyedCodec<>("Grants", new ArrayCodec<>(Grant.CODEC, Grant[]::new)),
                (e, v) -> e.grants = v != null ? v : Grant.EMPTY_ARRAY, e -> e.grants)
            .documentation("The ability mods this item holds while it is where it needs to be.").add()
            .build();

    public static final KeyedCodec<AbilityAugmentExtension> KEYED_CODEC = new KeyedCodec<>("Augments", CODEC);

    private Carry where = Carry.ANY;
    private Grant[] grants = Grant.EMPTY_ARRAY;

    public AbilityAugmentExtension() {}

    public Carry where() {
        return this.where;
    }

    public Grant[] grants() {
        return this.grants;
    }

    public boolean isEmpty() {
        return this.grants.length == 0;
    }

    /** {@code held} false means worn. */
    public boolean appliesWhen(boolean held) {
        return this.where.accepts(held);
    }

    @Override
    public void describe(@Nonnull ItemDescriptionBuilder out)
    {
        for (Grant grant : this.grants)
        {
            if (!grant.isResolved()) continue;

            String suffix = this.where == Carry.HELD ? " (held)" : this.where == Carry.WORN ? " (worn)" : "";
            // An Ability7 modifier: its translated name.
            var a7 = me.antir.abilityframework.builtin.ability7.asset.A7ModifierAsset.getAssetMap() != null
                ? me.antir.abilityframework.builtin.ability7.asset.A7ModifierAsset.getAssetMap().getAsset(grant.modId()) : null;
            if (a7 != null && !a7.isUnknown())
            {
                out.add(ItemDescriptionBuilder.SECTION_ABILITIES,
                    Message.translation(a7.nameKey()).insert(Message.raw(suffix)).color("#7FD4FF"));
                continue;
            }
            // Compiled name, else the inline body's name, else the raw id.
            AbilityMod mod = ModRegistry.of(grant.modId());
            String name = mod != null ? mod.displayName(grant.stacks())
                : !grant.defineName().isEmpty() ? grant.defineName() : grant.modId();
            out.add(ItemDescriptionBuilder.SECTION_ABILITIES, Message.raw(name + suffix).color("#7FD4FF"));
        }
    }
}
