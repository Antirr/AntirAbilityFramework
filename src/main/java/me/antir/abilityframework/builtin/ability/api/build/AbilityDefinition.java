package me.antir.abilityframework.builtin.ability.api.build;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.registry.DefinitionsRegistry;
import org.bson.BsonArray;
import org.bson.BsonDocument;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * An ability written in Java.
 *
 * <pre>{@code
 * Definitions.ability("npc_slam")
 *     .tags("npc", "Melee")
 *     .step(Do.animation("Slam"))
 *     .step(Do.dealDamage("8 + 2 * Level").set("Radius", 3))
 *     .step(ctx -> Bleeding.apply(ctx))
 *     .move("Heavy", move -> move
 *         .interaction("Primary")
 *         .step(Do.verb("Charge").set("Seconds", 1.2f)))
 *     .register();
 * }</pre>
 *
 * <p>A lambda step registers its body under a callback name minted from the ability id and step
 * position and writes that name as a {@code Code} step, so the result is an ordinary document and a
 * re-registration replaces its bodies.
 */
public final class AbilityDefinition extends DefinitionBuilder<AbilityDefinition>
{
    private final List<BsonDocument> execute = new ArrayList<>();

    AbilityDefinition(DefinitionsRegistry<?> registry, String id, Runnable recompile) {
        super(registry, id, recompile);
    }

    // ======================== EXECUTE ========================
    public AbilityDefinition step(BsonDocument instruction)
    {
        this.execute.add(instruction);
        return this;
    }

    public AbilityDefinition step(Do.Instr instruction) {
        return step(instruction.document());
    }

    public AbilityDefinition step(Consumer<AbilityContext> body) {
        return step(Do.code(mint(body)));
    }

    /** Replaces {@code Execute}. */
    public AbilityDefinition execute(BsonDocument... instructions)
    {
        this.execute.clear();
        this.execute.addAll(List.of(instructions));
        return this;
    }

    // ======================== MOVES ========================
    /** A named move, which binds the ability to a button. {@code Execute} is move zero, unbound. */
    public AbilityDefinition move(String name, Consumer<Move> configure)
    {
        Move move = new Move(this);
        configure.accept(move);

        BsonDocument moves = this.body.containsKey("Moves") && this.body.get("Moves").isDocument()
            ? this.body.getDocument("Moves") : new BsonDocument();
        moves.put(name, move.document());
        this.body.put("Moves", moves);
        return this;
    }

    /** One move's configuration. Anything without a method here goes through {@link #set}. */
    public static final class Move
    {
        private final AbilityDefinition owner;
        private final BsonDocument config = new BsonDocument();
        private final List<BsonDocument> steps = new ArrayList<>();

        private Move(AbilityDefinition owner) {
            this.owner = owner;
        }

        /** e.g. {@code Primary}, {@code Use}, {@code Sneaking}. */
        public Move interaction(String interaction) {
            return set("Interaction", interaction);
        }

        public Move when(String expression) {
            return set("When", expression);
        }

        public Move state(String state) {
            return set("State", state);
        }

        public Move set(String key, @Nullable Object raw)
        {
            this.config.put(key, Do.value(raw));
            return this;
        }

        public Move step(BsonDocument instruction)
        {
            this.steps.add(instruction);
            return this;
        }

        public Move step(Do.Instr instruction) {
            return step(instruction.document());
        }

        public Move step(Consumer<AbilityContext> body) {
            return step(Do.code(this.owner.mint(body)));
        }

        private BsonDocument document()
        {
            this.config.put("Do", new BsonArray(List.copyOf(this.steps)));
            return this.config;
        }
    }

    // ======================== FINISHING ========================
    @Override
    public BsonDocument document()
    {
        if (!this.execute.isEmpty()) this.body.put("Execute", new BsonArray(List.copyOf(this.execute)));
        return this.body;
    }

    @Override
    public void declare(DefinitionsRegistry.Source source, @Nullable String owner)
    {
        document();
        super.declare(source, owner);
    }
}
