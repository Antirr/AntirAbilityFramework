/**
 * <b>Presentation.</b> What the player sees and hears: the particle verbs ({@code SpawnParticle}, {@code SpawnModelParticle}, {@code SpawnBlockParticle}), {@code WeaponTrail}, {@code PlaySound}, {@code PlayAnimation}, {@code StopAnimation}, {@code CameraShake}, and the diagnostic draws ({@code DebugLog}, {@code DebugShape}). Nothing here changes game state — pull an fx verb out of an ability and the mechanics are unchanged.
 *
 * <p>One of the action subpackages — see
 * {@link me.antir.abilityframework.builtin.ability3.core.action} for the SPI, the shared value types, and the
 * rule for which package a new action belongs in.
 */
package me.antir.abilityframework.builtin.ability3.core.action.fx;
