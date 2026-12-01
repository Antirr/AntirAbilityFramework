package me.antir.abilityframework.builtin.ability.builtin.abilityradial.data;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.selection.Selector;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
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
 * A {@link Selector}'s options as a wheel of on/off toggles: which options the ability may use. Casts
 * nothing and stays open on click. Options, captions, unlock gates and storage key all come from the
 * compiled selector.
 *
 * <ul>
 * <li>The caption carries the author's priority rank; order is not editable here.</li>
 * <li>Locked options are hidden, not greyed. Visibility is re-tested per frame.</li>
 * </ul>
 */
public final class SelectorRadial
{
    /** Saved arrangements are per selector key. */
    public static final String MENU_ID_PREFIX = "aaf:selector:";

    private static final String ON = "On";
    private static final String OFF = "Off";
    private static final String OFF_LABEL_COLOR = "#8d99adff";

    private SelectorRadial() {}

    /**
     * @param labels optional captions keyed by option id; absent uses the option's own Label
     * @return false when no selector owns that key, the entity is not a player, or there are no options
     */
    public static boolean open(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> entity,
                               @Nonnull String key, @Nullable String title, @Nullable Map<String, String> labels)
    {
        Selector selector = Selector.byKey(key);
        if (selector == null) return false;

        Selector.Option[] options = selector.options();
        DataKey disabled = selector.disabledKey();
        String abilityId = selector.abilityId();
        String moveName = selector.moveName();

        List<RadialNode> nodes = new ArrayList<>(options.length);
        for (int i = 0; i < options.length; i++)
        {
            Selector.Option option = options[i];
            int index = i;

            String override = labels != null ? labels.get(option.id()) : null;
            String label = override != null && !override.isEmpty() ? override : option.label();

            RadialNodes.Builder node = RadialNodes.leaf(option.id())
                .label((index + 1) + " · " + label)
                .description(option.description())
                .live((ctx, out) ->
                {
                    boolean on = isOn(ctx, disabled, index);
                    out.cost(on ? ON : OFF);
                    out.active(on);
                    out.labelColor(on ? "" : OFF_LABEL_COLOR);
                    out.visible(isUnlocked(ctx, option, abilityId, moveName));
                })
                .onSelect(ctx -> toggle(ctx, disabled, index))
                .closeOnSelect(false);

            if (!option.icon().isEmpty()) node.icon(option.icon());
            nodes.add(node.build());
        }
        if (nodes.isEmpty()) return false;

        return RadialPage.open(store, entity, MENU_ID_PREFIX + key,
            title != null && !title.isEmpty() ? title : key, nodes, null);
    }

    private static boolean isOn(RadialContext ctx, DataKey disabled, int index)
    {
        int mask = (int) AbilityApi.dataValue(ctx.store(), ctx.ref(), disabled);
        return Selector.isEnabled(mask, index);
    }

    /**
     * Runs the option's own unlock predicate in a probing context for its ability, so the wheel and
     * the run agree. A missing ability answers unlocked.
     */
    private static boolean isUnlocked(RadialContext ctx, Selector.Option option, String abilityId, String moveName)
    {
        AbilityContext probe = AbilityNodes.context(ctx, abilityId, moveName);
        return probe == null || option.isUnlocked(probe);
    }

    private static void toggle(RadialContext ctx, DataKey disabled, int index)
    {
        Store<EntityStore> store = ctx.store();
        Ref<EntityStore> ref = ctx.ref();

        AbilityDataComponent data = store.ensureAndGetComponent(ref, AbilityDataComponent.getComponentType());
        if (data == null) return;

        int mask = (int) data.get(disabled);
        data.set(disabled, Selector.toggled(mask, index));
        store.putComponent(ref, AbilityDataComponent.getComponentType(), data);
    }
}
