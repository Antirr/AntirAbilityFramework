package me.antir.abilityframework.builtin.ability.commands;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Area;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Structure;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.environment.Spawn;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Facing;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureDefinition;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/**
 * The construct half of {@code /ability}: spawn, list, despawn. Spawning goes through
 * {@link Spawn#holderFor}, so the entity matches what an ability would create.
 */
public final class ConstructCommands
{
    private ConstructCommands() {}

    /** Evaluated at suggest time, so a reload shows up. */
    static SuggestArgType constructIds() {
        return new SuggestArgType("construct", "<construct-id>", ConstructEntityRegistry::ids);
    }

    /** Puts a construct at the caller's feet. */
    public static final class SpawnCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> constructArg = this.withRequiredArg("construct",
            "Construct id to spawn", ArgTypes.STRING).withSuggestionOverride(constructIds());
        private final DefaultArg<Integer> levelArg = this.withDefaultArg("level",
            "Level to spawn it at; its params resolve against this", ArgTypes.INTEGER, 1, "1");
        private final OptionalArg<String> setArg = this.withOptionalArg("set",
            "Params to override, as Name=Number,Name=Number — exactly what an ability's Set does",
            ArgTypes.STRING);

        public SpawnCommand() {
            super("spawn", "Put a construct in the world at your feet");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            String id = this.constructArg.get(context);
            ConstructEntityDefinition definition = ConstructEntityRegistry.of(ConstructEntityRegistry.intern(id));
            if (definition == null)
            {
                context.sendMessage(Message.raw("No construct '" + id + "' has compiled."));
                return;
            }

            TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
            if (transform == null)
            {
                context.sendMessage(Message.raw("You have no position to spawn that at."));
                return;
            }

            Integer authored = this.levelArg.get(context);
            int level = authored != null ? Math.max(1, authored) : 1;

            AbilityContext ctx = AbilitySystems.contextOn(store, ref, Program.EMPTY, level,
                world.getTick(), world.getTps());

            // Stamped before the lifetime is evaluated, as the Spawn verb does: "@Life" reads the block.
            float[] params = Spawn.defaults(ctx, definition);
            String overrides = this.setArg.get(context);
            if (overrides != null && !overrides.isEmpty()
                && !override(context, definition, params, overrides)) return;

            float[] outer = ctx.stamped;
            ctx.stamped = params;
            float lifetime = definition.lifetime() != null ? definition.lifetime().get(ctx) : 0.0f;
            float pulse = definition.pulse() != null ? definition.pulse().get(ctx) : 0.0f;
            ctx.stamped = outer;

            Vector3d at = new Vector3d(transform.getPosition());
            Holder<EntityStore> holder = Spawn.holderFor(ctx, definition, at, Facing.Pose.NONE, params, lifetime, pulse, 0);

            // Direct, not buffered: legal because a command runs outside a system tick.
            store.addEntity(holder, AddReason.SPAWN);

            context.sendMessage(Message.raw("Spawned '" + definition.id() + "' at level " + level
                + describe(definition) + "."));
        }

        /**
         * Applies a {@code --set=Name=Number,...} list (numbers only, not expressions) to a stamped block.
         *
         * @return false after reporting the first field that names no param or fails to parse
         */
        private static boolean override(CommandContext context, ConstructEntityDefinition definition,
                                        float[] params, String authored)
        {
            for (String field : authored.split(","))
            {
                String entry = field.trim();
                if (entry.isEmpty()) continue;

                int split = entry.indexOf('=');
                if (split <= 0)
                {
                    context.sendMessage(Message.raw("'" + entry + "' is not a Name=Number pair."));
                    return false;
                }

                String name = entry.substring(0, split).trim();
                int slot = definition.paramSlot(name);
                if (slot < 0 || slot >= params.length)
                {
                    context.sendMessage(Message.raw("'" + name + "' is not a param of construct '"
                        + definition.id() + "'."));
                    return false;
                }

                try
                {
                    params[slot] = Float.parseFloat(entry.substring(split + 1).trim());
                }
                catch (NumberFormatException e)
                {
                    context.sendMessage(Message.raw("'" + name + "' needs a number, not '"
                        + entry.substring(split + 1).trim() + "'."));
                    return false;
                }
            }
            return true;
        }

        private static String describe(ConstructEntityDefinition definition)
        {
            StringBuilder out = new StringBuilder();
            AreaDefinition area = definition.area();
            if (area != null) out.append(" — area ").append(area.name());

            StructureDefinition structure = definition.structure();
            if (structure != null)
            {
                out.append(out.isEmpty() ? " — " : ", ");
                out.append(structure.figureCount()).append(" figure(s), Restore ")
                   .append(restoreName(structure.restore()));
            }
            return out.toString();
        }

        private static String restoreName(byte restore)
        {
            return switch (restore)
            {
                case StructureDefinition.RESTORE_SAVED -> "Saved";
                case StructureDefinition.RESTORE_NEVER -> "Never";
                default -> "OnEnd";
            };
        }
    }

    public static final class ListCommand extends AbstractPlayerCommand
    {
        public ListCommand() {
            super("constructs", "List the constructs standing in your world");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            List<String> lines = new ArrayList<>();

            store.forEachChunk(Archetype.of(ConstructEntity.getComponentType()), (chunk, commands) ->
            {
                for (int i = 0; i < chunk.size(); i++)
                {
                    ConstructEntity construct = chunk.getComponent(i, ConstructEntity.getComponentType());
                    if (construct == null) continue;

                    ConstructEntityDefinition definition = ConstructEntityRegistry.of(construct.def);
                    StringBuilder line = new StringBuilder();
                    line.append(definition != null ? definition.id() : "<unknown>");
                    if (construct.ended) line.append(" [ended]");

                    Structure structure = chunk.getComponent(i, Structure.getComponentType());
                    if (structure != null)
                    {
                        line.append(" structure=").append(phaseName(structure.phase))
                            .append(" ledger=").append(structure.ledger.rows());
                    }

                    Area area = chunk.getComponent(i, Area.getComponentType());
                    if (area != null) line.append(" occupants=").append(area.occupants.size());

                    lines.add(line.toString());
                }
            });

            if (lines.isEmpty())
            {
                context.sendMessage(Message.raw("Nothing is standing."));
                return;
            }
            for (String line : lines)
                context.sendMessage(Message.raw(line));
        }

        private static String phaseName(byte phase)
        {
            return switch (phase)
            {
                case Structure.HELD -> "held";
                case Structure.CLEARING -> "clearing";
                case Structure.RAZING -> "razing";
                case Structure.DONE -> "done";
                default -> "building";
            };
        }
    }

    /**
     * Removes every construct in the world via {@code removeEntity}, so each structure's removal hook
     * restores its blocks.
     */
    public static final class ClearCommand extends AbstractPlayerCommand
    {
        public ClearCommand() {
            super("despawn", "Remove every construct in your world, restoring what they replaced");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            List<Ref<EntityStore>> found = new ArrayList<>();

            // Collect first: removing mid-walk would mutate the archetypes being walked.
            store.forEachChunk(Archetype.of(ConstructEntity.getComponentType()), (chunk, commands) ->
            {
                for (int i = 0; i < chunk.size(); i++)
                    found.add(chunk.getReferenceTo(i));
            });

            for (Ref<EntityStore> construct : found)
            {
                if (construct.isValid()) store.removeEntity(construct, RemoveReason.REMOVE);
            }

            context.sendMessage(Message.raw("Removed " + found.size() + " construct(s)."));
        }
    }
}
