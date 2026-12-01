package me.antir.abilityframework.builtin.ability.data.cast;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * One named relationship an ability keeps with entities: a hold (one entity, replaced by a new grab)
 * or a spawn group (many, in arrival order). Separate types so a key cannot be both replaced and
 * appended.
 *
 * <ul>
 * <li>Unborn is not dead: a ref from {@code addEntity} through a command buffer reports invalid until
 *     the flush, same as a removed one. Rows recorded on the current tick must be kept regardless, or
 *     two spawns in one tick forget the first.</li>
 * <li>Nothing persists: a {@code Ref} is meaningless after a restart.</li>
 * </ul>
 */
public interface EntityRefs
{
    /** First live entity, or null. What a {@code Tell} acts on and {@code Held.X} tests. */
    @Nullable
    Ref<EntityStore> first(long tick);

    /** Live entity count; what a spawn cap counts. */
    int count(long tick);

    /** Longest-standing entity (what a cap evicts), or null. Same as {@link #first} for a hold. */
    @Nullable
    Ref<EntityStore> oldest(long tick);

    /** @return whether anything was forgotten */
    boolean forget(@Nullable Ref<EntityStore> entity);

    /** A row that answers yes is dropped by its holder. */
    boolean isEmpty();

    /** Deep copy; the owning component is cloned whenever its entity is. */
    EntityRefs copy();
}
