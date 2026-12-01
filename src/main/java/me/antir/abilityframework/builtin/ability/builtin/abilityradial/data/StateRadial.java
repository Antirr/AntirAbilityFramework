package me.antir.abilityframework.builtin.ability.builtin.abilityradial.data;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.input.CastQueue;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.cast.CastPress;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialNode;
import me.antir.abilityframework.builtin.radial.RadialNodes;
import me.antir.abilityframework.builtin.radial.ui.RadialPage;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A stateful ability's states as a wheel. A pick arms that state (running its {@code OnExit}/
 * {@code OnEnter}) and optionally recasts the ability.
 *
 * <ul>
 * <li>Caption: the caller's {@code labels} entry, else the state's {@code Display}, else the
 *     prettified name.</li>
 * <li>The pick is queued as {@link CastPress#ofState}, not applied here: arming runs instructions
 *     that need a command buffer, which a menu click lacks. The state is armed before the recast.</li>
 * <li>Every non-hidden state is offered; states carry no gates of their own.</li>
 * </ul>
 */
public final class StateRadial
{
    /** Saved arrangements are per ability. */
    public static final String MENU_ID_PREFIX = "aaf:states:";

    private StateRadial() {}

    /**
     * @param toggleToDefault re-picking the armed state drops back to the default state
     * @param recast also cast the ability after arming. Must be false for a selector ability, whose
     *               Execute would fire the thing being selected.
     * @return false if the entity isn't a player, hasn't learned the ability, or it declares no states
     */
    public static boolean open(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> entity,
                               @Nonnull String abilityId, @Nullable String title,
                               @Nullable Map<String, String> labels, boolean toggleToDefault, boolean recast)
    {
        if (!entity.isValid()) return false;

        // The entity's own copy, so a state a mod declares gets a slice.
        ProgramRegistry.Compiled compiled = AbilityPrograms.of(store, entity, abilityId);
        if (compiled == null) return false;

        AbilityStates states = compiled.states();
        if (!states.isDeclared()) return false;

        // The state is stored on the library row; without one every click would do nothing.
        AbilityStorageComponent storage = store.getComponent(entity, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(abilityId) : null;
        if (row == null) return false;

        List<RadialNode> nodes = new ArrayList<>(states.count());
        for (int i = 0; i < states.count(); i++)
        {
            // Hidden states are entered by the ability itself (e.g. while holding a grab).
            if (states.isHidden(i)) continue;
            nodes.add(node(abilityId, states, i, labels, toggleToDefault, recast).build());
        }
        if (nodes.isEmpty()) return false;

        return RadialPage.open(store, entity, MENU_ID_PREFIX + abilityId,
            title != null && !title.isEmpty() ? title : abilityId, nodes, null);
    }

    /**
     * One state slice; only the armed tick is live. Returns the builder so nesting wheels (via
     * {@link AbilityNodes#state}) can add their own visibility and close rules.
     */
    static RadialNodes.Builder node(String abilityId, AbilityStates states, int index,
                                    @Nullable Map<String, String> labels, boolean toggleToDefault, boolean recast)
    {
        String name = states.name(index);
        String override = labels != null ? labels.get(name) : null;
        String label = override != null && !override.isEmpty() ? override
            : states.hasDisplay(index) ? states.display(index)
            : RadialNodes.prettify(name);

        return RadialNodes.leaf(name)
            .label(label)
            .icon(states.icon(index))
            .description(states.description(index))
            .live((ctx, out) -> out.active(index == armed(ctx, abilityId, states)))
            .onSelect(ctx -> select(ctx, abilityId, states, index, toggleToDefault, recast));
    }

    private static int armed(RadialContext ctx, String abilityId, AbilityStates states) {
        return AbilityStates.of(ctx.store(), ctx.ref(), abilityId, states);
    }

    /**
     * Queues the pick by state name; the arm re-resolves it, dropping a name a reload removed.
     */
    private static void select(RadialContext ctx, String abilityId, AbilityStates states, int index,
                               boolean toggleToDefault, boolean recast)
    {
        int target = toggleToDefault && index == armed(ctx, abilityId, states)
            ? states.defaultIndex() : index;

        CastQueue.press(ctx.store(), CastPress.ofState(ctx.ref(), abilityId, states.name(target), recast));
    }
}
