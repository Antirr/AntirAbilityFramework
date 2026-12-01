package me.antir.abilityframework.builtin.ability.data.actions;

/**
 * Marker for an action whose only effect is putting a choice in front of the player (a radial, a
 * wheel). {@link me.antir.abilityframework.builtin.ability.data.program.Program#chooserOnly()} derives
 * from it, so the transient loadout cursor can skip a move whose other buttons only open menus
 * (a domain's stance wheel) instead of leaving the tile lit.
 *
 * <p>Lives in core because the radial verbs are a sub-plugin core cannot name.
 */
public interface Chooser extends IAction
{
}
