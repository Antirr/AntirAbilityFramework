package me.antir.abilityframework.builtin.ability7.runtime;

/**
 * A hook: named blocks in order (D3). Each block is an ordered pipeline over its own target buffer, so
 * a modifier can add, replace or delete one block without breaking another. A hook is instant; it
 * never parks.
 */
public final class Hook
{
    public static final Hook EMPTY = new Hook(new Block[0]);

    private final Block[] blocks;

    public Hook(Block[] blocks) {
        this.blocks = blocks;
    }

    public boolean isEmpty() {
        return blocks.length == 0;
    }

    public Block[] blocks() {
        return blocks;
    }

    public void run(EffectContext ctx)
    {
        if (blocks.length == 0) return;
        ctx.beginHook();
        // A hook nested in this one (an end hook, an event) halts only itself.
        boolean outer = ctx.halted;
        ctx.halted = false;
        for (int b = 0; b < blocks.length && !ctx.halted; b++)
        {
            Block block = blocks[b];
            ctx.beginBlock(block.reuse() >= 0 ? b : -1, block.reuse());
            Op[] ops = block.ops();
            for (Op op : ops)
            {
                if (!op.run(ctx) || ctx.halted) break;
            }
            ctx.endBlock(b);
        }
        ctx.halted = outer;
    }

    /** Runs with the context's current targets as every block's starting targets (Area enter/leave). */
    public void runPreselected(EffectContext ctx)
    {
        ctx.seedTargets();
        try
        {
            run(ctx);
        }
        finally
        {
            ctx.clearSeed();
        }
    }

    /**
     * @param name  the block's key, for logs and for {@code Targets} references
     * @param reuse index of an earlier block whose final targets this block starts with, or -1
     */
    public record Block(String name, Op[] ops, int reuse) {}
}
