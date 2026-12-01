package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.clamp.RangeBound;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Changes a progression attribute in the Attributes sub-plugin's store: base writes and keyed
 * modifiers are one verb with different {@code Mode}s.
 *
 * <pre>
 * { "ModifyAttribute": { "Attribute": "OutputPower", "Amount": 12 } }
 * { "ModifyAttribute": { "Attribute": "OutputPower", "Amount": 400, "Mode": "Set" } }
 * { "ModifyAttribute": { "Attribute": "MeleeDamage", "Mode": "Mult", "Amount": 0.4, "Key": "blue_fists" } }
 * { "ModifyAttribute": { "Attribute": "Output", "Mode": "Override", "Amount": 120, "Key": "domain" } }
 * { "ModifyAttribute": { "Attribute": "MeleeDamage", "Key": "blue_fists", "Remove": true } }
 * { "ModifyAttribute": { "Attribute": "OutputPower", "Mode": "Capacity", "Amount": 250 } }
 * </pre>
 *
 * {@code "Mode"}:
 * <ul>
 * <li>{@code Add} (default) / {@code Set}: move or replace the base. Permanent.</li>
 * <li>{@code Mult} / {@code AddMod}: keyed modifier over the base; {@code Mult} is
 *     {@code (1 + amount)}, so {@code 0.4} is +40%.</li>
 * <li>{@code Override}: keyed value override, the only path above the bound's max.</li>
 * <li>{@code Capacity}: replaces the {@link RangeBound} max, keeping the min.</li>
 * </ul>
 * Keyed modes use {@code "Key"} (default {@code "#AbilityId"}); {@code "Remove": true} lifts the keyed
 * modifier and is a load error on base modes.
 */
public final class ModifyAttribute implements IAction
{
    private enum Mode { ADD, SET, MULT, ADD_MOD, OVERRIDE, CAPACITY }

    private final int typeIndex;
    private final Mode mode;
    private final String key;
    @Nullable
    private final Value amount;
    private final boolean remove;
    private final Subject subject;

    private ModifyAttribute(int typeIndex, Mode mode, String key, @Nullable Value amount, boolean remove, Subject subject)
    {
        this.typeIndex = typeIndex;
        this.mode = mode;
        this.key = key;
        this.amount = amount;
        this.remove = remove;
        this.subject = subject;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String name = Bson.str(config, "Attribute", "");
        if (name == null || name.isEmpty())
        {
            out.error("Attribute", "an attribute change names the attribute it moves");
            return;
        }

        // The store is absent when the Attributes sub-plugin is disabled; its asset map would throw.
        if (EntityAttributeType.getAssetStore() == null)
        {
            out.error("Attribute", "the Attributes sub-plugin is not loaded, so '" + name + "' cannot be modified");
            return;
        }
        int index = EntityAttributeType.getIndex(name);
        if (index < 0)
        {
            out.error("Attribute", "'" + name + "' is not an attribute");
            return;
        }

        String spelling = Bson.str(config, "Mode", "Add");
        Mode mode = switch (spelling == null ? "" : spelling.toUpperCase(java.util.Locale.ROOT))
        {
            case "ADD" -> Mode.ADD;
            case "SET" -> Mode.SET;
            case "MULT" -> Mode.MULT;
            case "ADDMOD" -> Mode.ADD_MOD;
            case "OVERRIDE" -> Mode.OVERRIDE;
            case "CAPACITY" -> Mode.CAPACITY;
            default -> null;
        };
        if (mode == null)
        {
            out.error("Mode", "'" + spelling + "' is not a mode; write \"Add\", \"Set\", \"Mult\", "
                + "\"AddMod\", \"Override\" or \"Capacity\"");
            return;
        }

        boolean keyed = mode == Mode.MULT || mode == Mode.ADD_MOD || mode == Mode.OVERRIDE;
        boolean remove = Bson.bool(config, "Remove", false);
        if (remove && !keyed)
        {
            out.error("Remove", "only lifts a keyed modifier — \"" + spelling + "\" writes the base, "
                + "which has nothing to lift");
            return;
        }
        if (!remove && !Bson.has(config, "Amount"))
        {
            out.error("Amount", "an attribute change needs an amount"
                + (keyed ? " (or \"Remove\": true)" : ""));
            return;
        }

        String authoredKey = Bson.str(config, "Key", "");
        out.emit(new ModifyAttribute(index, mode,
            authoredKey == null || authoredKey.isEmpty() ? AddStatModifier.keyFor(out.abilityId()) : authoredKey,
            remove ? null : out.value(Bson.get(config, "Amount"), "ModifyAttribute.Amount", 0.0f),
            remove,
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null || !target.isValid()) return;

        if (this.remove)
        {
            AttributeService.removeModifier(target, ctx.getStore(), this.typeIndex, this.key);
            return;
        }
        if (this.amount == null) return;

        double value = this.amount.get(ctx);
        switch (this.mode)
        {
            case ADD -> AttributeService.adjustBase(target, ctx.getStore(), this.typeIndex, value);
            case SET -> AttributeService.setBase(target, ctx.getStore(), this.typeIndex, value);
            case MULT -> AttributeService.putMultiplicativeModifier(target, ctx.getStore(), this.typeIndex, this.key, value);
            case ADD_MOD -> AttributeService.putAdditiveModifier(target, ctx.getStore(), this.typeIndex, this.key, value);
            case OVERRIDE -> AttributeService.putOverrideModifier(target, ctx.getStore(), this.typeIndex, this.key, value);
            case CAPACITY ->
            {
                RangeBound bound = AttributeService.getBound(target, ctx.getStore(), this.typeIndex, RangeBound.class);
                AttributeService.setBound(target, ctx.getStore(), this.typeIndex,
                    new RangeBound(bound != null ? bound.getMin() : 0.0, value));
            }
        }
    }
}
