package me.antir.abilityframework.builtin.ability.data.actions.summon;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.summon.SummonTames;
import me.antir.abilityframework.builtin.ability.data.summon.TameRecord;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Grants a tame record without the fight (e.g. from a starting summon's {@code OnLearned}), or
 * ends one.
 *
 * <pre>
 * "Leveling": { "OnLearned": [ { "GrantTame": {} } ] }
 * { "GrantTame": { "Ability": "Summon_Nue" } }
 * { "GrantTame": { "Type": "Stolen", "Target": "Target" } }
 * { "GrantTame": { "Forget": true } }
 * { "GrantTame": { "Lost": true } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Ability"} defaults to the running ability; {@code "Target"} to the caster.</li>
 * <li>{@code "Type"}: {@code Granted} (default), {@code Conquer}, {@code Subdue}, {@code Stolen}.</li>
 * <li>{@code "Forget"} drops the record (the next summon arrives wild); {@code "Lost"} marks the
 *     kind as gone for good ({@link TameRecord#lost}).</li>
 * </ul>
 */
public final class GrantTame implements IAction
{
    private final String abilityId;
    private final String type;
    private final boolean forget;
    private final boolean lost;
    private final Subject subject;

    public GrantTame(String abilityId, String type, boolean forget, boolean lost, Subject subject)
    {
        this.abilityId = abilityId;
        this.type = type;
        this.forget = forget;
        this.lost = lost;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.isScalar(body) ? null : Bson.asDoc(body);
        String ability = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Ability", null);

        String type = Bson.str(config, "Type", TameRecord.TYPE_GRANTED);
        if (!type.equals(TameRecord.TYPE_GRANTED) && !type.equals(TameRecord.TYPE_CONQUER)
            && !type.equals(TameRecord.TYPE_SUBDUE) && !type.equals(TameRecord.TYPE_STOLEN))
        {
            out.error("Type", "'" + type + "' is not a taming type — write Granted, Conquer, Subdue or Stolen");
            type = TameRecord.TYPE_GRANTED;
        }

        out.emit(new GrantTame(
            ability == null || ability.isEmpty() ? "" : ability,
            type,
            Bson.bool(config, "Forget", false),
            Bson.bool(config, "Lost", false),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;
        if (!(ctx.getStore() instanceof CommandBuffer<EntityStore> commandBuffer)) return;

        Ref<EntityStore> owner = this.subject.resolve(ctx);
        if (owner == null || !owner.isValid()) return;

        String id = this.abilityId.isEmpty() ? ctx.program().id() : this.abilityId;

        // Forget never creates a book.
        if (this.forget)
        {
            if (SummonTames.forget(commandBuffer, owner, id)) ctx.worked = true;
            return;
        }

        if (this.lost)
        {
            if (SummonTames.markLost(commandBuffer, owner, id)) ctx.worked = true;
            return;
        }
        if (SummonTames.markTamed(commandBuffer, owner, id, this.type, ctx.tick())) ctx.worked = true;
    }
}
