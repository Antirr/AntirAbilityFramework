package me.antir.abilityframework.builtin.skillTree.components;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.skillTree.SkillTreesModule;

import javax.annotation.Nullable;
import java.util.*;

public class SkillTreeComponent implements Component<EntityStore>
{
    public static final BuilderCodec<SkillTreeComponent> CODEC;

    private int skillPoints = 0;
    private int innatePoints = 0;

    // Tracks which nodes the player has purchased: "treeId:nodeIndex"
    private Set<String> unlockedNodeIds = new HashSet<>();

    // Ordered list of tree IDs this player has access to (insertion order = display priority)
    private List<String> grantedTreeIds = new ArrayList<>();

    // Nodes whose "requirements met" notice has already been shown: "treeId:nodeIndex"
    private Set<String> announcedNodeIds = new HashSet<>();

    /**
     * Rank held on LEVELLED nodes, "treeId:nodeIndex" → level. Deliberately separate from
     * unlockedNodeIds rather than replacing it: membership of that set still means "owns at least
     * rank 1", so every existing save, and every caller that only asks "is it unlocked", keeps
     * working untouched. Absent here with membership there means rank 1.
     */
    private Map<String, Integer> nodeLevels = new HashMap<>();

    public static ComponentType<EntityStore, SkillTreeComponent> getComponentType() {
        return SkillTreesModule.getSkillTreeComponentType();
    }

    public SkillTreeComponent() {}

    // --- Skill Points ---

    public int getSkillPoints(String treeId)
    {
        if (treeId == null) return 0;
        if (isInnateTree(treeId)) return innatePoints;
        return skillPoints;
    }

    public void spendSkillPoint(String treeId) {
        spendSkillPoints(treeId, 1);
    }

    public void spendSkillPoints(String treeId, int amount)
    {
        if (treeId == null || amount <= 0) return;
        if (isInnateTree(treeId)) innatePoints = Math.max(0, innatePoints - amount);
        else skillPoints = Math.max(0, skillPoints - amount);
    }

    public void grantSkillPoints(String treeId, int amount)
    {
        if (treeId == null || amount <= 0) return;
        if (isInnateTree(treeId)) innatePoints += amount;
        else skillPoints += amount;
    }

    public void resetSkillPoints()
    {
        skillPoints = 0;
        innatePoints = 0;
    }

    public int getSkillPointsPool() { return skillPoints; }
    public void setSkillPointsPool(int value) { this.skillPoints = Math.max(0, value); }
    public int getInnatePointsPool() { return innatePoints; }
    public void setInnatePointsPool(int value) { this.innatePoints = Math.max(0, value); }

    public static boolean isInnateTree(String treeId) {
        return "Innate".equals(treeId) || (treeId != null && treeId.startsWith("Innate_"));
    }

    // --- Pools by name ---
    // The tree normally decides which pool a purchase draws from, but a NODE may override it, so the
    // pool has to be addressable on its own. That is what lets an innate tree's head be bought with
    // ordinary skill points while everything under it still costs innate points.
    public static final String POOL_SKILL = "Skill";
    public static final String POOL_INNATE = "Innate";

    /** The pool a tree draws from unless one of its nodes says otherwise. */
    public static String poolFor(String treeId) {
        return isInnateTree(treeId) ? POOL_INNATE : POOL_SKILL;
    }

    /** Anything not recognised as the innate pool is the ordinary skill pool. */
    public static String normalisePool(String pool) {
        return POOL_INNATE.equalsIgnoreCase(pool) || "IP".equalsIgnoreCase(pool) ? POOL_INNATE : POOL_SKILL;
    }

    public int getPointsIn(String pool) {
        return POOL_INNATE.equals(pool) ? innatePoints : skillPoints;
    }

    public void spendPointsIn(String pool, int amount)
    {
        if (amount <= 0) return;
        if (POOL_INNATE.equals(pool)) innatePoints = Math.max(0, innatePoints - amount);
        else skillPoints = Math.max(0, skillPoints - amount);
    }

    public void grantPointsIn(String pool, int amount)
    {
        if (amount <= 0) return;
        if (POOL_INNATE.equals(pool)) innatePoints += amount;
        else skillPoints += amount;
    }

    // --- Node Unlock Tracking ---

    public void unlockNode(String treeId, int nodeIndex) {
        unlockedNodeIds.add(treeId + ":" + nodeIndex);
    }

    public boolean isNodeUnlocked(String treeId, int nodeIndex) {
        return unlockedNodeIds.contains(treeId + ":" + nodeIndex);
    }

    public Set<String> getUnlockedNodeIds() { return unlockedNodeIds; }

    public void clearUnlockedNodes() { unlockedNodeIds.clear(); }

    // --- Granted Trees ---

    public void grantTree(String treeId)
    {
        if (treeId != null && !grantedTreeIds.contains(treeId))
            grantedTreeIds.add(treeId);
    }

    public void revokeTree(String treeId)
    {
        if (treeId == null) return;
        grantedTreeIds.remove(treeId);
        String prefix = treeId + ":";
        unlockedNodeIds.removeIf(key -> key.startsWith(prefix));
        // Ranks and announcements are per-node state too; leaving them behind would resurrect a
        // stale rank (and suppress the notice) if the tree were ever granted again.
        nodeLevels.keySet().removeIf(key -> key.startsWith(prefix));
        announcedNodeIds.removeIf(key -> key.startsWith(prefix));
    }

