package me.antir.abilityframework.builtin.ability.data.actions.state;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityDefinition;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Changes which stance an ability is in.
 *
 * <pre>
 * { "State": "Mobility" }
 * { "State": "Next" }
 * { "State": { "Set": "Lapse", "Ability": "Pull_Orb" } }
 * </pre>
 *
 * The stance decides which of the ability's moves each button reaches.
 *
 * <ul>
 * <li>Stored on the owner's library row, so it survives re-slotting and other abilities can read
 *     it. An entity that has not learned the ability is a silent no-op.</li>
 * <li>Run by a construct on itself (no {@code Ability}), it moves the construct's own state;
 *     {@code Tell} is for changing a held construct.</li>
 * <li>{@code OnExit} then {@code OnEnter} run inline around the write, insulated from the outer flow
 *     so a guard inside a transition cannot end the cast.</li>
 * </ul>
 */
public final class SetState implements IAction
{
    private static final int SET = 0;
    private static final int NEXT = 1;
    private static final int PREVIOUS = -1;

    /** {@link AbilityKey#NONE} for the one being cast. */
    private final AbilityKey ability;

    /** Used when {@link #step} is {@link #SET}. */
    private final String target;

    /** {@link #SET}, {@link #NEXT} or {@link #PREVIOUS}. */
    private final int step;

    public SetState(AbilityKey ability, String target, int step)
    {
        this.ability = ability != null ? ability : AbilityKey.NONE;
        this.target = target;
        this.step = step;
    }

    /** A direct switch for code (the mode wheel), so it shares {@link #execute} with authored files. */
    public static SetState to(AbilityKey ability, String target) {
        return new SetState(ability, target, SET);
    }

    /**
     * Arms a stance from outside a cast. Needs a command buffer because transitions queue; a menu
     * click goes through {@code CastQueue} and lands here a tick later.
     *
     * @return false for an unknown ability, one without states, one not learned, or an undeclared
     *         state
     */
    public static boolean arm(CommandBuffer<EntityStore> commands, @Nullable Ref<EntityStore> owner,
                              @Nullable AbilityKey ability, String stateName, long tick, int tps)
    {
        if (owner == null || !owner.isValid() || ability == null || ability.isNone()) return false;
        if (stateName == null || stateName.isEmpty()) return false;

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(commands, owner, ability, tick, tps);
        if (compiled == null || !compiled.states().isDeclared()) return false;
        if (compiled.states().indexOf(stateName) == AbilityStates.UNKNOWN) return false;

        AbilityStorageComponent storage = commands.getComponent(owner, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        if (row == null) return false;

        // Execute only so ctx.program() is sensible; transitions have no scratch of their own, so
        // running one against any program is well defined.
        Program program = compiled.execute();
        AbilityContext ctx = AbilitySystems.contextOn(commands, owner,
            program != null ? program : Program.EMPTY, row.level(), tick, tps);

        to(ability, stateName).execute(ctx);
        return ctx.worked;
    }

    public static boolean arm(CommandBuffer<EntityStore> commands, @Nullable Ref<EntityStore> owner,
                              @Nullable String abilityId, String stateName, long tick, int tps)
    {
        return arm(commands, owner, AbilityKey.find(abilityId), stateName, tick, tps);
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String named = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Set", null);

        if (named == null || named.isEmpty())
        {
            out.error("Set", "a state change names the state to move to, or \"Next\" / \"Previous\"");
            return;
        }

        int step = "Next".equalsIgnoreCase(named) ? NEXT : "Previous".equalsIgnoreCase(named) ? PREVIOUS : SET;
        String ability = Bson.str(config, "Ability", "");

        out.emit(new SetState(AbilityKey.of(ability), step == SET ? named : "", step));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // A construct running its own instructions means itself.
        if (this.ability.isNone() && setConstructState(ctx)) return;

        AbilityKey key = this.ability.isNone() ? ctx.program().key() : this.ability;

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(ctx.getStore(), ctx.getCasterRef(), key, ctx.tick(), ctx.tps());
        if (compiled == null) return;

        AbilityStates states = compiled.states();
        if (!states.isDeclared()) return;

        AbilityStorageComponent storage = ctx.getComponent(ctx.getCasterRef(), AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(key) : null;
        if (row == null) return;

        int from = AbilityStates.of(ctx.getStore(), ctx.getCasterRef(), key, states);
        int to = this.step == SET ? states.indexOf(this.target) : states.step(from, this.step);
        // Silent for an unknown name (another ability's states may have been renamed).
        if (to == AbilityStates.UNKNOWN || to == from) return;

        runTransition(ctx, states, from, true);
        row.setState(states.name(to));
        runTransition(ctx, states, to, false);

        ctx.worked = true;
    }

    /**
     * Moves the running construct into its next state, with transitions on a context over the
     * construct at its own level (as {@code Tell} does).
     *
     * @return whether the caster was a construct, whether or not the state moved
     */
    private boolean setConstructState(AbilityContext ctx)
    {
        Ref<EntityStore> self = ctx.getCasterRef();
        if (self == null || !self.isValid()) return false;

        ConstructEntity construct = ctx.getStore().getComponent(self, ConstructEntity.getComponentType());
        if (construct == null) return false;

        ConstructEntityDefinition definition = ConstructEntityRegistry.of(construct.def);
        if (definition == null) return true;

        AbilityStates states = definition.states();
        int from = construct.state;
        int to = this.step == SET ? states.indexOf(this.target) : states.step(from, this.step);
        if (to == AbilityStates.UNKNOWN || to == from) return true;

        moveConstruct(ctx, self, construct, states, to);
        ctx.worked = true;
        return true;
    }

    /** Exit list, write {@code to}, entry list, all on a context over the construct at its own level. */
    public static void moveConstruct(AbilityContext ctx, Ref<EntityStore> self, ConstructEntity construct,
                                     AbilityStates states, int to)
    {
        AbilityContext inner = AbilitySystems.contextOn(ctx.getStore(), self,
            ctx.program(), construct.level, ctx.tick(), ctx.tps());

        states.onExit(construct.state).run(inner);
        construct.state = (byte) to;
        inner.flow = AbilityContext.RUN;
        states.onEnter(to).run(inner);
    }

    private static void runTransition(AbilityContext ctx, AbilityStates states, int state, boolean exiting)
    {
        var actions = exiting ? states.onExit(state) : states.onEnter(state);
        if (actions.isEmpty()) return;

        byte outer = ctx.flow;
        ctx.flow = AbilityContext.RUN;
        actions.run(ctx);
        ctx.flow = outer;
    }
}
