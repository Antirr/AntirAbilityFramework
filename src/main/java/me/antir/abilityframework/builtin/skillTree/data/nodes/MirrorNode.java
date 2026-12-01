package me.antir.abilityframework.builtin.skillTree.data.nodes;

import com.hypixel.hytale.codec.ExtraInfo;
import org.bson.BsonDocument;
import org.bson.BsonInt32;
import org.bson.BsonString;
import org.bson.BsonValue;

/**
 * A node that shows a rank it does not own: its level MIRRORS something the player earns elsewhere
 * — an innate technique's mastery, a reputation, a season pass — instead of being bought with
 * points. Registered as {@code "Mirror"}.
 *
 * <p>It exists so a tree can be HEADED by the thing it belongs to. The nodes under it gate on it
 * with an ordinary {@code SkillNode} requirement, so "this branch opens at technique level 4" is
 * authored the same way as "this branch opens at Control rank 4" — the difference is only where the
 * number comes from.
 *
 * <pre>{@code
 * {
 *   "Id":        "Limitless",
 *   "Type":      "Mirror",
 *   "Source":    "InnateTechnique",
 *   "SourceId":  "Limitless",
 *   "MaxLevel":  10
 * }
 * }</pre>
 *
 * <p>Never purchasable: its cost is forced to 0 and {@link #isPurchasable()} is false, so neither
 * the buy button nor the auto-buy sweep will touch it. It carries no effects either — whatever
 * grants the underlying level is what applies them.
 */
public class MirrorNode extends SimpleNode
{
    private String source = "";
    private String sourceId = "";
    private int maxLevel = 1;

    @Override
    public String getRankSource() {
        return source.isEmpty() ? null : source;
    }

    @Override
    public String getRankSourceId() {
        return sourceId.isEmpty() ? getId() : sourceId;
    }

    @Override
    public boolean isPurchasable() {
        return false;
    }

    @Override
    public int getMaxLevel() {
        return Math.max(1, maxLevel);
    }

    @Override
    public int costFor(int level) {
        return 0;
    }

    public static MirrorNode decode(BsonDocument doc, ExtraInfo extraInfo)
    {
        MirrorNode node = new MirrorNode();
        node.decodeShared(doc, extraInfo);

        BsonValue v = doc.get("Source");
        if (v != null && v.isString()) node.source = v.asString().getValue();

        v = doc.get("SourceId");
        if (v != null && v.isString()) node.sourceId = v.asString().getValue();

        v = doc.get("MaxLevel");
        if (v != null && v.isInt32()) node.maxLevel = v.asInt32().getValue();

        return node;
    }

    @Override
    public void encodeTo(BsonDocument doc, ExtraInfo extraInfo)
    {
        super.encodeTo(doc, extraInfo);
        doc.put("Type", new BsonString("Mirror"));
        if (!source.isEmpty()) doc.put("Source", new BsonString(source));
        if (!sourceId.isEmpty()) doc.put("SourceId", new BsonString(sourceId));
        doc.put("MaxLevel", new BsonInt32(maxLevel));
    }
}
