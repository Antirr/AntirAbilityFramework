package me.antir.abilityframework.builtin.ability7.op;

import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.runtime.Op;

/**
 * The decoded half of an op: a plain POJO filled by its {@code BuilderCodec}. {@link #link} compiles
 * its formulas in the hook's scope and resolves asset names to indices, returning the immutable
 * runtime {@link Op}. Each op is these two small classes (D13).
 */
public interface OpSpec
{
    Op link(Linker linker);
}
