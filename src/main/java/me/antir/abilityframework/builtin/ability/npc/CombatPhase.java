package me.antir.abilityframework.builtin.ability.npc;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;

import javax.annotation.Nullable;

/**
 * A boss's fight phase: a latch that only climbs. The role raises it ({@code SetCombatPhase}) off whatever
 * it likes, usually a health threshold, and the CAE and the role read it back ({@code CombatPhase}).
 *
 * <ul>
 * <li>Climbing only is the point: a fighter that heals (RCT, regen) does not fall back into an earlier
 *     phase, so a phase change is a one-way event the fight is built around.</li>
 * <li>Only an explicit reset lowers it, which a role does when the fight is over.</li>
 * <li>Not persisted: a phase belongs to one fight.</li>
 * </ul>
 */
public final class CombatPhase implements Component<EntityStore>
{
    public static final int FIRST = 1;

    public int phase = FIRST;

    public static ComponentType<EntityStore, CombatPhase> getComponentType() {
        return AbilityModule.get().getCombatPhaseComponentType();
    }

    /** The phase an entity is in; {@link #FIRST} when it has never been raised. */
    public static int of(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return FIRST;
        CombatPhase phase = access.getComponent(ref, getComponentType());
        return phase != null ? phase.phase : FIRST;
    }

    /** @return true when the phase changed */
    public boolean raise(int to)
    {
        if (to <= this.phase) return false;
        this.phase = to;
        return true;
    }

    @Override
    public Component<EntityStore> clone()
    {
        CombatPhase copy = new CombatPhase();
        copy.phase = this.phase;
        return copy;
    }
}
