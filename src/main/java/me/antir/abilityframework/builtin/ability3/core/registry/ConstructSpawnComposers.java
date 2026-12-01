package me.antir.abilityframework.builtin.ability3.core.registry;

import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Spawn-time behavior injection (design doc 4.6): content contributes ConstructBehavior
 * prototypes to constructs as they spawn, without the core spawn path knowing the rule
 * (e.g. ARCANE's homing-domain reward). Composers run once per SpawnConstruct execution,
 * after the declared + asset behavior set is merged and before any entity is created;
 * added prototypes are copy()'d per spawned construct like any other behavior.
 */
public final class ConstructSpawnComposers
{
    /** A single content rule consulted at construct spawn. */
    public interface Composer
    {
        void compose(Composition composition);
    }

    /** What the spawn is about to create; {@link #addBehavior} contributes to every construct of this spawn. */
    public static final class Composition
    {
        public final AbilityContext ctx;
        /** The construct asset being spawned, or null for an asset-less inline spawn. */
        public final ConstructProgram program;
        /** True when the spawn is a projectile construct (flight through the projectile system). */
        public final boolean projectile;
        private final ConstructBehavior[] declared;
        private List<ConstructBehavior> added;

        Composition(AbilityContext ctx, ConstructProgram program, ConstructBehavior[] declared)
        {
            this.ctx = ctx;
            this.program = program;
            this.projectile = program != null && program.behavior(ProjectileBehavior.class) != null;
            this.declared = declared;
        }

        /**
         * True when this type is already present — on the ASSET, in the action's declared set, or
         * added by an earlier composer. Asset behaviors count even though they attach later (in
         * BuilderSystem), so a composer never grants a second Homing to something that already homes.
         */
        public boolean hasBehavior(Class<? extends ConstructBehavior> type)
        {
            if (program != null && program.behavior(type) != null) return true;
            for (ConstructBehavior behavior : declared)
                if (type.isInstance(behavior)) return true;
            if (added != null)
            {
                for (ConstructBehavior behavior : added)
                    if (type.isInstance(behavior)) return true;
            }
            return false;
        }

        public void addBehavior(ConstructBehavior prototype)
        {
            if (added == null) added = new ArrayList<>(2);
            added.add(prototype);
        }
    }

    private static final CopyOnWriteArrayList<Composer> COMPOSERS = new CopyOnWriteArrayList<>();

    private ConstructSpawnComposers() {}

    public static void register(Composer composer) {
        COMPOSERS.addIfAbsent(composer);
    }

    public static void unregister(Composer composer) {
        COMPOSERS.remove(composer);
    }

    /**
     * Runs every composer; returns the PER-CAST behavior prototypes to instantiate on each construct
     * of this spawn — the declared input itself when nothing was added, so the common path allocates
     * nothing. The asset's own behaviors are not included: BuilderSystem attaches those.
     */
    public static ConstructBehavior[] compose(AbilityContext ctx, ConstructProgram program, ConstructBehavior[] declared)
    {
        if (COMPOSERS.isEmpty()) return declared;
        Composition composition = new Composition(ctx, program, declared);
        for (Composer composer : COMPOSERS) composer.compose(composition);
        if (composition.added == null) return declared;
        ConstructBehavior[] out = new ConstructBehavior[declared.length + composition.added.size()];
        System.arraycopy(declared, 0, out, 0, declared.length);
        for (int i = 0; i < composition.added.size(); i++) out[declared.length + i] = composition.added.get(i);
        return out;
    }
}
