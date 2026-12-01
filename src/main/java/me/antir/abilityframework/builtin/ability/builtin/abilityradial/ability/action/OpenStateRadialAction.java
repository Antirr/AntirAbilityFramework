package me.antir.abilityframework.builtin.ability.builtin.abilityradial.ability.action;

import me.antir.abilityframework.builtin.ability.builtin.abilityradial.data.StateRadial;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.Chooser;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * Opens the casting ability's state wheel: one slice per state, a pick arms that state.
 *
 * <pre>
 * { "OpenStateRadial": "Cursed Reinforcement" }
 * { "OpenStateRadial": { "Title": "Cursed Reinforcement",
 *                        "Labels": { "AllOutOffence": "All-Out Offence" },
 *                        "ToggleOff": true, "Recast": false } }
 * </pre>
 *
 * <p>A pick runs the state's {@code OnExit}/{@code OnEnter} through the same funnel a keypress uses,
 * so it faces the same gates; {@code Recast} also casts the ability afterwards.
 */
public final class OpenStateRadialAction implements Chooser
{
    private final String title;
    private final Map<String, String> labels;
    private final boolean toggleOff;
    private final boolean recast;

    public OpenStateRadialAction(String title, Map<String, String> labels, boolean toggleOff, boolean recast)
    {
        this.title = title;
        this.labels = labels;
        this.toggleOff = toggleOff;
        this.recast = recast;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);

        String title = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Title", "");

        out.emit(new OpenStateRadialAction(title != null ? title : "", OpenSelectorRadialAction.labels(config),
            Bson.bool(config, "ToggleOff", true), Bson.bool(config, "Recast", true)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // A probe would pop a wheel on every HUD refresh.
        if (ctx.probing) return;
        if (!ctx.getCasterRef().isValid()) return;

        Program program = ctx.program();
        if (program == null) return;

        StateRadial.open(ctx.getCasterRef().getStore(), ctx.getCasterRef(), program.id(),
            this.title, this.labels, this.toggleOff, this.recast);
    }
}
