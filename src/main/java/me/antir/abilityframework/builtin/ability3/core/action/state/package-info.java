/**
 * <b>The caster's own bookkeeping.</b> Ability state and slots ({@code ChangeState}, {@code ActivateAbility}, {@code SelectAbility}, {@code SetBarSlot}, {@code CastBarSlot}, {@code SetMoveSlot}), the cooldown/charge pools ({@code Charges}, {@code ModifyCooldown}, {@code SetCooldownByTag}, {@code TriggerCooldown}), costs ({@code Cost}, {@code ApplyCost}), the {@code AbilityData} verbs ({@code Flag}, {@code HasFlag}, {@code CaptureValue}, {@code FetchValue}, {@code CaptureRef}, {@code ConsumeRef}), plus {@code GrantExperience}, {@code SuppressAbilities}, {@code FireSignal} and the component add/remove verbs.
 *
 * <p>One of the action subpackages — see
 * {@link me.antir.abilityframework.builtin.ability3.core.action} for the SPI, the shared value types, and the
 * rule for which package a new action belongs in.
 */
package me.antir.abilityframework.builtin.ability3.core.action.state;
