package me.antir.abilityframework.builtin.ability3.data.link;

/**
 * The LinkContext visible to codecs while an ActionList MATERIALIZES (link-time decode).
 * Field codecs that accept {@code "@Name"} Param references (LinkedEnum, LinkedStrategy,
 * LinkedBool) read it to resolve the reference at decode — which runs at link time, after
 * inheritance merged the Params — so action fields hold plain Java types, no wrapper.
 *
 * <p>Null outside a link pass (e.g. a ModifierMutator clone materializing lazily): literals
 * still decode; an {@code @ref} fails loudly instead of resolving against nothing.
 */
public final class LinkResolve
{
    private static final ThreadLocal<LinkContext> CURRENT = new ThreadLocal<>();

    private LinkResolve() {}

    /** The active link pass, or null when decoding outside one. */
    public static LinkContext context() {
        return CURRENT.get();
    }

    /** Installs {@code ctx} for the current thread, returning the previous one (restore it in finally). */
    public static LinkContext swap(LinkContext ctx)
    {
        LinkContext previous = CURRENT.get();
        if (ctx == null) CURRENT.remove();
        else CURRENT.set(ctx);
        return previous;
    }

    /**
     * Resolves a literal / {@code "@Name"} string against the active link pass. A literal
     * passes through untouched; an {@code @ref} without an active pass is an error.
     */
    public static String resolveString(String value)
    {
        if (value == null || value.length() < 2 || value.charAt(0) != '@') return value;
        LinkContext ctx = CURRENT.get();
        if (ctx == null)
            throw new IllegalStateException("'" + value + "' references an ability Param, which only resolves during a link pass");
        return ctx.resolveString(value);
    }
}
