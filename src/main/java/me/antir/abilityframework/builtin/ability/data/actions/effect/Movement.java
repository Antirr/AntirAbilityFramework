package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.MovementOverrides;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.movement.MovementProfile;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Publishes (or, as {@code ResetMovement}, lifts) a named {@code MovementSettings} override row.
 *
 * <pre>
 * { "Movement": 0.35 }
 * { "Movement": { "Speed": 0.35, "Sprint": 0, "For": 2 } }
 * { "Movement": { "Source": "Stance", "Fly": 2, "Climb": 3, "Jump": 1.4 } }
 * { "Movement": { "Add": { "JumpForce": 4 }, "Target": "Target" } }
 * { "ResetMovement": "Stance" }
 * </pre>
 *
 * <ul>
 * <li>Field and group names ({@code Speed}, {@code Walk}, {@code Run}, {@code Sprint},
 *     {@code Crouch}, {@code Ground}, {@code Air}, {@code Fly}, {@code Climb}, {@code Jump},
 *     {@code Swim}) are defined by {@link me.antir.abilityframework.data.movement.MovementFields}.</li>
 * <li>{@code "Source"}: the row name (default: the ability id). Same name replaces, never stacks.</li>
 * <li>{@code "For"}: seconds; without it the row stands until lifted. Interruptible casts should set
 *     one as a backstop even when {@code Finally} lifts it.</li>
 * <li>Players only; NPCs are left alone.</li>
 * </ul>
 */
public final class Movement implements IAction
{
    private final Subject subject;
    @Nullable
    private final MovementProfile profile;
    /** Set instead of {@link #profile} by {@code ResetMovement}. */
    @Nullable
    private final String lift;

    private Movement(Subject subject, @Nullable MovementProfile profile, @Nullable String lift)
    {
        this.subject = subject;
        this.profile = profile;
        this.lift = lift;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        MovementProfile profile = MovementProfile.compile(body, out, MovementProfile.sourceFor(out.abilityId()));
        if (profile == null) return;

        BsonDocument config = Bson.asDoc(body);
        out.emit(new Movement(Subject.of(config, "Target", out, Subject.Caster), profile, null));
    }

    public static void compileClear(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String source = Bson.isScalar(body)
            ? Bson.asString(body)
            : Bson.str(config, "Source", MovementProfile.sourceFor(out.abilityId()));

        out.emit(new Movement(Subject.of(config, "Target", out, Subject.Caster), null, source));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        if (this.lift != null) MovementOverrides.clear(ctx.getStore(), target, ctx.tick(), this.lift);
        else if (this.profile != null) this.profile.apply(ctx, target);
    }
}
