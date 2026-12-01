package me.antir.abilityframework.builtin.ability.data.actions.state;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityBlockingComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Shuts abilities off an entity, and lifts them again.
 *
 * <pre>
 * { "Block":   { "Tags": [ "arcane.type.technique" ], "For": 4, "Target": "Target" } }
 * { "Block":   { "Abilities": [ "Fire_Ball" ], "For": 2 } }
 * { "Block":   { "Only": [ "arcane.class.domain" ], "Abilities": [ "Domain_Field" ], "Source": "Domain" } }
 * { "Unblock": "Domain" }
 * </pre>
 *
 * <ul>
 * <li>{@code Tags}: deny list. {@code Only}: permit list ({@code "Only": []} refuses everything).</li>
 * <li>{@code Abilities}: ability ids joining whichever list the block has, so one ability can be
 *     blocked (or spared) without tagging it. An unknown id covers nothing.</li>
 * <li>{@code For}: seconds; absent or 0 holds until {@code Unblock}. Blocks persist across relogs, so
 *     an interruptible indefinite block should carry a {@code For} backstop.</li>
 * <li>{@code Source}: the refusal's name and the {@code Unblock} key. Re-placing a source replaces its
 *     row, so a {@code Block} in a pulse plus an {@code Unblock} on exit is safe.</li>
 * <li>{@code Target}: {@code Caster} (default) or {@code Target}.</li>
 * </ul>
 *
 * Refuses activation only; a running cast is not stopped.
 */
public final class Block implements IAction
{
    private static final String DEFAULT_SOURCE = "Blocked";

    private final Subject subject;
    private final String source;
    /**
     * Canonical spelling of tags and ability ids (what the row persists). Null for {@code Unblock}.
     * The row resolves it to ability keys on first read, never per execution.
     */
    private final String filter;
    private final boolean only;
    @Nullable
    private final Value duration;

    private Block(Subject subject, String source, String filter, boolean only, @Nullable Value duration)
    {
        this.subject = subject;
        this.source = source;
        this.filter = filter;
        this.only = only;
        this.duration = duration;
    }

    /** {@code { "Block": { "Tags": ["arcane.type.technique"], "For": 4 } }} */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        boolean only = Bson.has(config, "Only");
        String key = only ? "Only" : "Tags";
        if (Bson.isLegacyTagMap(config, key))
        {
            out.error(key, "tags are a flat list of dotted paths: [\"arcane.type.technique\"], not {\"Type\": [\"Technique\"]}");
            return;
        }
        String filter = AbilityBlockingComponent.filter(Bson.tagPaths(config, key), Bson.strings(config, "Abilities"));

        if (!only && filter.length() <= 1)
        {
            out.error("Tags", "a Block needs tags or abilities to cover; write \"Only\": [] to refuse everything");
            return;
        }

        Value duration = Bson.has(config, "For") ? out.value(Bson.get(config, "For"), "For", 0.0f) : null;
        out.emit(new Block(Subject.of(config, "Target", out, Subject.Caster),
            Bson.str(config, "Source", DEFAULT_SOURCE), filter, only, duration));
    }

    /** {@code { "Unblock": "Domain" }} or {@code { "Unblock": { "Source": "Domain", "Target": "Target" } }} */
    public static void compileClear(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String source = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Source", DEFAULT_SOURCE);
        out.emit(new Block(Subject.of(config, "Target", out, Subject.Caster), source, null, false, null));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        CommandBuffer<EntityStore> commands = ctx.commandBuffer();
        if (commands == null) return;

        if (this.filter == null)
        {
            AbilityApi.unblock(commands, target, this.source);
            return;
        }

        AbilityApi.block(commands, target, ctx.tick(), ctx.tps(), this.source, this.filter,
            this.duration != null ? this.duration.get(ctx) : 0.0f, this.only);
    }
}
