package me.antir.abilityframework.builtin.ability3.data.damage;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.data.combat.DamageModifiers;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Builds {@link Damage} events for ability hits: an {@link AbilitySource} identifying the caster
 * and ability, the {@link DamageModifiers} accumulator pre-attached so pipeline systems can
 * contribute without a presence check, and a content-plugin decorator seam for stamping
 * game-specific metadata (damage natures, resource snapshots, ...).
 *
 * <p>Decorators run on every ability-built damage event, in registration order, before the event
 * is dispatched. Register once during plugin setup; unregister on shutdown.
 */
public final class AbilityDamage
{
    /** Content-plugin hook to stamp metadata on every ability damage event before dispatch. */
    public interface Decorator
    {
        void decorate(Damage damage, AbilityContext ctx, Ref<EntityStore> target);
    }

    private static final List<Decorator> DECORATORS = new CopyOnWriteArrayList<>();

    private AbilityDamage()
    {
    }

    public static void addDecorator(Decorator decorator)
    {
        DECORATORS.add(decorator);
    }

    public static void removeDecorator(Decorator decorator)
    {
        DECORATORS.remove(decorator);
    }

    /**
     * Builds (but does not dispatch) an ability damage event against {@code target}. The caller
     * dispatches via {@code ctx.commands.invoke(target, damage)} after attaching any
     * action-specific metadata (hit location, trigger flag).
     */
    public static Damage build(AbilityContext ctx, Ref<EntityStore> target, int causeIndex, float amount)
    {
        Damage damage = new Damage(
            new AbilitySource(ctx.caster, responsibleFor(ctx), ctx.program.id, ctx.level), causeIndex, amount);
        damage.getMetaObject(DamageModifiers.KEY);
        for (Decorator decorator : DECORATORS) {
            decorator.decorate(damage, ctx, target);
        }
        return damage;
    }

    /**
     * Who answers for a hit, which is not always what swung it.
     *
     * <p>A construct has a model and a hitbox and no stats, so it cannot stand as an attacker
     * anywhere the world asks for one: an NPC that files it as a hostile dies on the next combat
     * evaluation, and everything softer misses too — a kill credited to an orb, a death message
     * naming a dome. {@link Construct#owner} relinks through the saved UUID, so this holds up for a
     * construct restored from disk and for an owner who has relogged.
     *
     * @return the owner, or the caster when there is no construct between them and when a
     *         construct's owner can no longer be found — a hit must always name somebody
     */
    private static Ref<EntityStore> responsibleFor(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid()) return ctx.caster;

        Construct construct = ctx.store.getComponent(ctx.caster, Construct.getComponentType());
        if (construct == null) return ctx.caster;

        Ref<EntityStore> owner = construct.owner(ctx.store);
        return owner != null && owner.isValid() ? owner : ctx.caster;
    }
}
