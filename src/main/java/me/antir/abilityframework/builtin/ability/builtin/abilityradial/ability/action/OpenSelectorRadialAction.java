package me.antir.abilityframework.builtin.ability.builtin.abilityradial.ability.action;

import me.antir.abilityframework.builtin.ability.builtin.abilityradial.data.SelectorRadial;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.Chooser;
import me.antir.abilityframework.builtin.ability.data.actions.selection.Selector;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Opens the toggle wheel for a {@link Selector}: which of its options the caster allows. Nothing
 * casts from it; options, labels and unlock gates come from the selector named by {@code Key}.
 *
 * <pre>
 * { "OpenSelectorRadial": "RctTasks" }
 * { "OpenSelectorRadial": { "Key": "RctTasks", "Title": "Reverse Technique",
 *                           "Labels": { "Wounds": "Mend Wounds" } } }
 * </pre>
 *
 * <p>The key is only checked for presence at compile: selectors publish as they compile, in no
 * guaranteed order, so an unknown key is reported when the wheel opens.
 */
public final class OpenSelectorRadialAction implements Chooser
{
    private final String key;
    private final String title;
    private final Map<String, String> labels;

    public OpenSelectorRadialAction(String key, String title, Map<String, String> labels)
    {
        this.key = key;
        this.title = title;
        this.labels = labels;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String key = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Key", "");
        if (key == null || key.isEmpty())
        {
            out.error("Key", "OpenSelectorRadial needs a \"Key\" — the Selector whose options it edits");
            return;
        }

        String title = Bson.str(config, "Title", "");
        out.emit(new OpenSelectorRadialAction(key, title != null ? title : "", labels(config)));
    }

    /** Authored {@code Labels} minus comments and blanks; also read by {@link OpenStateRadialAction}. */
    static Map<String, String> labels(@Nullable BsonDocument config)
    {
        BsonDocument authored = Bson.doc(config, "Labels");
        if (authored == null || authored.isEmpty()) return Map.of();

        Map<String, String> labels = new LinkedHashMap<>(authored.size());
        for (String name : authored.keySet())
        {
            if (Bson.isComment(name)) continue;
            String label = Bson.str(authored, name, "");
            if (label != null && !label.isEmpty()) labels.put(name, label);
        }
        return labels;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // A probe would pop a wheel on every HUD refresh.
        if (ctx.probing) return;
        if (!ctx.getCasterRef().isValid()) return;

        SelectorRadial.open(ctx.getCasterRef().getStore(), ctx.getCasterRef(), this.key, this.title, this.labels);
    }
}
