package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.action.motion.ReleaseGripAction;

/**
 * PROTOTYPE — lives on the GRABBER and names the single entity it is currently holding, plus which
 * side ({@code -1} left / {@code +1} right) it was grabbed on. This is the reference the throw and
 * release act on directly, so those moves never search for entities (the throw's only job is to
 * launch THIS entity) — fixing the bug where a radius query threw every nearby marked entity. The
 * random side drives both the hold offset and the launch side. Transient.
 */
public final class GrippedEntity implements Component<EntityStore>
{
    public Ref<EntityStore> entity;
    /** -1 = held/launched on the grabber's left, +1 = right. */
    public int side = 1;
    /**
     * false = normal grab (victim is Frozen and held in front of the grabber);
     * true = "grab-onto" cling (victim moves freely and drags the grabber along — the grabber is the
     * one repositioned each tick, and the victim is never Frozen). Read by the throw/release so they
     * don't try to launch/unfreeze a cling victim.
     */
    public boolean cling = false;
    /**
     * true once the throw has launched this entity — the reference is kept (so the follow can chase it) but
     * {@link ReleaseGripAction} must NOT unfreeze/clear it (the throw
     * driver owns it now). An explicit flag, set in place on this same component instance, because the throw
     * and the grip-channel teardown run in the SAME tick and a just-staged {@code ThrownMotion} add is not yet
     * visible via {@code getComponent} — reading it back to detect "mid-throw" was unreliable. Reset on grab.
     */
    public boolean thrown = false;
    /**
     * World tick after which a throw-follow is no longer allowed (the "within a few seconds of the throw"
     * window). Set at throw time; the follow query gates on {@code tick <= throwExpireTick} and consumes
     * {@link #thrown} on use, so you can follow a throw at most once and only while it's fresh. 0 = no window.
     */
    public long throwExpireTick = 0L;

    public GrippedEntity() {}

    public static ComponentType<EntityStore, GrippedEntity> getComponentType() {
        return AbilitiesModule.grippedEntityType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        GrippedEntity c = new GrippedEntity();
        c.entity = this.entity;
        c.side = this.side;
        c.cling = this.cling;
        c.thrown = this.thrown;
        c.throwExpireTick = this.throwExpireTick;
        return c;
    }
}
