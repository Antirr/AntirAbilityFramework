package me.antir.abilityframework.builtin.ability.data.unlock;

import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;

/**
 * Names of the events an unlock gate can be woken by ({@code "Ability:Pull_Orb"},
 * {@code "Title:special_grade"}), interned to ints. Requirements name them at compile; whatever makes
 * them true raises them, without either side knowing the other.
 *
 * <p>Never cleared on reload: providers cache ids at setup. Append-only; ids are never persisted.
 */
public final class Signals
{
    private static final Names NAMES = new Names("unlock signal", 1 << 16);

    private Signals() {}

    /** The canonical {@code Kind:Key} spelling, shared by requirement and raiser. */
    public static String of(String kind, String key) {
        return kind + ':' + key;
    }

    /** Raised when an entity learns an ability, unlearns it, or its level moves. */
    public static String ability(String abilityId) {
        return of("Ability", abilityId);
    }

    /** Raised when a registered data key's value changes on an entity. */
    public static String data(String keyName) {
        return of("Data", keyName);
    }

    /** Interns a signal name, minting an id on first sight. Compile and setup only. */
    public static int intern(String name) {
        return NAMES.intern(name);
    }

    /** The id for a name already interned, or {@link Names#UNKNOWN}. Mints nothing. */
    public static int indexOf(@Nullable String name) {
        return NAMES.indexOf(name);
    }

    @Nullable
    public static String name(int signalId) {
        return NAMES.name(signalId);
    }

    public static int count() {
        return NAMES.size();
    }
}
