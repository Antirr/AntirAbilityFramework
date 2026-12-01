package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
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
 * Moves a stat's current value (a heal, a drain). Unlike a {@code Resources} cost it never refuses
 * the cast and goes both ways.
 *
 * <pre>
 * { "ModifyStat": { "Stat": "Health", "Amount": 8 } }
 * { "ModifyStat": { "Stat": "CursedEnergy", "Amount": "-12 - 2 * Level", "Target": "Target" } }
 * { "ModifyStat": { "Stat": "Stamina", "Amount": "Stat.Max.Stamina", "Mode": "Set" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Amount"} is flat per run; how often it lands is decided by where it is authored (a
 *     pulse, an {@code OnProgress}), so a finer cadence means a larger total.</li>
 * <li>{@code "Mode"}: {@code Add} (default) or {@code Set}.</li>
 * </ul>
 */
public final class ModifyStat implements IAction
{
    private final int statIndex;
    private final Value amount;
    private final boolean set;
    private final Subject subject;

    public ModifyStat(int statIndex, Value amount, boolean set, Subject subject)
    {
        this.statIndex = statIndex;
        this.amount = amount;
        this.set = set;
        this.subject = subject;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String name = Bson.str(config, "Stat", "");
        if (name == null || name.isEmpty())
        {
            out.error("Stat", "a stat change names the stat it moves");
            return;
        }

        int index = EntityStatType.getAssetMap() == null ? Integer.MIN_VALUE : EntityStatsUtil.getStatIndex(name);
        if (index == Integer.MIN_VALUE)
        {
            out.error("Stat", "'" + name + "' is not an entity stat");
            return;
        }

        String mode = Bson.str(config, "Mode", "Add");
        boolean set = "Set".equalsIgnoreCase(mode);
        if (!set && !"Add".equalsIgnoreCase(mode))
        {
            out.error("Mode", "'" + mode + "' is not a mode; write \"Add\" or \"Set\"");
            return;
        }

        if (Bson.has(config, "PerSecond"))
        {
            out.error("PerSecond", "is gone — an amount is flat and how often it lands is decided by"
                + " where it is authored. Fold the rate into Amount if you want one");
            return;
        }

        out.emit(new ModifyStat(index,
            out.value(Bson.get(config, "Amount"), "ModifyStat.Amount", 0.0f),
            set,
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

        float value = this.amount.get(ctx);

        if (this.set)
        {
            stats.setStatValue(this.statIndex, value);
            ctx.worked = true;
            return;
        }
        // Skipped: every write costs a recompute and a network update. Also keeps a zero heal from
        // reporting work, which selector concurrency caps rely on.
        if (value == 0.0f) return;

        stats.addStatValue(this.statIndex, value);
        ctx.worked = true;
    }
}
