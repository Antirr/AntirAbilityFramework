package me.antir.abilityframework.builtin.ability.data.registry;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.data.leveling.Leveling;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.program.MoveBinds;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockGates;
import me.antir.abilityframework.data.Tags;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The published table of compiled programs, installed wholesale on reload so readers never see a torn
 * table. A running cast holds its {@link Program} directly, so a reload cannot repoint it.
 */
public final class ProgramRegistry
{
    /** One ability's compiled moves. Move 0 is the top-level {@code Execute} when there is one. */
    public record Compiled(AbilityKey key, Program[] moves, String[] moveNames,
                           MoveBinds binds, AbilityStates states, UnlockGates gates, Leveling leveling)
    {
        /** Normalizes {@code leveling} so readers never null-check it. */
        public Compiled
        {
            leveling = Leveling.of(leveling);
        }

        public String abilityId() {
            return this.key.name();
        }

        public int abilityIndex() {
            return this.key.index();
        }

        @Nullable
        public Program move(int index) {
            return index >= 0 && index < this.moves.length ? this.moves[index] : null;
        }

        /**
         * The file's interned {@code Tags}, read off move 0 (every move compiles with the same set).
         * Never null.
         */
        public IntSet tags()
        {
            Program program = move(0);
            return program != null ? program.tags() : IntSets.EMPTY_SET;
        }

        public boolean hasTag(int tagIndex) {
            return tagIndex != Tags.UNKNOWN && tags().contains(tagIndex);
        }

        @Nullable
        public Program execute() {
            return move(0);
        }

        /**
         * Whether a button other than {@code input} binds a move worth keeping a loadout cursor for.
         * A {@link Program#chooserOnly() chooser-only} move (a stance wheel) does not count, so abilities
         * like Veil or a domain take an ordinary transient lease instead of staying selected.
         */
        public boolean bindsAnyOtherMove(int input)
        {
            MoveBinds table = this.binds;
            if (table == null || table.isEmpty()) return false;

            int rows = table.rowCount();
            for (int row = 0; row < rows; row++)
            {
                if (table.inputAt(row) == input) continue;

                Program program = move(table.moveAt(row));
                // A missing program is a compile failure; counted so it does not also change cursor behaviour.
                if (program == null || !program.chooserOnly()) return true;
            }
            return false;
        }

        /** Declaration index of a move, or -1. Field paths like {@code #Fire_Ball/Cast/Damage} resolve through it. */
        public int indexOf(@Nullable String moveName)
        {
            if (moveName == null) return -1;
            for (int i = 0; i < this.moveNames.length; i++)
            {
                if (this.moveNames[i].equals(moveName)) return i;
            }
            return -1;
        }
    }

    /**
     * Indexed by {@link AbilityKey#index()}: resolving a key is an array read. Null where the index
     * belongs to a construct, a marker, or an ability a reload removed.
     */
    private static volatile Compiled[] byIndex = new Compiled[0];

    /** Every installed entry, sorted by id; what {@link #ids()} and {@link #all()} walk. */
    private static volatile Compiled[] installed = new Compiled[0];

    /**
     * Asset epoch, bumped on every install and every other ability asset store reload. Per-entity
     * caches of asset-derived data (interned ability indices, which reassign on reload; loadout bars)
     * compare against it on use. One shared counter: an extra invalidation only costs a rebuild.
     */
    private static volatile int generation;

    private ProgramRegistry() {}

    /**
     * Tag index to every compiled ability carrying it, sorted; swapped together with {@link #byIndex}.
     * Built here because the asset store's tag index ignores raw-document abilities. Keyed on compiled
     * tags, so prefixes expand ({@code arcane.output.lapse} is listed under {@code arcane} too).
     */
    private static volatile Int2ObjectMap<AbilityKey[]> byTag = Int2ObjectMaps.emptyMap();

