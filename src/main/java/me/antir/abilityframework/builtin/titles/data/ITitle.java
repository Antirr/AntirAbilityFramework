package me.antir.abilityframework.builtin.titles.data;

import me.antir.abilityframework.builtin.titles.tag.Tag;
import me.antir.abilityframework.builtin.titles.data.effect.ITitleEffect;

public interface ITitle
{
    String getId();

    String getDisplayName();

    /** This title's tags as interned {@link Tag}s. Empty by default. */
    default Tag[] getTags() { return new Tag[0]; }

    /** Effects applied when the title is granted; reversed (remove()) when the title is removed. */
    ITitleEffect[] getPassiveEffects();

    /** Effects applied when the title is equipped; reversed (remove()) when unequipped. */
    ITitleEffect[] getActiveEffects();
}
