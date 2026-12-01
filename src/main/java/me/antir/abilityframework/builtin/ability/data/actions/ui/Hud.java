package me.antir.abilityframework.builtin.ability.data.actions.ui;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.Huds;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Puts a readout on a player's screen, or takes one off.
 *
 * <pre>
 * { "Hud": "ChargeBar" }
 * { "Hud": { "Id": "ChargeBar", "Target": "Target" } }
 * { "HideHud": "ChargeBar" }
 * "Leveling": { "OnLearned": [ { "Hud": "TechniquePanel" } ],
 *               "OnRevoked": [ { "HideHud": "TechniquePanel" } ] }
 * </pre>
 *
 * <ul>
 * <li>The id is resolved at compile against {@link Huds} (registered through
 *     {@code AbilityModule.registerHud}); unknown ids are load errors.</li>
 * <li>A HUD lives for the session and is not saved. A readout whose condition is "owns the ability"
 *     also needs a join-time sweep; both paths are idempotent.</li>
 * <li>{@code HideHud} (or {@code "Remove": true}) lowers it.</li>
 * <li>Non-players are silently skipped. Never reports work.</li>
 * </ul>
 */
public final class Hud implements IAction
{
    @Nullable
    private final Huds.HudFactory factory;

    /** The id the engine keys the HUD by. */
    private final String id;

    private final boolean remove;
    private final Subject subject;

    public Hud(@Nullable Huds.HudFactory factory, String id, boolean remove, Subject subject)
    {
        this.factory = factory;
        this.id = id;
        this.remove = remove;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out) {
        compile(body, out, false);
    }

    public static void compileHide(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out) {
        compile(body, out, true);
    }

    private static void compile(@Nullable BsonValue body, AbilityCompile out, boolean hiding)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Id", "");
        if (id == null || id.isEmpty())
        {
            out.error("Id", "names the HUD; nameable are " + String.join(", ", Huds.names()));
            return;
        }

        Huds.HudFactory factory = Huds.factory(id);
        if (factory == null)
        {
            out.error("Id", "'" + id + "' is not a nameable HUD; nameable are "
                + String.join(", ", Huds.names()));
            return;
        }

        out.emit(new Hud(factory, id, hiding || Bson.bool(config, "Remove", false),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        // Not ctx.commandBuffer(): a level hook reached from a command runs on a bare Store, and
        // this only reads one component and sends a packet.
        PlayerRef playerRef = ctx.getComponent(target, PlayerRef.getComponentType());
        if (playerRef == null) return;

        Player player = playerRef.getComponent(Player.getComponentType());
        if (player == null) return;

        // Never reports work: a selector option should not offer itself for a readout.
        if (this.remove) Huds.hide(player, playerRef, this.id);
        else Huds.ensure(player, playerRef, this.id, this.factory);
    }
}
