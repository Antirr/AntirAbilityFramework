/**
 * <b>Block clusters</b> — rigid groups of blocks lifted out of the world grid onto one parent
 * entity, so a chunk of terrain can be torn loose, tumbled and dropped as a single rigid body.
 * Sits on top of {@code world}'s block plumbing ({@code BlockBatch}, {@code BlockOps},
 * {@code Sections}), which is why it lives under it.
 *
 * <ul>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.world.cluster.BlockCluster} — the
 *       component: the local-cell block map plus rigid-body state, anchored or falling.</li>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.world.cluster.BlockClusterSystem} —
 *       gravity/tumble integration, ground contact, and the re-bake back into the world.</li>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.world.cluster.Clusters} — the facade:
 *       lift, split, drop, query.</li>
 *   <li>{@link me.antir.abilityframework.builtin.ability3.world.cluster.ClusterBlockEvents} —
 *       place/break systems that keep world edits and live clusters consistent.</li>
 * </ul>
 *
 * <p>Clusters are <b>transient</b>: the component does not persist across restarts. Run
 * {@code /aaf cluster clear} before shutdown, or leave orphaned child block entities behind.
 */
package me.antir.abilityframework.builtin.ability3.world.cluster;
