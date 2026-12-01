package me.antir.abilityframework.builtin.ability3.authoring;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.fx.DebugLogAction;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;

/**
 * PROTOTYPE / proof — an ability authored as a <b>Java subclass</b> of {@link AbilityAsset},
 * configured entirely in its constructor (no JSON file). This is the OOP code-ability shape:
 * {@code class X extends AbilityAsset { X() { super(id); ...configure... } }}.
 *
 * <p>Its action list mixes a pre-defined framework action ({@link DebugLogAction}) with a brand-new
 * action defined right here in its own class ({@link AnnounceAction}) — "use existing actions or
 * create its own, fully in code."
 *
 * <p>How it hangs together:
 * <ul>
 *   <li><b>{@code super(id)}</b> — the code-authoring constructor sets the id and mints the asset
 *       Data, so this instance behaves exactly like a JSON-loaded ability.</li>
 *   <li><b>Configure in the constructor</b> — the inherited {@code with*} methods act as setters
 *       ({@code withMaxLevel}, {@code withCooldown}, {@code withExecute}); each mutates {@code this}.
 *       A subclass may also override hooks like {@link AbilityAsset#selfCodec()} /
 *       {@link AbilityAsset#inheritFrom} when it adds its own serialized fields (the STOAbility
 *       pattern).</li>
 *   <li><b>Register the instance</b> — {@code AbilityApi.registerCodeAbility(new CodeDemoAbility())};
 *       it joins the same compiled table as JSON abilities.</li>
 *   <li><b>Custom action needs no registration on the base path</b> — {@code AbilityCompiler.compile}
 *       links the {@link AnnounceAction} instance directly. Its {@code CODEC} + the {@code "Announce"}
 *       registration below are only what make it <i>also</i> JSON-authorable and safe across the
 *       talent/modifier variant clone. Omit them → pure code action.</li>
 * </ul>
 */
public final class CodeDemoAbility extends AbilityAsset
{
    public CodeDemoAbility()
    {
        // Bare tags via super (folded into the asset Data, queryable via tagSet()).
        super("code_demo_shout", "Demo");
        // Categorized tags, fluent form — equivalent to JSON "Tags": { "Category": ["Utility"], "Output": ["Message"] }.
        addTag("Category").addChild("Utility")
                .addTag("Output").addChild("Message");
        // Light config stays in the constructor; the bulk lives in the define* hooks below.
        withMaxLevel(3).withCooldown(ScaledFloat.of(2.0f), 1);
    }

    /** Behaviour lives here, not in the constructor — the framework calls this once before compile. */
    @Override
    protected void defineActions()
    {
        addActions(new DebugLogAction("fired a pre-defined framework action"));
        addActions(new AnnounceAction("fired a custom code-defined action — no JSON"));
    }

    /** Registers the custom action type and the code-subclass ability. Call once at init. */
    public static void bootstrap()
    {
        // Optional: makes AnnounceAction usable from JSON ("Type":"Announce") and variant-safe.
        AbilityRegistries.registerAction("Announce", AnnounceAction.class, AnnounceAction.CODEC);
        AbilityApi.registerCodeAbility(new CodeDemoAbility());
        // Pure-OOP multi-move ability (moves + leaf-action constructors).
        AbilityApi.registerCodeAbility(new CodeMovesetDemo());
        // Full telekinesis moveset (rt_grab) authored entirely in code, under a distinct id.
        AbilityApi.registerCodeAbility(new CodeRtGrab());
        // Full ARCANE Pull Orb (6 moves + constructs/costs/unlocks) authored entirely in code.
        AbilityApi.registerCodeAbility(new CodePullOrb());
    }

    /**
     * A custom leaf action living entirely in code. Uses only the {@link AbilityContext} public
     * surface (caster ref + command buffer + program id). The {@code CODEC} lets it ALSO be authored
     * in JSON — a code-first action that opts into serialization.
     */
    public static final class AnnounceAction implements Action
    {
        public static final BuilderCodec<AnnounceAction> CODEC = BuilderCodec.builder(AnnounceAction.class, AnnounceAction::new)
            .append(new KeyedCodec<>("Text", Codec.STRING, true), (a, v) -> a.text = v, a -> a.text).add()
            .build();

        private String text = "";

        public AnnounceAction() {}

        public AnnounceAction(String text)
        {
            this.text = text;
        }

        @Override
        public void execute(AbilityContext ctx)
        {
            PlayerRef player = ctx.commandBuffer.getComponent(ctx.caster, PlayerRef.getComponentType());
            if (player != null)
                player.sendMessage(Message.raw("[" + ctx.program.id + "] " + text));
        }
    }
}
