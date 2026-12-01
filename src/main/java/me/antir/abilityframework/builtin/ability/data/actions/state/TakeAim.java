package me.antir.abilityframework.builtin.ability.data.actions.state;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.keys.Keys;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.function.IntConsumer;

/**
 * Remembers where the caster is looking, right now, for the rest of this cast.
 *
 * <pre>
 * "TakeAim"
 * { "TakeAim": { "Flat": true } }
 * { "TakeAim": { "Spot": { "Look": { "Range": 16, "Backoff": 0, "Clearance": 0 } } } }
 * </pre>
 *
 * For an ability whose act lands ticks after its press (a dodge waiting out a tap/hold settle), so
 * turning during the wait does not re-steer it. Everything else should read the look live.
 *
 * <ul>
 * <li>Writes cast-scoped {@code $AimX/Y/Z} (consumed by {@code ApplyVelocity}'s
 *     {@code "Aim": "Taken"}) plus {@code $AimLevel}, {@code $AimUp}, {@code $AimDown}, which a
 *     linear formula cannot derive (see {@link Keys#AIM_LEVEL}).</li>
 * <li>A later take overwrites; the cast ending clears. All-zero means no take, and readers fall back
 *     to the live look.</li>
 * <li>{@code Spot}: also resolve a {@link Placement} and remember the point as {@code $SpotX/Y/Z},
 *     so a staggered converging volley lands where the caster aimed at the press.</li>
 * <li>{@code Flat}: level the heading (drop pitch).</li>
 * <li>Nothing readable (no head, or straight up under {@code Flat}) writes nothing, keeping any
 *     earlier take.</li>
 * </ul>
 */
public final class TakeAim implements IAction
{
    private final boolean flat;

    /** Null when only the heading was asked for. */
    @Nullable
    private final Placement spot;

    public TakeAim(boolean flat, @Nullable Placement spot)
    {
        this.flat = flat;
        this.spot = spot;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        BsonValue spot = Bson.get(config, "Spot");
        out.emit(new TakeAim(Bson.bool(config, "Flat", false),
            spot == null || spot.isNull() ? null : Placement.compile(spot, out)));
    }

    @Override
    public void declare(IntConsumer out)
    {
        out.accept(Keys.AIM_X.id());
        out.accept(Keys.AIM_Y.id());
        out.accept(Keys.AIM_Z.id());
        out.accept(Keys.AIM_LEVEL.id());
        out.accept(Keys.AIM_UP.id());
        out.accept(Keys.AIM_DOWN.id());

        if (this.spot == null) return;
        out.accept(Keys.SPOT_X.id());
        out.accept(Keys.SPOT_Y.id());
        out.accept(Keys.SPOT_Z.id());
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        // Independent of the heading: either may resolve without the other.
        if (this.spot != null)
        {
            Vector3d at = this.spot.resolve(ctx);
            if (at != null)
            {
                ctx.set(Keys.SPOT_X, (float) at.x, null);
                ctx.set(Keys.SPOT_Y, (float) at.y, null);
                ctx.set(Keys.SPOT_Z, (float) at.z, null);
                ctx.worked = true;
            }
        }

        Vector3d look = Aim.direction(ctx);
        if (look == null) return;

        double level = Math.sqrt(look.x * look.x + look.z * look.z);
        if (this.flat)
        {
            if (level < 1.0e-6) return;
            look.set(look.x / level, 0.0, look.z / level);
            level = 1.0;
        }

        ctx.set(Keys.AIM_X, (float) look.x, null);
        ctx.set(Keys.AIM_Y, (float) look.y, null);
        ctx.set(Keys.AIM_Z, (float) look.z, null);
        // Unit look, so the horizontal length is cos(pitch).
        ctx.set(Keys.AIM_LEVEL, (float) level, null);
        // Sign split here: the value layer has no max().
        ctx.set(Keys.AIM_UP, (float) Math.max(0.0, look.y), null);
        ctx.set(Keys.AIM_DOWN, (float) Math.max(0.0, -look.y), null);
        ctx.worked = true;
    }
}
