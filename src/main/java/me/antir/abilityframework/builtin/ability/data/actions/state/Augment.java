package me.antir.abilityframework.builtin.ability.data.actions.state;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityModsComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.mod.ModGrant;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Changes what somebody's abilities are, on the caster or on whoever this ability just hit.
 *
 * <pre>
 * // A stance that grafts a follow-up onto every melee ability while it holds.
 * { "Augment": { "Source": "Blood_Frenzy", "Mod": "Frenzied_Strikes" } }
 *
 * // A shrine's blessing, for thirty seconds, surviving a relog with what is left of it.
 * { "Augment": { "Source": "Blessing", "Mod": "Empowered_Strikes", "Duration": 30 } }
 *
 * // A curse the victim carries.
 * { "Augment": { "Source": "Rot", "Mod": "Sluggish_Casts", "Duration": 12, "Target": "Target" } }
 *
 * // A stacking curse: every hit adds one more, up to whatever the mod file's Stacking.Max allows.
 * { "Augment": { "Source": "Rot", "Mod": "Sluggish_Casts", "Duration": 12, "Add": true, "Target": "Target" } }
 *
 * // And lifting one.
 * { "Unaugment": "Blood_Frenzy" }
 * </pre>
 *
 * <ul>
 * <li>{@code Source}: the holder; re-granting the same source replaces its row (safe in a pulse).</li>
 * <li>{@code Mod}: the mod file's id.</li>
 * <li>{@code Duration}: seconds; absent or 0 holds until removed.</li>
 * <li>{@code Stacks}: a value; capped by the mod file's {@code Stacking.Max}.</li>
 * <li>{@code Add}: add to what the source holds (stacking debuff) instead of replacing.</li>
 * <li>{@code Target}: {@code Caster} (default) or {@code Target}.</li>
 * </ul>
 *
 * The structural counterpart of {@code Modifier}: changes the instructions, compiled once per distinct
 * mod combination and shared. Standing facts (talents, race, sockets) grant through {@code ModGrant}
 * by their owner, not through an ability file.
 */
public final class Augment implements IAction
{
    private final String source;
    @Nullable
    private final String modId;
    @Nullable
    private final Value duration;
    @Nullable
    private final Value stacks;
    private final boolean adds;
    private final Subject subject;

    public Augment(String source, @Nullable String modId, @Nullable Value duration,
                   @Nullable Value stacks, boolean adds, Subject subject)
    {
        this.source = source;
        this.modId = modId;
        this.duration = duration;
        this.stacks = stacks;
        this.adds = adds;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String source = Bson.str(config, "Source", "");
        if (source == null || source.isEmpty())
        {
            out.error("Source", "an augment names who is holding it, so something can lift it again");
            return;
        }

        String modId = Bson.str(config, "Mod", "");
        if (modId == null || modId.isEmpty())
        {
            out.error("Mod", "'" + source + "' names no mod, so it would change nothing");
            return;
        }

        Value duration = Bson.has(config, "Duration")
            ? out.value(Bson.get(config, "Duration"), "Augment.Duration", 0.0f) : null;

        Value stacks = Bson.has(config, "Stacks")
            ? out.value(Bson.get(config, "Stacks"), "Augment.Stacks", 1.0f) : null;

        out.emit(new Augment(source, modId, duration, stacks, Bson.bool(config, "Add", false),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    /** {@code { "Unaugment": "Blood_Frenzy" }} or the object form with a {@code Target}. */
    public static void compileClear(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String source = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Source", "");
        if (source == null || source.isEmpty())
        {
            out.error("Unaugment", "names the source to lift, as the augment that placed it spelled it");
            return;
        }
        out.emit(new Augment(source, null, null, null, false,
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null || !target.isValid()) return;

        if (this.modId == null)
        {
            AbilityApi.revokeMods(ctx.getStore(), target, this.source);
            return;
        }

        int count = this.stacks != null ? Math.max(1, Math.round(this.stacks.get(ctx))) : 1;
        if (this.adds)
        {
            // Read live, so an expired row counts as nothing.
            AbilityModsComponent held = ctx.getComponent(target, AbilityModsComponent.getComponentType());
            if (held != null) count += held.stacksFrom(this.source);
        }

        ModGrant.of(this.source, this.modId)
            .stacks(count)
            .seconds(this.duration != null ? this.duration.get(ctx) : 0.0f)
            .grant(ctx.getStore(), target, ctx.tick(), ctx.tps());
    }
}
