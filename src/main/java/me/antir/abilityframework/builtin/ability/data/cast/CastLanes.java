package me.antir.abilityframework.builtin.ability.data.cast;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;

import javax.annotation.Nullable;

/**
 * Parallel parked-cast slots. A cast parks in the lane its program declares ({@code "Lane"}, file
 * level) and displaces only what is parked in that same lane, so a reflexive dash does not end a chant.
 *
 * <ul>
 * <li>A lane is not a priority, category or cooldown group; gates are identical in every lane.</li>
 * <li>Lanes are fixed in code: each is a component type registered at plugin init, before
 *     assets load. Adding one is a registration in {@code AbilityModule} plus an entry in
 *     {@link #NAMES}; everything else loops {@link #COUNT}.</li>
 * </ul>
 *
 * <pre>
 * // Ability/Abilities/Air_Dash.json
 * { "Lane": "Mobility", "Execute": [ … ] }
 * </pre>
 */
public final class CastLanes
{
    public static final int MAIN = 0;

    /** Dashes, dodges and rolls: moves orthogonal to whatever else runs. Keep it that narrow. */
    public static final int MOBILITY = 1;

    public static final int COUNT = 2;

    private static final String[] NAMES = { "Main", "Mobility" };

    /** Listed in the error for a bad {@code "Lane"}. */
    public static final String[] ACCEPTED = NAMES.clone();

    private CastLanes() {}

    /** Absent or empty is {@link #MAIN}; unknown is {@code -1}. */
    public static int of(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return MAIN;

        for (int lane = 0; lane < NAMES.length; lane++)
        {
            if (NAMES[lane].equalsIgnoreCase(name)) return lane;
        }
        return -1;
    }

    public static String name(int lane) {
        return lane >= 0 && lane < NAMES.length ? NAMES[lane] : "lane " + lane;
    }

    public static boolean exists(int lane) {
        return lane >= 0 && lane < COUNT;
    }

    /**
     * The same {@link AbilityCast} class registered once per lane; component types compare by index,
     * so the lanes are fully separate components.
     */
    public static ComponentType<EntityStore, AbilityCast> castType(int lane) {
        return AbilityModule.get().getCastComponentType(lane);
    }

    /** Read off the program (a cast never changes program). A programless husk reads as {@link #MAIN}. */
    public static int laneOf(@Nullable AbilityCast cast) {
        return cast == null || cast.program == null ? MAIN : cast.program.lane();
    }

    /** Query: a cast is parked in any lane. Used by the tick loop and {@code CastGateSystems.RulesGate}. */
    @SuppressWarnings("unchecked")
    public static Query<EntityStore> parkedAnyLane()
    {
        Query<EntityStore> query = anyLane;
        if (query != null) return query;

        Query<EntityStore>[] lanes = new Query[COUNT];
        for (int lane = 0; lane < COUNT; lane++)
        {
            lanes[lane] = Archetype.of(castType(lane));
        }
        return anyLane = Query.or(lanes);
    }

    /** Lazy: component types do not exist until the module registers them. */
    @Nullable
    private static volatile Query<EntityStore> anyLane;
}
