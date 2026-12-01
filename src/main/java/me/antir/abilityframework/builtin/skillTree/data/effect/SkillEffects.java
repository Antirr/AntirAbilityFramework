package me.antir.abilityframework.builtin.skillTree.data.effect;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;

import javax.annotation.Nullable;

/**
 * The three things every ability-book skill effect needs and none of them should spell twice.
 *
 * <p>Small on purpose. It exists because the gen-4 {@code AbilityApi} takes a clock and a claim
 * source where {@code ability3}'s took neither, so moving the effects across would otherwise have
 * copied the same four lines into each of them — and a claim source spelled two ways is a grant no
 * revoke can find.
 */
public final class SkillEffects
{
    /**
     * Prefix for the claim a node records on an ability it teaches.
     *
     * <p>Namespaced because claim sources share one space with traits, titles, archetypes and the
     * unlock layer's own {@code "unlock"} — a bare node id could collide with any of them, and the
     * symptom would be one system's revoke silently taking away another's grant.
     */
    private static final String SOURCE_PREFIX = "skillnode:";

    private SkillEffects() {}

    /**
     * The claim source for a node, so an effect's {@code apply} and its {@code remove} cannot spell
     * it differently.
     *
     * <p>Per NODE and not per tree: revoking a tree walks its nodes and each one drops its own, and a
     * shared per-tree source would mean removing one node took every ability the tree had granted.
     */
    public static String sourceOf(@Nullable ISkillNode node)
    {
        String id = node != null ? node.getId() : null;
        // A node with no id at all is a content mistake elsewhere; a stable fallback keeps the grant
        // revocable as a group rather than making it permanent.
        return SOURCE_PREFIX + (id != null && !id.isEmpty() ? id : "unnamed");
    }

    /** A node's name for a diagnostic, never null. */
    public static String nodeName(@Nullable ISkillNode node)
    {
        if (node == null) return "?";
        String id = node.getId();
        if (id != null && !id.isEmpty()) return id;
        String display = node.getDisplayName();
        return display != null && !display.isEmpty() ? display : "?";
    }

    /**
     * The world tick, read off the COMMAND BUFFER.
     *
     * <p>A skill effect runs inside the unlock event's dispatch, where {@code Store} has marked
     * itself processing — every write has to go through the buffer, and reading the clock off the
     * same accessor keeps the pair together rather than inviting a store reference back in.
     */
    public static long effectTick(ComponentAccessor<EntityStore> access) {
        return access.getExternalData().getWorld().getTick();
    }

    public static int effectTps(ComponentAccessor<EntityStore> access) {
        return access.getExternalData().getWorld().getTps();
    }
}
