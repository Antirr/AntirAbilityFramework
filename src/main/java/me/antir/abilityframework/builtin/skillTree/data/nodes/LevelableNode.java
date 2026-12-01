package me.antir.abilityframework.builtin.skillTree.data.nodes;

import com.hypixel.hytale.codec.ExtraInfo;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.skillTree.data.effect.ISkillNodeEffect;
import org.bson.BsonDocument;
import org.bson.BsonString;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * A node bought repeatedly, each rank with its own price, gates and effect. Registered as
 * {@code "Levelable"}. Only this kind carries the array — a plain {@link SimpleNode} pays
 * nothing for the existence of ranks.
 *
 * <p>Extends the plain node rather than sitting beside an abstract base: a levelable node IS a
 * node that gained extra ranks, and with no {@code Levels} authored it degrades to exactly the
 * base behaviour (its inherited {@code Cost}/{@code Effect} become rank 1).
 *
 * <pre>
 * {
 *   "Type": "Levelable",
 *   "DisplayName": "Reinforcement",
 *   "Levels": [
 *     { "Cost": 0, "Effect": { "Type": "StatBonus", ... } },
 *     { "Cost": 2, "Requirements": [ { "Type": "Attribute", "Attribute": "Speed", "AtLeast": 15 } ],
 *       "Effect": { "Type": "StatBonus", ... } }
 *   ]
 * }
 * </pre>
 */
public class LevelableNode extends SimpleNode
{
    private NodeLevel[] levels;

    /** Null when no "Levels" was authored — the node then behaves exactly as its base. */
    @Nullable
    public NodeLevel[] getLevels() {
        return levels;
    }

    private boolean hasLevels() {
        return levels != null && levels.length > 0;
    }

    /** 1-based; out-of-range clamps rather than throwing, since a stored rank can outrun a data edit. */
    public NodeLevel getLevel(int oneBasedLevel)
    {
        int i = Math.max(1, Math.min(oneBasedLevel, levels.length)) - 1;
        return levels[i];
    }

    @Override
    public int getMaxLevel() {
        return hasLevels() ? levels.length : 1;
    }

    @Override
    public int costFor(int level) {
        return hasLevels() ? getLevel(level).getCost() : super.costFor(level);
    }

    @Override
    public IRequirement[] requirementsFor(int level) {
        return hasLevels() ? getLevel(level).getRequirements() : super.requirementsFor(level);
    }

    @Override
    public ISkillNodeEffect[] effectsFor(int level) {
        return hasLevels() ? getLevel(level).getEffects() : super.effectsFor(level);
    }

    public static LevelableNode decode(BsonDocument doc, ExtraInfo extraInfo)
    {
        LevelableNode node = new LevelableNode();
        node.decodeShared(doc, extraInfo);
        node.decodeBaseRank(doc, extraInfo);

        BsonValue v = doc.get("Levels");
        if (v != null && v.isArray())
        {
            List<NodeLevel> parsed = new ArrayList<>();
            for (BsonValue entry : v.asArray())
                if (entry != null && entry.isDocument()) parsed.add(NodeLevel.decode(entry.asDocument(), extraInfo));

            if (!parsed.isEmpty()) node.levels = parsed.toArray(new NodeLevel[0]);
        }
        return node;
    }

    @Override
    public void encodeTo(BsonDocument doc, ExtraInfo extraInfo)
    {
        super.encodeTo(doc, extraInfo);
        doc.put("Type", new BsonString("Levelable"));
    }
}
