/**
 * <b>The stable public surface of the ability framework.</b> Everything a downstream plugin
 * needs lives here or in {@code api.event}; everything else is internal and may change in any
 * release without notice.
 *
 * <h2>What is in here</h2>
 * <ul>
 *   <li>{@link AbilityApi} — the facade: define abilities
 *       in code, grant/unlearn them, submit casts through the same funnel players use, preview
 *       costs, install block protection.</li>
 *   <li>{@link BlockProtectionPolicy} — the veto SPI for
 *       claim/region plugins.</li>
 *   <li>{@code api.event} — the events worth subscribing to:
 *       {@code AbilityCastRequestEvent} (the cast funnel; cancel here to veto),
 *       {@code AbilityCastEvent} (a cast happened),
 *       {@code AbilityCastEvent} also carries FAILED attempts — check succeeded(),
 *       {@code AbilityUnlockEvent}, {@code AbilityLevelUpEvent}, {@code AbilityExperienceEvent},
 *       {@code AbilityHoldEvent}, {@code AbilitySignalEvent}.</li>
 * </ul>
 *
 * <h2>What is deliberately NOT in here</h2>
 * Extension by REGISTRATION is not part of this package — a plugin adding an Action, Cost,
 * Trigger, Shape, Query, Calculator or ConstructBehavior registers it against
 * {@code core.registry.AbilityRegistries} and necessarily implements the internal interface.
 * Those interfaces are extension points, not a frozen API: they are documented and stable in
 * practice, but they follow the framework's own evolution. The same applies to
 * {@code AbilityContext}, {@code AbilityProgram} and the component types — a custom Action
 * touches them by definition.
 *
 * <p>The line is: <b>consume the framework</b> through {@code api}; <b>extend the framework</b>
 * through the registries. If you find yourself importing {@code core.*} or {@code systems.*}
 * merely to read state or trigger a cast, that is a gap in this package — file it rather than
 * reaching in, because that is exactly the coupling this boundary exists to prevent.
 *
 * <h2>Compatibility</h2>
 * Types in this package will not be moved or removed without a deprecation cycle. Internal
 * packages carry no such promise.
 */
package me.antir.abilityframework.builtin.ability3.api;

