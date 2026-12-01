package me.antir.abilityframework.builtin.ability.data.actions.control;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.command.system.CommandManager;
import com.hypixel.hytale.server.core.command.system.CommandSender;
import com.hypixel.hytale.server.core.console.ConsoleSender;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/**
 * Runs a server command.
 *
 * <pre>
 * { "RunCommand": "weather clear" }
 * { "RunCommand": { "Command": "give {caster} Diamond 1", "As": "Server" } }
 * { "RunCommand": { "Command": ["title {caster} Blessed", "heal {caster}"], "As": "Server" } }
 * { "RunCommand": { "Command": "summon Husk {count}", "Values": { "count": "1 + $Charge" } } }
 * </pre>
 *
 * Last-resort escape hatch for systems with no verb: the string is parsed at runtime, so prefer a
 * verb whenever one exists.
 *
 * <ul>
 * <li>Placeholders: {@code {caster}}, {@code {target}} (usernames), {@code {caster.uuid}},
 *     {@code {target.uuid}}, {@code {level}}, and any name declared in {@code Values} (a live
 *     {@code Value}). Unknown placeholders are a load error. A missing entity substitutes empty.
 *     Whole numbers print without a decimal point.</li>
 * <li>{@code As}: {@code Server} (default, the console with every permission, so ability files need
 *     the same review as plugins), or {@code Caster}/{@code Target} (that player's permissions;
 *     nothing if not a player).</li>
 * <li>The engine runs commands off the world thread. Nothing waits for or branches on the result; a
 *     list runs in order.</li>
 * </ul>
 */
public final class RunCommand implements IAction
{
    // ======================== TOKENS ========================
    private static final int CASTER_NAME = 0;
    private static final int CASTER_UUID = 1;
    private static final int TARGET_NAME = 2;
    private static final int TARGET_UUID = 3;
    private static final int LEVEL = 4;
    /** Tokens from here up index {@link #values}. */
    private static final int VALUE_BASE = 5;

    private static final int AS_SERVER = 0;
    private static final int AS_CASTER = 1;
    private static final int AS_TARGET = 2;

    /** One command, pre-split into literals and tokens. */
    private record Line(String[] literals, int[] tokens) {}

    private final Line[] lines;
    private final Value[] values;
    private final int as;

    public RunCommand(Line[] lines, Value[] values, int as)
    {
        this.lines = lines;
        this.values = values;
        this.as = as;
    }

    // ======================== AUTHORING ========================
    /** {@code { "RunCommand": "weather clear" }}, or the object form. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);

        List<String> authored = Bson.isScalar(body)
            ? (Bson.asString(body) == null ? List.of() : List.of(Bson.asString(body)))
            : Bson.strings(config, "Command");
        if (authored.isEmpty())
        {
            out.error("Command", "a run command names the command to run");
            return;
        }

        List<String> named = new ArrayList<>();
        List<Value> resolved = new ArrayList<>();
        BsonDocument declared = Bson.doc(config, "Values");
        if (declared != null)
        {
            out.push("Values");
            try
            {
                for (Map.Entry<String, BsonValue> field : declared.entrySet())
                {
                    if (Bson.isComment(field.getKey())) continue;

                    named.add(field.getKey());
                    resolved.add(out.value(field.getValue(), field.getKey(), 0.0f));
                }
            }
            finally
            {
                out.pop();
            }
        }

        int as = AS_SERVER;
        String sender = Bson.str(config, "As", "Server");
        if ("Caster".equalsIgnoreCase(sender)) as = AS_CASTER;
        else if ("Target".equalsIgnoreCase(sender)) as = AS_TARGET;
        else if (!"Server".equalsIgnoreCase(sender))
        {
            out.error("As", "'" + sender + "' is not a command sender; write \"Server\", \"Caster\""
                + " or \"Target\"");
            return;
        }

        Line[] lines = new Line[authored.size()];
        for (int i = 0; i < authored.size(); i++)
        {
            lines[i] = split(authored.get(i), named, out);
            if (lines[i] == null) return;
        }

        out.emit(new RunCommand(lines, resolved.toArray(Value.EMPTY_ARRAY), as));
    }

    /** Splits one command into alternating literals and tokens. An unknown placeholder fails the load. */
    @Nullable
    private static Line split(String command, List<String> named, AbilityCompile out)
    {
        // The dispatcher wants no leading slash.
        String text = command.startsWith("/") ? command.substring(1) : command;

        List<String> literals = new ArrayList<>();
        List<Integer> tokens = new ArrayList<>();

        int cursor = 0;
        while (true)
        {
            int open = text.indexOf('{', cursor);
            if (open < 0) break;

            int close = text.indexOf('}', open + 1);
            if (close < 0) break;

            String name = text.substring(open + 1, close);
            int token = tokenOf(name, named);
            if (token < 0)
            {
                out.error("Command", "'{" + name + "}' is not a placeholder; write {caster},"
                    + " {target}, {caster.uuid}, {target.uuid}, {level}, or a name declared in \"Values\"");
                return null;
            }

            literals.add(text.substring(cursor, open));
            tokens.add(token);
            cursor = close + 1;
        }
        literals.add(text.substring(cursor));

        return new Line(literals.toArray(new String[0]), tokens.stream().mapToInt(Integer::intValue).toArray());
    }

