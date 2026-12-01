/**
 * <b>Flow and composition.</b> Verbs whose job is deciding <em>whether and when</em> other actions run: branch and boolean composition ({@code If}, {@code And}, {@code Or}, {@code Selector}, {@code Random}), iteration and fan-out ({@code Repeat}, {@code ForEachTarget}, {@code AtRandomPoint}, {@code FilterTargets}, {@code ThrottleTargets}), timing wrappers ({@code Delay}, {@code Windup}, {@code Channel}, {@code Chargeable}, {@code Progress}, {@code Suspend}), and the cast-lifecycle verbs ({@code EndCast}, {@code Fail}, {@code StopRunners}, {@code RunBundle}, {@code RunInteraction}).
 *
 * <p>One of the action subpackages — see
 * {@link me.antir.abilityframework.builtin.ability3.core.action} for the SPI, the shared value types, and the
 * rule for which package a new action belongs in.
 */
package me.antir.abilityframework.builtin.ability3.core.action.control;
