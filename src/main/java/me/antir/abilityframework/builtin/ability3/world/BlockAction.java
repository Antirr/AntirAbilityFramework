package me.antir.abilityframework.builtin.ability3.world;

/** The two kinds of block mutation an ability can attempt. */
public enum BlockAction
{
    /** Removing an existing block (DestroyBlocks, a collapsing structure, a carving volume). */
    BREAK,
    /** Writing a block into the world (PlaceBlocks, a raised barrier, a conjured structure). */
    PLACE
}
