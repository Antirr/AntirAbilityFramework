package me.antir.abilityframework.builtin.ability.data.actions;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability.data.actions.resource.ICost;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * The structural class of every authored number, keyed by field name, so a modifier's tag query
 * ({@code all:["Damage"]}) reaches every number of that class whatever verb produced it.
 * {@link Fields} applies it without the verb participating.
 *
 * <ul>
 * <li>Keyed by field, not action: one verb can hold numbers of different classes (Explosion's Radius
 *     must not be tagged Damage).</li>
 * <li>{@link #undeclared()} is printed after load. A field that belongs to no class is declared
 *     {@link #NONE} so it stops being reported.</li>
 * </ul>
 */
public final class StructuralTags
{
    private StructuralTags() {
    }

    // ======================== THE VOCABULARY ========================
    /** Deals damage to an entity. Not block damage, which additionally carries {@link #BLOCK}. */
    public static final String DAMAGE = "Damage";
    /** Restores a stat rather than taking from it. */
    public static final String HEAL = "Heal";
    /** A span of time in seconds. */
    public static final String DURATION = "Duration";
    /** A distance in blocks: a radius, a range, a reach. */
    public static final String RANGE = "Range";
    /** A speed or a force, in blocks per second. */
    public static final String SPEED = "Speed";
    /** How many of something: projectiles, charges, stacks, targets. */
    public static final String COUNT = "Count";
    /** Applies to the world rather than to an entity. */
    public static final String BLOCK = "Block";
    /** A likelihood, nominally 0 to 1. */
    public static final String CHANCE = "Chance";

    /** Declared as belonging to no class. Distinguishes "decided" from "not yet looked at". */
    public static final String[] NONE = new String[0];

    private static final Map<String, String[]> TABLE = new Object2ObjectOpenHashMap<>();
    private static final TreeSet<String> SEEN = new TreeSet<>();

    static
    {
        // ---- damage ----
        field("DealDamage.Amount", DAMAGE);
        // The only reachable damage number on a channelled verb, which has no Amount of its own.
        field("DealDamage.Scale", DAMAGE);
        field("Explosion.Damage", DAMAGE);
        field("BreakBlock.Damage", DAMAGE, BLOCK);
        field("Explosion.BlockDamage", DAMAGE, BLOCK);

        // ---- prices ----
        // Costs also tag the resource they spend at their call sites; that is per-instruction.
        field("Cost.Stat.Amount", ICost.TAG_COST);
        field("Cost.Attribute.Amount", ICost.TAG_COST);
        field("Cooldown.Duration", ICost.TAG_COOLDOWN, DURATION);
        field("Cooldown.Pool", ICost.TAG_COOLDOWN, COUNT);
        field("Cooldown.Recover", ICost.TAG_COOLDOWN, DURATION);
        field("Cooldown.Between", ICost.TAG_COOLDOWN, DURATION);
        field("Cooldown.Interrupted", ICost.TAG_COOLDOWN);

        // ---- defence ----
        // Guard.Amount is a multiplier under one Mode and points under another, so a damage blanket
        // would push it in opposite directions. Mods target it by field path.
        field("Guard.StaminaPerHit", ICost.TAG_COST);
        field("Guard.Amount", NONE);
        field("Guard.Angle", NONE);

        field("Parry.Seconds", DURATION);
        field("Parry.Grace", DURATION);
        field("Parry.ExposeSeconds", DURATION);
        field("Parry.RiposteSeconds", DURATION);
        field("Parry.Angle", NONE);

        // Perilous.Seconds is how long the tell is readable, so a duration buff would help the
        // defender. Pierce is a fraction of a hit, not damage.
        field("Perilous.Seconds", NONE);
        field("Perilous.Pierce", NONE);

        // ---- reach ----
        field("Explosion.Radius", RANGE);

        // ---- motion ----
        field("Explosion.Knockback", SPEED);
        field("ApplyVelocity.Forward", SPEED);
        field("ApplyVelocity.Up", SPEED);
        field("ApplyVelocity.Right", SPEED);

        // Pull.Time is inverted strength (shorter is a harder drag), so it must not be a DURATION.
        field("Pull.Speed", SPEED);
        field("Pull.MinSpeed", SPEED);
        field("Pull.InnerSpeed", SPEED);
        field("Pull.InnerMinSpeed", SPEED);
        field("Pull.Inner", RANGE);
        field("Pull.StopRange", RANGE);
        field("Pull.Time", NONE);
        field("Pull.InnerTime", NONE);
        field("Pull.Delay", NONE);
        field("Pull.Arc", NONE);
        field("Pull.Up", NONE);
        field("Pull.MaxWidth", NONE);

        // ---- decided to belong to no class ----
        field("Explosion.NpcScale", NONE);
        field("Explosion.BlockFalloff", NONE);
        field("Explosion.Crumble", NONE);
    }

    /** Declares what a field's numbers structurally are. Later declarations replace earlier ones. */
    private static void field(String fieldName, String... tags) {
        TABLE.put(fieldName, tags);
    }

    // ======================== LOOKUP ========================
    /**
     * The structural tags for a field, or null when none. Records the name for {@link #undeclared()}.
     * Compile-time only.
     */
    @Nullable
    public static String[] of(String fieldName)
    {
        if (fieldName == null || fieldName.isEmpty()) return null;
        synchronized (SEEN)
        {
            SEEN.add(fieldName);
        }
        String[] tags = TABLE.get(fieldName);
        return tags == null || tags.length == 0 ? null : tags;
    }

    /** Every field the compiler has interned that carries no declaration, in name order. */
    public static List<String> undeclared()
    {
        List<String> missing = new ArrayList<>();
        synchronized (SEEN)
        {
            for (String field : SEEN)
            {
                if (!TABLE.containsKey(field)) missing.add(field);
            }
        }
        return Collections.unmodifiableList(missing);
    }

    /** Forgets which fields have been seen, so a reload reports against the new asset set. */
    public static void resetSeen()
    {
        synchronized (SEEN)
        {
            SEEN.clear();
        }
    }
}
