package me.antir.abilityframework.builtin.skillTree.data.nodes;

import com.hypixel.hytale.codec.ExtraInfo;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.skillTree.data.SkillTreeData;
import me.antir.abilityframework.builtin.skillTree.data.effect.ISkillNodeEffect;
import org.bson.BsonArray;
import org.bson.BsonBoolean;
import org.bson.BsonDocument;
import org.bson.BsonInt32;
import org.bson.BsonString;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * The ordinary node: one price, one set of effects, bought once. This is the kind used when a node
 * declares no {@code "Type"}, and the base other kinds build on.
 *
 * <pre>
 * {
 *   "Id":          "Infinity",
 *   "DisplayName": "Infinity",
 *   "ParentNode":  "Limitless",
 *   "Cost":        10,
 *   "Unlocked":    false,
 *   "Effect":      { "Type": "AbilityUnlock", "AbilityId": "Infinity" }
 * }
 *
 * // Two prerequisites: both lines are drawn, and both must be owned.
 * {
 *   "Id":          "Void_Burst",
 *   "ParentNodes": [ "Pull_Orb", "Push_Orb" ],
 *   "Cost":        4
 * }
 * </pre>
 *
 * <p>Index and position fields are computed by {@link SkillTreeData#register} through the setters
 * on {@link ISkillNode} and never appear in JSON. Effects are a NESTED object (or an
 * {@code "Effects"} array); the old inline form — the effect's own {@code Type} sitting on the node
 * document — is gone, which is what freed {@code Type} for the node's kind.
 *
 * <p>Answers every rank query as rank 1, ignoring the argument, so callers never need to ask what
 * kind of node they are holding.
 */
public class SimpleNode implements ISkillNode
{
    private static final String[] NO_PARENTS = new String[0];
    private static final int[] NO_PARENT_INDICES = new int[0];

    private String id;
    private String displayName;
    private String[] parentNames = NO_PARENTS;
    private ParentMode parentMode = ParentMode.ALL;
    private int cost = 1;
    private boolean startUnlocked;
    private String description;
    private String iconPath;
    private int row = -1;
    private int column = -1;
    private ISkillNodeEffect[] effects = SkillNodes.NO_EFFECTS;
    private IRequirement[] requirements = SkillNodes.NO_REQUIREMENTS;
    private boolean hideRequirements;
    private boolean hideLockedRanks;
    private String pointPool = "";

    // Transient — computed by SkillTreeData.register(), never in JSON
    private int nodeIndex = -1;
    private int[] parentIndices = NO_PARENT_INDICES;
    private int uiX;
    private int uiY;
    private int[] childIndices = new int[0];

    public SimpleNode() {}

    /** Factory for the plain node kind. */
    public static SimpleNode decodeSimple(BsonDocument doc, ExtraInfo extraInfo)
    {
        SimpleNode node = new SimpleNode();
        node.decodeShared(doc, extraInfo);
        node.decodeBaseRank(doc, extraInfo);
        return node;
    }

    // ======================== IDENTITY / LAYOUT ========================
    /** The authored id, or the display name when none was given — never null for a usable node. */
    @Override
    @Nullable
    public String getId() {
        return id != null && !id.isEmpty() ? id : displayName;
    }

    @Override
    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String[] getParentNames() {
        return parentNames;
    }

    @Override
    public ParentMode getParentMode() {
        return parentMode;
    }

    @Override
    public String getDescription() {
        return description;
    }

    @Override
    @Nullable
    public String getIconPath() {
        return iconPath;
    }

    @Override
    public int getNodeIndex() {
        return nodeIndex;
    }

    @Override
    public int[] getParentIndices() {
        return parentIndices;
    }

    @Override
    public int getRow() {
        return row;
    }

    @Override
    public int getColumn() {
        return column;
    }

    @Override
    public int[] getChildIndices() {
        return childIndices;
    }

    @Override
    public boolean isStartUnlocked() {
        return startUnlocked;
    }

    @Override
    public int getUiX() {
        return uiX;
    }

    @Override
    public int getUiY() {
        return uiY;
    }

    public boolean hasParent() {
        return parentIndices.length > 0;
    }

    @Override
    public boolean isRoot() {
        return parentIndices.length == 0;
    }

    @Override
    public boolean isLeaf() {
        return childIndices.length == 0;
    }

    // ======================== REGISTRATION WRITE-BACK ========================
    @Override
    public void setNodeIndex(int nodeIndex) {
        this.nodeIndex = nodeIndex;
    }

    @Override
    public void setParentIndices(int[] parentIndices) {
        this.parentIndices = parentIndices != null ? parentIndices : NO_PARENT_INDICES;
    }

    @Override
    public void setChildIndices(int[] childIndices) {
        this.childIndices = childIndices != null ? childIndices : new int[0];
    }

    @Override
    public void setStartUnlocked(boolean startUnlocked) {
        this.startUnlocked = startUnlocked;
    }

    @Override
    public void setUiPosition(int uiX, int uiY)
    {
        this.uiX = uiX;
        this.uiY = uiY;
    }

    // ======================== GATING ========================
    /** Extra gates that must ALL be met before this node may be bought (empty = parent rule only). */
    @Override
    public IRequirement[] getRequirements() {
        return requirements;
    }

    public boolean hasRequirements() {
        return requirements.length > 0;
    }

    /** True when the UI should NOT spell out which requirements are still unmet. */
    @Override
    public boolean isHideRequirements() {
        return hideRequirements;
    }

    /** True when ranks the player cannot yet reach should not be drawn at all. */
    @Override
    public boolean isHideLockedRanks() {
        return hideLockedRanks;
    }

    /** Point pool override, or empty for the tree's own. */
    @Override
    public String getPointPool() {
        return pointPool;
    }

    // ======================== RANKS ========================
    public int getCost() {
        return cost;
    }

    public ISkillNodeEffect[] getEffects() {
        return effects;
    }

    @Override
    public int getMaxLevel() {
        return 1;
    }

    @Override
    public int costFor(int level) {
        return cost;
    }

    @Override
    public IRequirement[] requirementsFor(int level) {
        return SkillNodes.NO_REQUIREMENTS;
    }

    @Override
    public ISkillNodeEffect[] effectsFor(int level) {
        return effects;
    }

    // ======================== CODEC HELPERS ========================
    /** Reads {@code Cost} and the effects — the base rank. Split out so a kind can reuse it. */
    protected void decodeBaseRank(BsonDocument doc, ExtraInfo extraInfo)
    {
        BsonValue v = doc.get("Cost");
        if (v != null && v.isInt32()) cost = v.asInt32().getValue();
        effects = SkillNodes.decodeEffects(doc, extraInfo);
    }

    /** Reads the fields every node kind shares; a factory calls this before its own decoding. */
    protected void decodeShared(BsonDocument doc, ExtraInfo extraInfo)
    {
        BsonValue v = doc.get("Id");
        if (v != null && v.isString()) id = v.asString().getValue();

        v = doc.get("DisplayName");
        if (v != null && v.isString()) displayName = v.asString().getValue();

        // Parents by name — one or many. Both keys are read so a tree can mix the shorthand with
        // the list form without the author having to remember which one this node uses.
        List<String> names = new ArrayList<>(2);
        v = doc.get("ParentNode");
        if (v != null && v.isString()) names.add(v.asString().getValue());

        v = doc.get("ParentNodes");
        if (v != null && v.isArray())
        {
            for (BsonValue entry : v.asArray())
                if (entry != null && entry.isString()) names.add(entry.asString().getValue());
        }
        if (!names.isEmpty()) parentNames = names.toArray(new String[0]);

        // ...and by index, which register() leaves alone rather than re-resolving.
        List<Integer> indices = new ArrayList<>(2);
        v = doc.get("ParentIndex");
        if (v != null && v.isInt32() && v.asInt32().getValue() >= 0) indices.add(v.asInt32().getValue());

        v = doc.get("ParentIndices");
        if (v != null && v.isArray())
        {
            for (BsonValue entry : v.asArray())
                if (entry != null && entry.isInt32() && entry.asInt32().getValue() >= 0) indices.add(entry.asInt32().getValue());
        }
        if (!indices.isEmpty())
        {
            parentIndices = new int[indices.size()];
            for (int i = 0; i < parentIndices.length; i++) parentIndices[i] = indices.get(i);
        }

        v = doc.get("ParentMode");
        if (v != null && v.isString() && "Any".equalsIgnoreCase(v.asString().getValue())) parentMode = ParentMode.ANY;

        v = doc.get("Row");
        if (v != null && v.isInt32()) row = v.asInt32().getValue();

        v = doc.get("Column");
        if (v != null && v.isInt32()) column = v.asInt32().getValue();

        v = doc.get("Unlocked");
        if (v != null && v.isBoolean()) startUnlocked = v.asBoolean().getValue();

        v = doc.get("Description");
        if (v != null && v.isString()) description = v.asString().getValue();

        v = doc.get("IconPath");
        if (v != null && v.isString()) iconPath = v.asString().getValue();

        requirements = SkillNodes.decodeRequirements(doc.get("Requirements"), extraInfo);

        v = doc.get("HideRequirements");
        if (v != null && v.isBoolean()) hideRequirements = v.asBoolean().getValue();

        v = doc.get("HideLockedRanks");
        if (v != null && v.isBoolean()) hideLockedRanks = v.asBoolean().getValue();

        v = doc.get("Points");
        if (v != null && v.isString()) pointPool = v.asString().getValue();
    }

    /** Writes this node back out; a kind overrides to add its own fields. */
    public void encodeTo(BsonDocument doc, ExtraInfo extraInfo)
    {
        if (id != null) doc.put("Id", new BsonString(id));
        if (displayName != null) doc.put("DisplayName", new BsonString(displayName));
        if (parentNames.length == 1)
        {
            doc.put("ParentNode", new BsonString(parentNames[0]));
        }
        else if (parentNames.length > 1)
        {
            BsonArray parents = new BsonArray();
            for (String name : parentNames) parents.add(new BsonString(name));
            doc.put("ParentNodes", parents);
        }
        if (parentMode == ParentMode.ANY) doc.put("ParentMode", new BsonString("Any"));
        if (row >= 0) doc.put("Row", new BsonInt32(row));
        if (column >= 0) doc.put("Column", new BsonInt32(column));
        if (startUnlocked) doc.put("Unlocked", BsonBoolean.TRUE);
        if (description != null) doc.put("Description", new BsonString(description));
        if (iconPath != null) doc.put("IconPath", new BsonString(iconPath));
        doc.put("Cost", new BsonInt32(cost));

        // Nested, mirroring decode — the old flattening wrote a shape decode no longer reads.
        if (effects.length == 1)
        {
            doc.put("Effect", ISkillNodeEffect.CODEC.encode(effects[0], extraInfo));
        }
        else if (effects.length > 1)
        {
            BsonArray array = new BsonArray();
            for (ISkillNodeEffect effect : effects)
                array.add(ISkillNodeEffect.CODEC.encode(effect, extraInfo));

            doc.put("Effects", array);
        }
    }
}
