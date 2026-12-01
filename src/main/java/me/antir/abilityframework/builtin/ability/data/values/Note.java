package me.antir.abilityframework.builtin.ability.data.values;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;

import javax.annotation.Nullable;

/**
 * An authored string field that is either a literal or a {@code $Name} reference to a note the cast
 * wrote (the string counterpart of {@link Value}).
 *
 * <pre>
 * { "GiveItem": "Weapon_Sword_Iron" }          a literal
 * { "GiveItem": "$Construct.Item" }            whatever the cast wrote under that name
 * </pre>
 *
 * <ul>
 * <li>Notes live on {@link AbilityContext} for one execution and are never persisted. Only
 *     {@code Task} carries listed notes into its completion.</li>
 * <li>An unset note reads as {@code ""} (not its own name), so the reading verb should refuse.</li>
 * </ul>
 */
public final class Note
{
    public static final Note EMPTY = new Note("", null);

    /** Empty for a reference. */
    private final String literal;

    /** Without its {@code $}. Null for a literal. */
    @Nullable
    private final String name;

    private Note(String literal, @Nullable String name)
    {
        this.literal = literal;
        this.name = name;
    }

    /** A leading {@code $} makes it a reference; anything else is the literal text. */
    public static Note of(@Nullable String authored)
    {
        if (authored == null || authored.isEmpty()) return EMPTY;
        if (authored.charAt(0) != '$' || authored.length() == 1) return new Note(authored, null);
        return new Note("", authored.substring(1));
    }

    public boolean isReference() {
        return this.name != null;
    }

    /** For diagnostics only. */
    public String authored() {
        return this.name != null ? '$' + this.name : this.literal;
    }

    public boolean isEmpty() {
        return this.name == null && this.literal.isEmpty();
    }

    /** Empty when a reference names a note nothing has written. */
    public String get(AbilityContext ctx)
    {
        if (this.name == null) return this.literal;
        String resolved = ctx.note(this.name);
        return resolved != null ? resolved : "";
    }
}
