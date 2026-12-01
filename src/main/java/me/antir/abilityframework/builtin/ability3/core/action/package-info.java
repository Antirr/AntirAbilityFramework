/**
 * <b>The action vocabulary</b> — the verbs an ability's {@code Execute} list is made of. This root
 * package holds only the SPI and the shared value types; the ~120 concrete actions live in the
 * subpackages below.
 *
 * <h2>Root: the SPI and shared vocabulary</h2>
 * <ul>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.core.action.Action} — the interface every
 *       action implements.</li>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.core.action.Anchor} — where an action
 *       aims (caster, targets, origin, …).</li>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.core.action.DataScope} /
 *       {@link me.antir.abilityframework.builtin.ability3.core.action.ValueType} — which
 *       {@code AbilityData} store and which numeric axis a value verb touches.</li>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.core.action.Falloff} — radial distance
 *       falloff shared by the impulse verbs.</li>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.core.action.ComponentTypes} — the JSON
 *       name → component-type alias table for AddComponent/RemoveComponent.</li>
 * </ul>
 *
 * <h2>Where a new action goes</h2>
 * Pick by <em>what the verb does to the world</em>, not by which ability first needed it:
 * <table border="1">
 *   <caption>Action subpackages</caption>
 *   <tr><th>Package</th><th>Holds</th></tr>
 *   <tr><td>{@code control}</td><td>Flow and composition — branch, loop, delay, fan out over
 *       targets, channel/charge/windup wrappers, bundles. A control action's job is deciding
 *       <em>whether and when</em> other actions run.</td></tr>
 *   <tr><td>{@code combat}</td><td>Damage, effects, stats and attributes — anything that changes
 *       how much punishment an entity has taken or can take.</td></tr>
 *   <tr><td>{@code motion}</td><td>Moving bodies — velocity, impulses, knockback, blink,
 *       grab/pin/hold sessions, freeze, facing, movement modes.</td></tr>
 *   <tr><td>{@code spawn}</td><td>Bringing things into the world and steering them — constructs,
 *       projectiles, volleys, summons, and their ownership/faction/reservoir plumbing.</td></tr>
 *   <tr><td>{@code state}</td><td>The caster's own bookkeeping — ability state, cooldowns, charges,
 *       costs, flags, captured values and refs, bar/move slots, XP, locks, components.</td></tr>
 *   <tr><td>{@code fx}</td><td>Presentation the player sees or hears — particles, sound, animation,
 *       camera shake, weapon trails, and the debug draw/log verbs.</td></tr>
 *   <tr><td>{@code ui}</td><td>Surfaces the player interacts with — toasts and the radial menus.</td></tr>
 *   <tr><td>{@code world}</td><td>Block edits — place and destroy, plus the multi-tick pulse
 *       continuation they share.</td></tr>
 *   <tr><td>{@code guard}</td><td>Not actions: the boolean gates an action can be wrapped in
 *       ({@code Guarded}, and every action's leading guard list).</td></tr>
 * </table>
 *
 * <h2>Moving an action between packages is safe</h2>
 * Actions are resolved by their <b>JSON name string</b>, registered in
 * {@code core.registry.AbilityRegistries} as {@code registerAction("DealDamage",
 * DealDamageAction.class, …)} — never by class name, package or reflection (AAF does no
 * classpath scanning at all). So repackaging an action is import churn only: no asset JSON
 * changes, no save-format impact, no content migration. Renaming its JSON <em>string</em> is the
 * breaking change; moving its class is not.
 */
package me.antir.abilityframework.builtin.ability3.core.action;