    public boolean hasTree(String treeId) {
        return grantedTreeIds.contains(treeId);
    }

    public List<String> getGrantedTreeIds() { return grantedTreeIds; }

    // --- Requirement announcements ---

    /**
     * Records that the "requirements met" notice for a node has been shown. Persisted because the
     * sweep re-runs on every attribute change and ability level-up — without this the player would
     * be told about the same node on every stat point they spend.
     *
     * @return true if this call was the first announcement (i.e. the caller should notify).
     */
    public boolean markAnnounced(String treeId, int nodeIndex) {
        return announcedNodeIds.add(treeId + ":" + nodeIndex);
    }

    public boolean isAnnounced(String treeId, int nodeIndex) {
        return announcedNodeIds.contains(treeId + ":" + nodeIndex);
    }

    public Set<String> getAnnouncedNodeIds() { return announcedNodeIds; }

    // --- Node levels ---

    /** Rank currently held: 0 when the node is not owned at all, else 1..maxLevel. */
    public int getNodeLevel(String treeId, int nodeIndex)
    {
        String key = treeId + ":" + nodeIndex;
        if (!unlockedNodeIds.contains(key)) return 0;
        Integer level = nodeLevels.get(key);
        return level != null ? level : 1;
    }

    /** Records a rank; level &lt;= 0 is ignored (nodes are never un-bought). */
    public void setNodeLevel(String treeId, int nodeIndex, int level)
    {
        if (level <= 0) return;
        String key = treeId + ":" + nodeIndex;
        unlockedNodeIds.add(key);
        // Rank 1 is implied by set membership, so only store the exceptions.
        if (level > 1) nodeLevels.put(key, level);
        else nodeLevels.remove(key);
    }

    public void clearAnnounced() { announcedNodeIds.clear(); }

    /** Forgets one node's announcement, so a levelled node can announce its next rank. */
    public void clearAnnounced(String treeId, int nodeIndex) {
        announcedNodeIds.remove(treeId + ":" + nodeIndex);
    }

    // --- Component ---

    @Nullable
    @Override
    public Component<EntityStore> clone()
    {
        SkillTreeComponent copy = new SkillTreeComponent();
        copy.skillPoints = this.skillPoints;
        copy.innatePoints = this.innatePoints;
        copy.unlockedNodeIds = new HashSet<>(this.unlockedNodeIds);
        copy.grantedTreeIds = new ArrayList<>(this.grantedTreeIds);
        copy.announcedNodeIds = new HashSet<>(this.announcedNodeIds);
        copy.nodeLevels = new HashMap<>(this.nodeLevels);
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(SkillTreeComponent.class, SkillTreeComponent::new)
                .append(new KeyedCodec<>("SkillPoints", Codec.INTEGER), (comp, value, info) -> {
                    comp.skillPoints = value != null ? value : 0;
                }, (comp, info) -> comp.skillPoints).add()
                .append(new KeyedCodec<>("InnatePoints", Codec.INTEGER), (comp, value, info) -> {
                    comp.innatePoints = value != null ? value : 0;
                }, (comp, info) -> comp.innatePoints).add()
                .append(new KeyedCodec<>("UnlockedNodeIds", Codec.STRING_ARRAY), (comp, value, info) -> {
                    comp.unlockedNodeIds = new HashSet<>();
                    if (value != null)
                    {
                        comp.unlockedNodeIds.addAll(Arrays.asList(value));
                    }
                }, (comp, info) -> comp.unlockedNodeIds.toArray(new String[0])).add()
                .append(new KeyedCodec<>("GrantedTreeIds", Codec.STRING_ARRAY), (comp, value, info) -> {
                    comp.grantedTreeIds = new ArrayList<>();
                    if (value != null)
                    {
                        comp.grantedTreeIds.addAll(Arrays.asList(value));
                    }
                }, (comp, info) -> comp.grantedTreeIds.toArray(new String[0])).add()
                .append(new KeyedCodec<>("AnnouncedNodeIds", Codec.STRING_ARRAY), (comp, value, info) -> {
                    comp.announcedNodeIds = new HashSet<>();
                    if (value != null)
                    {
                        comp.announcedNodeIds.addAll(Arrays.asList(value));
                    }
                }, (comp, info) -> comp.announcedNodeIds.toArray(new String[0])).add()
                // Encoded as "treeId:nodeIndex=level" strings so the whole component stays a set of
                // string arrays — no new codec shape, and an unparsable entry just drops to rank 1.
                .append(new KeyedCodec<>("NodeLevels", Codec.STRING_ARRAY), (comp, value, info) -> {
                    comp.nodeLevels = new HashMap<>();
                    if (value != null)
                    {
                        for (String entry : value)
                        {
                            int eq = entry.lastIndexOf('=');
                            if (eq <= 0) continue;
                            try { comp.nodeLevels.put(entry.substring(0, eq), Integer.parseInt(entry.substring(eq + 1))); }
                            catch (NumberFormatException ignored) {}
                        }
                    }
                }, (comp, info) -> {
                    String[] out = new String[comp.nodeLevels.size()];
                    int i = 0;
                    for (Map.Entry<String, Integer> e : comp.nodeLevels.entrySet())
                        out[i++] = e.getKey() + "=" + e.getValue();
                    return out;
                }).add()
                .build();
    }
}
