package me.antir.abilityframework.builtin.ability7.runtime;

/**
 * A compiled op: immutable, shared by every entity running the hook it belongs to. Per-run state
 * lives in the {@link EffectContext}, never here.
 */
public interface Op
{
    /** @return false to end the block (a failed guard); true to carry on */
    boolean run(EffectContext ctx);
}
