package me.antir.abilityframework.builtin.ability.data.mod;

import me.antir.abilityframework.builtin.ability.data.asset.AbilityModAsset;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;

/**
 * One compiled mod: targets, priority, and the patch document it merges. An immutable flyweight held
 * by {@code ModRegistry}; entities hold only its index. The patch stays a document until a
 * {@code VariantRegistry} merge compiles the merged body.
 */
public final class AbilityMod
{
    /** Applied in ascending order, so a higher number is merged last and its keys win. */
    public static final int DEFAULT_PRIORITY = 0;

    private final String id;
    private final int index;
    private final int priority;
    private final ModTargets targets;
    private final BsonDocument patch;

    private final Stacking stacking;

    /** Whether the patch mentions a {@code %Token%}; if not, it merges as-is with no copy. */
    private final boolean templated;

    private final String displayName;
    private final String description;

    /**
     * Whether the patch mentions a gesture {@code Interaction} or a {@code Leveling} block. Those
     * tables are installed at the end of the asset compile, so such variants must be built during
     * load ({@code VariantRegistry#warm}), not lazily on cast.
     */
    private final boolean declaresLoadTimeState;

    private AbilityMod(String id, int index, int priority, ModTargets targets, BsonDocument patch,
                       Stacking stacking, String displayName, String description, boolean declaresLoadTimeState)
    {
        this.id = id;
        this.index = index;
        this.priority = priority;
        this.targets = targets;
        this.patch = patch;
        this.stacking = stacking;
        this.templated = Stacking.isTemplated(patch);
        this.displayName = displayName;
        this.description = description;
        this.declaresLoadTimeState = declaresLoadTimeState;
    }

    // ======================== AUTHORING ========================
    /**
     * Reads one mod file. Returns null when it declares nothing usable, having said why.
     *
     * @param errors diagnostics, reported against the file by the caller
     */
    @Nullable
    public static AbilityMod compile(AbilityModAsset asset, int index, List<String> errors)
    {
        BsonDocument body = asset.getBody();
        BsonDocument patch = Bson.doc(body, "Patch");
        if (patch == null || patch.isEmpty())
        {
            errors.add("declares no Patch, so it would change nothing");
            return null;
        }

        // Unlocks.install publishes its watcher table once at load, so a patched-in gate could never open.
        if (mentions(patch, "Unlock"))
        {
            errors.add("Patch: a mod cannot introduce an Unlock — its gate would be watched by nothing"
                + " and the move could never open. Declare the Unlock on the ability itself, or grant"
                + " this mod at the moment the gate would have opened");
            return null;
        }

        ModTargets targets = ModTargets.compile(Bson.get(body, "Targets"), errors);
        if (targets.isEmpty()) return null;

        Stacking stacking = Stacking.compile(Bson.get(body, "Stacking"), errors);
        if (!stacking.validate(patch, errors)) return null;

        return new AbilityMod(asset.getId(), index, Bson.i(body, "Priority", DEFAULT_PRIORITY),
            targets, patch, stacking, asset.getDisplayName(), asset.getDescription(),
            mentions(patch, "Interaction") || mentions(patch, "Leveling"));
    }

    /** Whether a key appears anywhere in the document, at any depth. Blunt: false positives are cheap. */
    private static boolean mentions(@Nullable BsonValue value, String key) {
        return Stacking.anyMatch(value, false, key::equals, text -> false);
    }

    // ======================== READING ========================
    public String id() {
        return this.id;
    }

    /** The interned index. Never persist it. */
    public int index() {
        return this.index;
    }

    public int priority() {
        return this.priority;
    }

    public ModTargets targets() {
        return this.targets;
    }

    /** The patch as authored, tokens unsubstituted. */
    public BsonDocument patch() {
        return this.patch;
    }

    /** The patch at this stack count; the shared document itself when it has no tokens. */
    public BsonDocument patch(int stacks) {
        return this.templated ? this.stacking.expand(this.patch, stacks) : this.patch;
    }

    public int maxStacks() {
        return this.stacking.max();
    }

    public boolean stacks() {
        return this.stacking.max() > 1;
    }

    public int clampStacks(int stacks) {
        return this.stacking.clamp(stacks);
    }

    public String displayName() {
        return this.displayName;
    }

    /** The display name at this count, e.g. {@code Empowered Strikes III}. */
    public String displayName(int stacks) {
        return this.displayName + this.stacking.suffix(stacks);
    }

    public String description() {
        return this.description;
    }

    public boolean declaresLoadTimeState() {
        return this.declaresLoadTimeState;
    }

    @Override
    public String toString()
    {
        return "AbilityMod{" + this.id + " -> " + this.targets + ", priority " + this.priority
            + (this.stacking.isEmpty() ? "" : ", " + this.stacking) + "}";
    }
}
