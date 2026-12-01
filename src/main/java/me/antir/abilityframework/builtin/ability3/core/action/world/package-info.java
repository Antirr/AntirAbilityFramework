/**
 * <b>Block edits.</b> {@code PlaceBlocks} and {@code DestroyBlocks} — constructive and destructive twins sharing center-out iteration, per-pulse capping and the multi-tick spread in {@code PulseContinuation} (which runs through the construct's Sequencer when there is one, so suspension pauses the spread, else the global timing wheel).
 *
 * <p>One of the action subpackages — see
 * {@link me.antir.abilityframework.builtin.ability3.core.action} for the SPI, the shared value types, and the
 * rule for which package a new action belongs in.
 */
package me.antir.abilityframework.builtin.ability3.core.action.world;
