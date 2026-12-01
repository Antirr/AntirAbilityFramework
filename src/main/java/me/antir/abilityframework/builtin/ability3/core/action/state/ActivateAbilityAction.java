package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

import java.util.function.Supplier;

/**
 * Marks an ability ACTIVE (or inactive) on the caster — the toggled-stance writer behind the
 * "passives only trigger while active" gate. It writes a conventional {@link AbilityData} flag
 * {@code Active:<AbilityId>} on {@code ctx.self}; a passive then gates its own triggering with the
 * existing {@code Flag} guard ({@code {"Type":"Flag","Flag":"Active:MyId"}}) in its leading gate, so a
 * learned-but-inactive passive's triggers abort before committing anything instead of firing regardless
 * of stance (the gap this closes: today a learned passive triggers whenever its event fires).
 *
 * <p>{@code Ability} names which ability to (de)activate; omitted, it targets the running ability itself
 * — so a manual stance ability flips its OWN companion passive by id. The active flags are ordinary
 * AbilityData entries, so {@code ActiveAbilities}-style queries are just {@code Flag} reads.
 *
 * <pre>{ "Type": "ActivateAbility", "Ability": "rt_stance_passive" }
 * { "Type": "DeactivateAbility", "Ability": "rt_stance_passive" }</pre>
 */
public class ActivateAbilityAction implements Action
{
    /** Prefix of the AbilityData flag an active ability carries; {@code Active:<id>}. */
    public static final String ACTIVE_PREFIX = "Active:";

    public static final BuilderCodec<ActivateAbilityAction> SET_CODEC = codec(true);
    public static final BuilderCodec<ActivateAbilityAction> CLEAR_CODEC = codec(false);

    private static BuilderCodec<ActivateAbilityAction> codec(boolean on)
    {
        Supplier<ActivateAbilityAction> supplier = () -> new ActivateAbilityAction(on);
        return BuilderCodec.builder(ActivateAbilityAction.class, supplier::get)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (a, v) -> a.ability = v, a -> a.ability)
            .documentation("Ability id to (de)activate; omitted = the running ability itself.").add()
            .build();
    }

    private final boolean on;
    private String ability;
    private transient int flagIndex = Integer.MIN_VALUE;

    public ActivateAbilityAction(boolean on)
    {
        this.on = on;
    }

    @Override
    public void link(LinkContext ctx) {}

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.self == null || !ctx.self.isValid()) return;
        if (flagIndex == Integer.MIN_VALUE)
        {
            String id = ability != null && !ability.isBlank() ? ability : ctx.program.id;
            flagIndex = DataKeys.intern(ACTIVE_PREFIX + id);
        }
        if (on)
        {
            AbilityData store = ctx.ensureComponent(ctx.self, AbilityData.getComponentType());
            store.setFlag(flagIndex);
        }
        else
        {
            AbilityData store = ctx.commandBuffer.getComponent(ctx.self, AbilityData.getComponentType());
            if (store != null) store.clearFlag(flagIndex);
        }
    }
}
