/**
 * <b>Runtime modifier sockets</b> — owning a modifier and slotting it into a specific ability.
 * Opt-in specialization: a plain ability is not socketable, and no socket state lives in the
 * core schemas. The whole layer sits on three seams that already existed:
 *
 * <ul>
 *   <li><b>Capacity</b> — {@link me.antir.abilityframework.builtin.ability3.socket.SocketableAbilityAsset},
 *       an {@code AbilityAsset} subtype registered into the same ability map
 *       ({@code "Type": "SocketableAbility"}, {@code "Sockets": N}).</li>
 *   <li><b>Ownership pool</b> — {@code AbilityData} flags ({@code ModOwned:<modifierId>}).
 *       Owning a modifier applies nothing by itself.</li>
 *   <li><b>The socket itself</b> — an {@code AbilityModifiers} grant scoped to one ability
 *       (source {@code "ability:<abilityId>"}), so slotting recompiles through the existing
 *       cached-variant path with no extra machinery.</li>
 * </ul>
 *
 * <p>{@link me.antir.abilityframework.builtin.ability3.socket.AbilitySockets} is the whole
 * runtime surface; the player-facing command shell is {@code command.ModCommand} ({@code /aaf mod}).
 * Bootstrap the asset type from plugin setup, before assets load, via
 * {@code AbilitySockets.bootstrap()}.
 */
package me.antir.abilityframework.builtin.ability3.socket;
