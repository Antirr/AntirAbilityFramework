package me.antir.abilityframework.builtin.ability.data.unlock;

import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.actions.resource.ICost;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * An {@link AbilityVocabulary.AbilityCompile} for compiling requirements outside an ability file
 * (skill-tree nodes, item wield gates). Implements only the path stack and error sink; everything
 * else throws, since a requirement kind that compiles an action belongs in a guard instead.
 * {@link #abilityId()} is empty so {@code AbilityRequirement}'s self-gate check never misfires.
 */
public final class RequirementCompile implements AbilityVocabulary.AbilityCompile
{
    /** What errors are reported against (a tree id, an item id). */
    private final String owner;
    private final Deque<String> path = new ArrayDeque<>(4);
    private final List<String> errors = new ArrayList<>(0);

    public RequirementCompile(String owner) {
        this.owner = owner != null ? owner : "";
    }

    /** Compiles one authored {@code Requirements} list, or an empty array with the errors recorded. */
    public IRequirement[] requirements(@Nullable BsonValue authored, String field)
    {
        List<IRequirement> compiled = UnlockCompiler.requirements(authored, this, field);
        return compiled.isEmpty() ? IRequirement.EMPTY_ARRAY : compiled.toArray(IRequirement.EMPTY_ARRAY);
    }

    /** Errors, each prefixed with the owner and the authored path. */
    public List<String> errors() {
        return this.errors;
    }

    public boolean hasErrors() {
        return !this.errors.isEmpty();
    }

    // ======================== WHAT A REQUIREMENT USES ========================
    @Override
    public String abilityId() {
        return "";
    }

    @Override
    public String moveName() {
        return "";
    }

    @Override
    public void push(String segment) {
        this.path.addLast(segment);
    }

    @Override
    public void pop() {
        this.path.pollLast();
    }

    @Override
    public void error(String field, String message)
    {
        StringBuilder text = new StringBuilder(this.owner);
        for (String segment : this.path)
            text.append('/').append(segment);

        if (field != null && !field.isEmpty()) text.append('/').append(field);
        this.errors.add(text.append(' ').append(message).toString());
    }

    @Override
    public void error(String message) {
        error("", message);
    }

    @Override
    public int moveIndex(String abilityId, String moveName) {
        return -1;
    }

    // ======================== WHAT IT MUST NOT ========================
    @Override
    public void require(ICost... costs) {
        throw unsupported("require");
    }

    @Override
    public int emit(IAction action) {
        throw unsupported("emit");
    }

    @Override
    public int next() {
        throw unsupported("next");
    }

    @Override
    public void tag(int pc, String name) {
        throw unsupported("tag");
    }

    @Override
    public Value value(@Nullable BsonValue authored, String fieldName, float fallback, @Nullable String... tags) {
        throw unsupported("value");
    }

    @Override
    public Predicate predicate(@Nullable BsonValue authored, String fieldName) {
        throw unsupported("predicate");
    }

    @Override
    public ActionList block(@Nullable BsonValue authored, String fieldName, Reach reach) {
        throw unsupported("block");
    }

    @Override
    public void inline(@Nullable BsonValue authored) {
        throw unsupported("inline");
    }

    @Override
    public void beginDetached() {
        throw unsupported("beginDetached");
    }

    @Override
    public void endDetached() {
        throw unsupported("endDetached");
    }

    @Override
    public int window() {
        throw unsupported("window");
    }

    private UnsupportedOperationException unsupported(String what)
    {
        return new UnsupportedOperationException("a requirement compiled outside an ability cannot "
            + what + "() — " + this.owner + " asked, and only an ability's own compiler can answer");
    }
}
