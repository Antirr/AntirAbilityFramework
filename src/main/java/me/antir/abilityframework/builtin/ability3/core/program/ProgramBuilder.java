package me.antir.abilityframework.builtin.ability3.core.program;

import me.antir.abilityframework.builtin.ability3.core.action.Action;

import java.util.ArrayList;
import java.util.List;

/**
 * The flattener (design doc 4.1). Each block's actions land contiguously; child blocks
 * are appended after their parent block, so a block is always one (pc, len) range and
 * nested blocks never interleave.
 */
public final class ProgramBuilder
{
    private final List<Action> instructions = new ArrayList<>();

    public void compileBlock(ActionList list)
    {
        Action[] actions = list.actions();
        int start = instructions.size();
        for (Action action : actions) {
            instructions.add(action);
        }
        list.setRange(start, actions.length);
        for (Action action : actions) {
            action.compileChildren(this);
        }
    }

    public Action[] build() {
        return instructions.toArray(new Action[0]);
    }
}
