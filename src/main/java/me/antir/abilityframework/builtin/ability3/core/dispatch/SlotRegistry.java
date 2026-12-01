package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.protocol.InteractionType;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import me.antir.abilityframework.builtin.ability3.component.ResolvedSlots;

import java.util.ArrayList;

/**
 * Slot-ordinal authority (moves-runners-dispatch design 6.2). An AUTHORED slot IS an
 * engine {@link InteractionType}, so its ordinal is simply {@code InteractionType.getValue()}
 * (Primary=0, Secondary=1, Ability1..3=2..4, Use=5, ...) — one numbering shared with the
 * input packet, no separate translation table. Every press source carries an ordinal;
 * the press path matches slots as int compares only, never a string.
 *
 * <p>Framework PSEUDO-slots — the slotless {@link #FOCUS} door (where requestCast/hold park
 * combo hints) and loadout-index keys — are not engine inputs, so they are interned just
 * ABOVE the enum's value range ({@code >= InteractionType.VALUES.length}). Placing them
 * immediately above (not far away) keeps the ordinal-indexed scratch in
 * {@link ResolvedSlots} compact.
 */
public final class SlotRegistry
{
    public static final int NONE = -1;

    /** Pseudo-slots live at or above here — just past the last engine InteractionType value. */
    private static final int PSEUDO_BASE = InteractionType.VALUES.length;

    private static final Object2IntOpenHashMap<String> PSEUDO_IDS = new Object2IntOpenHashMap<>();
    private static final ArrayList<String> PSEUDO_NAMES = new ArrayList<>();

    static
    {
        PSEUDO_IDS.defaultReturnValue(-1);
    }

    /** Slotless doors (requestCast / hold) park here so combo hints key somewhere stable. */
    public static final int FOCUS = internPseudo("Focus");
    public static final int PRIMARY = InteractionType.Primary.getValue();
    public static final int SECONDARY = InteractionType.Secondary.getValue();

    private SlotRegistry() {}

    /**
     * Ordinal for a slot NAME: an engine {@link InteractionType} name resolves to its
     * protocol value; every other name (Focus, {@code "Loadout3"}, a custom pseudo-slot)
     * is interned above the enum range. Decode/link time only — never on the press path.
     */
    public static int id(String name)
    {
        for (InteractionType type : InteractionType.VALUES)
            if (type.name().equals(name)) return type.getValue();
        return internPseudo(name);
    }

    private static synchronized int internPseudo(String name)
    {
        int existing = PSEUDO_IDS.getInt(name);
        if (existing >= 0) return existing;
        int ordinal = PSEUDO_BASE + PSEUDO_NAMES.size();
        PSEUDO_NAMES.add(name);
        PSEUDO_IDS.put(name, ordinal);
        return ordinal;
    }

    /** Human spelling of an ordinal (debug/feedback only). */
    public static synchronized String name(int ordinal)
    {
        if (ordinal < 0) return "<none>";
        if (ordinal < PSEUDO_BASE) return InteractionType.fromValue(ordinal).name();
        int pseudo = ordinal - PSEUDO_BASE;
        return pseudo < PSEUDO_NAMES.size() ? PSEUDO_NAMES.get(pseudo) : "<none>";
    }
}
