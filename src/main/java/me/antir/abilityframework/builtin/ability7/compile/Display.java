package me.antir.abilityframework.builtin.ability7.compile;

import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import org.bson.BsonDocument;

import javax.annotation.Nullable;

/**
 * What a menu or HUD shows for a part of an ability (a move, a mode, a toggle), kept apart from what it does:
 * <pre>
 * "Display": { "Name": "server.ability7.abilities.X.moves.Cast.name", "Description": "...", "Icon": "Icons/...png" }
 * </pre>
 * {@code Name} and {@code Description} are a {@code server.} key or plain text; every field is optional.
 * Abilities, modifiers and entities are assets and keep the item shape instead ({@code TranslationProperties} + {@code Icon}).
 */
public record Display(@Nullable String name, @Nullable String description, @Nullable String icon)
{
    public static final Display NONE = new Display(null, null, null);

    /** The part's {@code Display} block, or {@link #NONE}. */
    static Display read(Doc d, Linker linker)
    {
        BsonDocument doc = d.doc("Display");
        if (doc == null) return NONE;
        linker.push("Display");
        Doc r = new Doc(doc, linker);
        Display out = new Display(r.str("Name"), r.str("Description"), r.str("Icon"));
        r.finish();
        linker.pop();
        return out;
    }

    /** The name, or {@code fallback} when none is authored. */
    public String nameOr(String fallback) {
        return name != null && !name.isBlank() ? name : fallback;
    }

    /** This with {@code Icon} taken from the native effect at {@code effect} when none is authored. */
    Display iconFromEffect(int effect)
    {
        if (icon != null || effect < 0) return this;
        EntityEffect asset = EntityEffect.getAssetMap().getAsset(effect);
        String fromEffect = asset != null ? asset.getStatusEffectIcon() : null;
        return fromEffect != null ? new Display(name, description, fromEffect) : this;
    }
}
