package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.modules.entitystats.modifier.Modifier;
import com.hypixel.hytale.server.core.modules.entitystats.modifier.StaticModifier;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.util.EntityStatsUtil;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Publishes a named, lasting modifier onto one of a stat's bounds ({@link ModifyStat} moves the
 * current value instead).
 *
 * <pre>
 * { "AddStatModifier": { "Stat": "RctOutput", "Amount": "20 * Level - 20" } }
 * { "AddStatModifier": { "Stat": "Health", "Key": "Stance", "Bound": "Min", "Mode": "Multiplicative", "Amount": 1.25 } }
 * { "AddStatModifier": { "Stat": "RctOutput", "Remove": true } }
 * </pre>
 *
 * <ul>
 * <li>Writes under one key replace rather than stack, so re-publishing on level-up is safe. The key
 *     defaults to {@code "#AbilityId"} so the removal cannot spell it differently.</li>
 * <li>Modifiers persist with the entity; whatever publishes one owns removing it.</li>
 * </ul>
 */
public final class AddStatModifier implements IAction
{
    private final int statIndex;
    private final String key;
    @Nullable
    private final Value amount;
    private final Modifier.ModifierTarget bound;
    private final StaticModifier.CalculationType mode;
    private final boolean remove;
    private final Subject subject;

    public AddStatModifier(int statIndex, String key, @Nullable Value amount, Modifier.ModifierTarget bound,
                           StaticModifier.CalculationType mode, boolean remove, Subject subject)
    {
        this.statIndex = statIndex;
        this.key = key;
        this.amount = amount;
        this.bound = bound;
        this.mode = mode;
        this.remove = remove;
        this.subject = subject;
    }

    /** The key an ability's stat (and ModifyAttribute's attribute) modifiers are filed under when none is authored. */
    public static String keyFor(String abilityId) {
        return "#" + abilityId;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String name = Bson.str(config, "Stat", "");
        if (name == null || name.isEmpty())
        {
            out.error("Stat", "a stat modifier names the stat it stands on");
            return;
        }

        int index = EntityStatType.getAssetMap() == null ? Integer.MIN_VALUE : EntityStatsUtil.getStatIndex(name);
        if (index == Integer.MIN_VALUE)
        {
            out.error("Stat", "'" + name + "' is not an entity stat");
            return;
        }

        boolean remove = Bson.bool(config, "Remove", false);
        if (!remove && !Bson.has(config, "Amount"))
        {
            out.error("Amount", "a published modifier needs an amount (or \"Remove\": true)");
            return;
        }

        String authoredKey = Bson.str(config, "Key", "");
        Modifier.ModifierTarget bound = "Min".equalsIgnoreCase(Bson.str(config, "Bound", "Max"))
            ? Modifier.ModifierTarget.MIN : Modifier.ModifierTarget.MAX;
        StaticModifier.CalculationType mode =
            "Multiplicative".equalsIgnoreCase(Bson.str(config, "Mode", "Additive"))
                ? StaticModifier.CalculationType.MULTIPLICATIVE : StaticModifier.CalculationType.ADDITIVE;

        out.emit(new AddStatModifier(index,
            authoredKey == null || authoredKey.isEmpty() ? keyFor(out.abilityId()) : authoredKey,
            remove ? null : out.value(Bson.get(config, "Amount"), "AddStatModifier.Amount", 0.0f),
            bound, mode, remove,
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        EntityStatMap stats = ctx.getComponent(target, EntityStatMap.getComponentType());
        if (stats == null) return;

        if (this.remove) stats.removeModifier(this.statIndex, this.key);
        else if (this.amount != null)
            stats.putModifier(this.statIndex, this.key, new StaticModifier(this.bound, this.mode, this.amount.get(ctx)));

        // The engine recomposes bounds lazily; without this the stat reads its old bound.
        stats.update();
    }
}