    private static int tokenOf(String name, List<String> named)
    {
        switch (name)
        {
            case "caster": return CASTER_NAME;
            case "caster.uuid": return CASTER_UUID;
            case "target": return TARGET_NAME;
            case "target.uuid": return TARGET_UUID;
            case "level": return LEVEL;
            default:
            {
                int index = named.indexOf(name);
                return index < 0 ? -1 : VALUE_BASE + index;
            }
        }
    }

    // ======================== EXECUTION ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        CommandSender sender = sender(ctx);
        if (sender == null) return;

        CommandManager manager = CommandManager.get();
        if (manager == null) return;

        Deque<String> queue = new ArrayDeque<>(this.lines.length);
        for (Line line : this.lines)
        {
            String text = fill(ctx, line);
            if (!text.isBlank()) queue.add(text);
        }
        if (queue.isEmpty()) return;

        // Sequential: each command starts once the previous has finished.
        manager.handleCommands(sender, queue);
        ctx.worked = true;
    }

    @Nullable
    private CommandSender sender(AbilityContext ctx)
    {
        if (this.as == AS_SERVER) return ConsoleSender.INSTANCE;

        Ref<EntityStore> who = (this.as == AS_CASTER ? Subject.Caster : Subject.Target).resolve(ctx);
        if (who == null) return null;

        return ctx.getComponent(who, PlayerRef.getComponentType());
    }

    private String fill(AbilityContext ctx, Line line)
    {
        if (line.tokens().length == 0) return line.literals()[0];

        StringBuilder text = new StringBuilder();
        for (int i = 0; i < line.tokens().length; i++)
        {
            text.append(line.literals()[i]);
            text.append(substitute(ctx, line.tokens()[i]));
        }
        return text.append(line.literals()[line.literals().length - 1]).toString();
    }

    private String substitute(AbilityContext ctx, int token)
    {
        if (token >= VALUE_BASE)
        {
            int index = token - VALUE_BASE;
            return index < this.values.length ? number(this.values[index].get(ctx)) : "";
        }

        return switch (token)
        {
            case LEVEL -> Integer.toString(ctx.getLevel());
            case CASTER_NAME -> name(ctx, Subject.Caster, false);
            case CASTER_UUID -> name(ctx, Subject.Caster, true);
            case TARGET_NAME -> name(ctx, Subject.Target, false);
            case TARGET_UUID -> name(ctx, Subject.Target, true);
            default -> "";
        };
    }

    private static String name(AbilityContext ctx, Subject subject, boolean uuid)
    {
        Ref<EntityStore> who = subject.resolve(ctx);
        if (who == null) return "";

        PlayerRef player = ctx.getComponent(who, PlayerRef.getComponentType());
        if (player == null) return "";

        return uuid ? String.valueOf(player.getUuid()) : player.getUsername();
    }

    /** Whole numbers without a decimal point; command parsers reject {@code 3.0} as a count. */
    private static String number(float value)
    {
        return value == Math.rint(value) && !Float.isInfinite(value)
            ? Long.toString((long) value)
            : Float.toString(value);
    }
}