    /** Replaces the whole table. Load time only. */
    public static void install(List<Compiled> compiled)
    {
        Compiled[] table = new Compiled[AbilityKey.indexCount()];
        Int2ObjectMap<List<AbilityKey>> tagged = new Int2ObjectOpenHashMap<>();
        for (Compiled entry : compiled)
        {
            int index = entry.abilityIndex();
            if (index >= table.length) table = Arrays.copyOf(table, index + 1);
            table[index] = entry;
            for (IntIterator it = entry.tags().iterator(); it.hasNext(); )
                tagged.computeIfAbsent(it.nextInt(), k -> new ArrayList<>(4)).add(entry.key());
        }

        Int2ObjectMap<AbilityKey[]> frozen = new Int2ObjectOpenHashMap<>(tagged.size());
        for (Int2ObjectMap.Entry<List<AbilityKey>> entry : tagged.int2ObjectEntrySet())
        {
            List<AbilityKey> keys = entry.getValue();
            keys.sort(null);
            frozen.put(entry.getIntKey(), keys.toArray(AbilityKey.EMPTY_ARRAY));
        }

        List<Compiled> sorted = new ArrayList<>(compiled.size());
        for (Compiled entry : table)
        {
            if (entry != null) sorted.add(entry);
        }
        sorted.sort((a, b) -> a.key().compareTo(b.key()));

        byIndex = table;
        installed = sorted.toArray(new Compiled[0]);
        byTag = frozen;
        generation++;
    }

    // ======================== BY TAG ========================
    // Library-wide ("every ability in the game"); AbilityStorageComponent.forEachTagged asks what one
    // entity knows.
    /** Sorted, never null. The returned array is shared: do not write through it. */
    public static AbilityKey[] keysWithTag(int tagIndex) {
        return tagIndex == Tags.UNKNOWN ? AbilityKey.EMPTY_ARRAY : byTag.getOrDefault(tagIndex, AbilityKey.EMPTY_ARRAY);
    }

    /** Looks up without minting, so an unknown tag answers empty. */
    public static AbilityKey[] keysWithTag(@Nullable String tag) {
        return tag == null || tag.isEmpty() ? AbilityKey.EMPTY_ARRAY : keysWithTag(Tags.indexOf(tag));
    }

    /** {@link #keysWithTag(int)} by name, as a fresh array; for listings and load-time callers. */
    public static String[] idsWithTag(int tagIndex) {
        return AbilityKey.namesOf(keysWithTag(tagIndex));
    }

    public static String[] idsWithTag(@Nullable String tag) {
        return AbilityKey.namesOf(keysWithTag(tag));
    }

    /** Starts at 0 and the first install makes it 1, so a cache must start at -1 to read as stale. */
    public static int generation() {
        return generation;
    }

    /** For another ability asset store reloading without touching the program table. */
    public static void bumpGeneration()
    {
        generation++;
    }

    @Nullable
    public static Compiled of(@Nullable AbilityKey key) {
        return key == null ? null : of(key.index());
    }

    /** By interned index; the dispatch-path form for a caller holding {@code Program.abilityId()}. */
    @Nullable
    public static Compiled of(int abilityIndex)
    {
        Compiled[] table = byIndex;
        return abilityIndex >= 0 && abilityIndex < table.length ? table[abilityIndex] : null;
    }

    /** For an id from outside (a command, JSON, a caller API). Ignores case, like the key. */
    @Nullable
    public static Compiled of(@Nullable String abilityId) {
        return of(AbilityKey.find(abilityId));
    }

    public static int count() {
        return installed.length;
    }

    /** Every compiled ability, sorted by id. Shared: do not write through it. */
    public static Compiled[] all() {
        return installed;
    }

    /** The file's tags, ignoring per-entity mods (use {@code AbilityPrograms.of} for those). */
    public static IntSet tagsOf(@Nullable AbilityKey key)
    {
        Compiled compiled = of(key);
        return compiled != null ? compiled.tags() : IntSets.EMPTY_SET;
    }

    public static IntSet tagsOf(@Nullable String abilityId) {
        return tagsOf(AbilityKey.find(abilityId));
    }

    /** Fresh sorted list; for tab-completion and listings, not hot paths. */
    public static List<String> ids()
    {
        Compiled[] entries = installed;
        List<String> ids = new ArrayList<>(entries.length);
        for (Compiled entry : entries)
            ids.add(entry.abilityId());
        return ids;
    }
}
