/**
 * <b>Abilities authored in Java instead of JSON.</b> A code ability is a subclass of
 * {@code data.asset.AbilityAsset} that configures itself in its constructor and builds its
 * moves in {@link me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset#defineMoves()};
 * once registered it joins the SAME compiled table as a JSON ability and is indistinguishable
 * downstream — same compile, same variant resolution, same leveling, same cast funnel.
 *
 * <h2>The supported surface</h2>
 * <ul>
 *   <li><b>{@code super(id)} / {@code super(id, category)}</b> — the code-authoring constructor.
 *       It sets the id and mints the asset Data, so the instance behaves exactly like a
 *       JSON-loaded one.</li>
 *   <li><b>The {@code with*} fluent setters</b> on {@code AbilityAsset} ({@code withMaxLevel},
 *       {@code withCooldown}, {@code withExecute}, {@code addTag}, …). Each mutates and returns
 *       {@code this}; they are the code equivalent of the JSON keys of the same name.</li>
 *   <li><b>{@code defineMoves()} + {@code move(slot)} + {@code MoveDef}</b> — the multi-move
 *       shape. A move's {@code execute(...)} takes the same {@code Action} objects a JSON
 *       {@code "Execute"} array decodes to, nested exactly the same way.</li>
 *   <li><b>{@code api.AbilityApi.registerCodeAbility(asset)}</b> — hand the instance to the
 *       framework. Call it during plugin setup, before assets compile.</li>
 *   <li><b>Custom actions need no registration on this path.</b> {@code AbilityCompiler.compile}
 *       links an {@code Action} instance directly, so an action class declared beside its
 *       ability works as-is. Give it a {@code CODEC} and an {@code AbilityRegistries
 *       .registerAction} entry only if you also want it JSON-authorable (and safe across the
 *       talent/modifier variant clone).</li>
 * </ul>
 *
 * <h2>What is in here</h2>
 * <ul>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.authoring.CodeDemoAbility} — the
 *       smallest complete example: one ability, one framework action, one action class defined
 *       inline. Start here.</li>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.authoring.CodeMovesetDemo} — the
 *       multi-move scaffolding ({@code addMove} + {@code MoveDef} + a nested
 *       {@code ForEachTarget}).</li>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.authoring.CodeRtGrab} — the
 *       telekinesis moveset: channels, captured entity refs, guards.</li>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.authoring.CodePullOrb} — the full
 *       six-move ARCANE technique, the reference for what code authoring can carry end to end.</li>
 * </ul>
 *
 * <p>These four are live abilities registered under {@code code_}-prefixed ids, deliberately
 * distinct from their JSON namesakes so both coexist and can be compared in game. They double as
 * the worked examples for this package; treat them as reference content, not as scratch.
 */
package me.antir.abilityframework.builtin.ability3.authoring;
