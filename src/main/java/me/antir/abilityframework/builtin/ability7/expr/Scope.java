package me.antir.abilityframework.builtin.ability7.expr;

import javax.annotation.Nullable;

/**
 * Resolves a bare name to a node at compile time. Scopes chain: bundle params, then move params, then
 * ability params, then entity params and vars, then the built-ins. The first scope that knows a name
 * wins; a name nobody knows is a load error.
 */
public interface Scope
{
    /**
     * @param name    the dotted name with any subject prefix ({@code Self.}, {@code Owner.}, ...) removed
     * @param subject one of the {@code Symbol.S_*} constants
     * @return the node the name stands for, or null when this scope does not know it
     */
    @Nullable
    Node resolve(String name, int subject);

    /** A named call over identifier arguments: {@code Level(Void_Burst)}, {@code GroupCount(Blue)}. */
    @Nullable
    default Node call(String name, String[] args, int subject) {
        return null;
    }

    default Scope then(Scope next)
    {
        Scope self = this;
        return new Scope()
        {
            @Nullable
            @Override
            public Node resolve(String name, int subject)
            {
                Node n = self.resolve(name, subject);
                return n != null ? n : next.resolve(name, subject);
            }

            @Nullable
            @Override
            public Node call(String name, String[] args, int subject)
            {
                Node n = self.call(name, args, subject);
                return n != null ? n : next.call(name, args, subject);
            }
        };
    }

    Scope EMPTY = (name, subject) -> null;
}
