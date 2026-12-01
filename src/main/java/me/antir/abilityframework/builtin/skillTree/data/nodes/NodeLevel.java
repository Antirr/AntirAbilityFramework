package me.antir.abilityframework.builtin.skillTree.data.nodes;

import com.hypixel.hytale.codec.ExtraInfo;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.skillTree.data.effect.ISkillNodeEffect;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * One rank of a {@link LevelableNode}: its own price, its own extra gates, and its own effects.
 *
 * <p>Ranks STACK — buying rank 2 applies rank 2's effects on top of rank 1's rather than replacing
 * them. {@link ISkillNodeEffect} has no removal operation outside a whole-tree revoke, so a replace
 * mode cannot be expressed honestly; author each rank as the increment it adds.
 *
 * <pre>
 * "Levels": [
 *   { "Cost": 0, "Effect": { "Type": "StatBonus", ... } },
 *   { "Cost": 2, "Requirements": [ { "Type": "Attribute", "Attribute": "Speed", "AtLeast": 15 } ],
 *     "Effects": [ { "Type": "StatBonus", ... }, { "Type": "AbilityUnlock", ... } ] }
 * ]
 * </pre>
 */
public class NodeLevel
{
    private int cost = 1;
    private String description;
    private IRequirement[] requirements = SkillNodes.NO_REQUIREMENTS;
    private ISkillNodeEffect[] effects = SkillNodes.NO_EFFECTS;

    public int getCost() { return cost; }

    @Nullable public String getDescription() { return description; }

    public IRequirement[] getRequirements() { return requirements; }

    public ISkillNodeEffect[] getEffects() { return effects; }

    public static NodeLevel decode(BsonDocument doc, ExtraInfo extraInfo)
    {
        NodeLevel level = new NodeLevel();

        BsonValue v = doc.get("Cost");
        if (v != null && v.isInt32()) level.cost = v.asInt32().getValue();

        v = doc.get("Description");
        if (v != null && v.isString()) level.description = v.asString().getValue();

        level.requirements = SkillNodes.decodeRequirements(doc.get("Requirements"), extraInfo);
        level.effects = SkillNodes.decodeEffects(doc, extraInfo);
        return level;
    }
}
