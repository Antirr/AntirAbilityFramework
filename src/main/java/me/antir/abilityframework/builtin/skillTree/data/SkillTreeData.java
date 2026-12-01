package me.antir.abilityframework.builtin.skillTree.data;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.codec.AssetBuilderCodec;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementsCodec;
import me.antir.abilityframework.builtin.ability.data.unlock.Signals;
import me.antir.abilityframework.builtin.ability.data.unlock.requirements.AttributeRequirement;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;
import me.antir.abilityframework.builtin.skillTree.data.nodes.SkillNodes;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class SkillTreeData implements JsonAssetWithMap<String, DefaultAssetMap<String, SkillTreeData>>
{
    public static final AssetBuilderCodec<String, SkillTreeData> CODEC;

    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    // Must match the consuming page's node card size (ArcaneContent's SkillTreePage.NODE_W / NODE_H)
    static final int NODE_W = 88;
    static final int NODE_H = 74;

    private static final Map<String, SkillTreeData> TREE_REGISTRY = new LinkedHashMap<>();
    private static DefaultAssetMap<String, SkillTreeData> ASSET_MAP;

    public enum LayoutDirection { TOP_TO_BOTTOM, BOTTOM_TO_TOP, LEFT_TO_RIGHT, RIGHT_TO_LEFT }

    private static LayoutDirection parseLayoutDirection(String s)
    {
        if (s == null) return LayoutDirection.TOP_TO_BOTTOM;
        try { return LayoutDirection.valueOf(s.toUpperCase().replace(' ', '_')); }
        catch (IllegalArgumentException e) { return LayoutDirection.TOP_TO_BOTTOM; }
    }

    protected String id;
    protected AssetExtraInfo.Data data;

    private String displayName;
    private int nodeGapX = 10;
    private int nodeGapY = 20;
    private LayoutDirection layoutDirection = LayoutDirection.TOP_TO_BOTTOM;
    private int canvasWidth  = 790;
    private int canvasHeight = 460;
    private ISkillNode[] nodes = new ISkillNode[0];

    /**
     * Gates on the TREE, not on any node: a tree whose requirements fail is not the player's tree at
     * all and is not offered to them. This is the difference between "a branch you have not earned"
     * (a node gate, shown locked) and "a tree for a body you do not have" (hidden outright) — a
     * Heavenly Restriction tree has nothing to say to someone with cursed energy.
     */
    private IRequirement[] requirements = IRequirement.EMPTY_ARRAY;

    // Computed at register(): each entry is {parentNodeIndex, childNodeIndex}
    private int[][] edgePairs = new int[0][];

    /**
     * The signals any node's Requirements declared, so a change that touches none of them can skip
     * this tree's sweep entirely. {@link #watchesEverything} is the conservative escape hatch: a
     * requirement whose input nothing announces — a stat band, say — asks to be POLLED, and a tree
     * holding one cannot be filtered out of anything.
     *
     * <p>Names rather than interned ids, because the set is read by a sweep that has an attribute
     * index in hand and composes the name to ask; interning would put a second table between the
     * two for no gain at this size.
     */
    private final Set<String> watchedSignals = new HashSet<>();
    private boolean watchesEverything;

    public SkillTreeData() {}

    /**
     * Whether a change to the given entity-attribute index could affect any node's purchasability
     * in this tree. False means an attribute-change sweep can skip the tree outright.
     */
    public boolean watchesAttribute(int attributeIndex)
    {
        if (watchesEverything) return true;

        EntityAttributeType type = EntityAttributeType.get(attributeIndex);
        return type != null && watchedSignals.contains(
            Signals.of(AttributeRequirement.SIGNAL_KIND, type.getId()));
    }

    /**
     * Folds one gate array's declared signals into this tree's watch set.
     *
     * <p>There is no link pass any more: a gen-4 requirement is COMPILED, and everything a link
     * used to catch — a missing field, an unknown kind, a {@code SkillNode} with no tree — was
     * already reported against the authored path when the node decoded. What is left is the half
     * that is this tree's business rather than the requirement's: which changes could move an
     * answer inside it.
     */
    private void watchGates(IRequirement[] gates)
    {
        if (gates.length == 0) return;

        for (IRequirement gate : gates)
            gate.collectSignals(signalSink());
    }

    /** Sink that folds a requirement's declared signals into this tree's watch set. */
    private IRequirement.SignalSink signalSink()
    {
        return new IRequirement.SignalSink()
        {
            @Override
            public void watch(String signal) {
                watchedSignals.add(signal);
            }

            @Override
            public void polled() {
                watchesEverything = true;
            }
        };
    }

    // --- Static Registry ---
    public static void register(SkillTreeData tree)
    {
        ISkillNode[] nodes = tree.nodes;
        if (nodes == null) nodes = new ISkillNode[0];

        // Step 1: nodeIndex = array position
        for (int i = 0; i < nodes.length; i++)
            nodes[i].setNodeIndex(i);

        // Step 1.5: fold in what every gate the tree can present watches — the node's own gates, plus
        // each rank of a levelable node. A rank-2 gate counts too: a change only rank 2 mentions
        // still has to defeat the relevance filter, or the node would never announce its upgrade.
        // Rebuilt from scratch on every register so a reload cannot accumulate a stale watch.
        tree.watchedSignals.clear();
        tree.watchesEverything = false;
        tree.watchGates(tree.requirements);
        for (ISkillNode node : nodes)
        {
            tree.watchGates(node.getRequirements());
            for (int level = 1; level <= node.getMaxLevel(); level++)
                tree.watchGates(node.requirementsFor(level));
        }

        // Step 2: Build Id (or DisplayName) → nodeIndex, warn on duplicates. Both keys go in the
        // same map so a tree may address a node by either, and an authored Id wins over a display
        // name that happens to collide with it.
        Map<String, Integer> nameToIndex = new HashMap<>(nodes.length * 2);
        for (ISkillNode node : nodes)
        {
            String key = node.getId();
            if (key == null || key.isEmpty()) continue;

            Integer existing = nameToIndex.putIfAbsent(key, node.getNodeIndex());
            if (existing != null)
                LOGGER.atWarning().log("[SkillTree] Tree '%s': duplicate node id '%s' at indices %d and %d — first occurrence used for parent resolution",
                        tree.id, key, existing, node.getNodeIndex());
        }
        for (ISkillNode node : nodes)
        {
            String display = node.getDisplayName();
            if (display != null && !display.isEmpty()) nameToIndex.putIfAbsent(display, node.getNodeIndex());
        }

        // Step 3: Resolve every parent name → index (skipped when indices came straight from JSON).
        for (ISkillNode node : nodes)
        {
            if (node.getParentIndices().length > 0) continue; // already set directly from JSON
            String[] parentNames = node.getParentNames();
            if (parentNames.length == 0) continue;

            List<Integer> resolved = new ArrayList<>(parentNames.length);
            for (String parentName : parentNames)
            {
                if (parentName == null || parentName.isEmpty()) continue;

                Integer parentIdx = nameToIndex.get(parentName);
                if (parentIdx == null)
                    LOGGER.atWarning().log("[SkillTree] Tree '%s': node '%s' references unknown parent '%s' — that link is dropped", tree.id, node.getDisplayName(), parentName);
                else if (parentIdx == node.getNodeIndex())
                    LOGGER.atWarning().log("[SkillTree] Tree '%s': node '%s' lists itself as a parent — that link is dropped", tree.id, node.getDisplayName());
                else if (!resolved.contains(parentIdx))
                    resolved.add(parentIdx);
            }

            int[] indices = new int[resolved.size()];
            for (int i = 0; i < indices.length; i++) indices[i] = resolved.get(i);
            node.setParentIndices(indices);
        }

        // Step 3.5 USED to force every root to startUnlocked. That silently broke the roots it was
        // trying to help: "start unlocked" means owned WITHOUT a purchase, and effects only fire on
        // a purchase — so a free root granting an ability read as already-owned and never granted
        // anything. A free root is now left alone and the sweep buys it for 0 the first time it
        // runs, which does fire the grant. Only an authored "Unlocked": true still skips that, and
        // that is the one case where skipping the effect is what the author asked for.

        // Step 4: Build child lists and edge pairs. A node with several parents contributes an edge
        // to EACH of them — the extra lines are the whole point of the multi-parent form.
        List<List<Integer>> childLists = new ArrayList<>(nodes.length);
        for (int i = 0; i < nodes.length; i++) childLists.add(new ArrayList<>());

        List<int[]> edgePairsList = new ArrayList<>();
        for (ISkillNode node : nodes)
        {
            for (int pIdx : node.getParentIndices())
            {
                if (pIdx < 0 || pIdx >= nodes.length) continue;
                childLists.get(pIdx).add(node.getNodeIndex());
                edgePairsList.add(new int[]{pIdx, node.getNodeIndex()});
            }
        }

        for (int i = 0; i < nodes.length; i++)
            nodes[i].setChildIndices(childLists.get(i).stream().mapToInt(Integer::intValue).toArray());

        tree.edgePairs = edgePairsList.toArray(new int[0][]);
        tree.nodes = nodes;

        // Step 5: Compute UI positions from tree structure
        computeTreeLayout(nodes, tree.nodeGapX, tree.nodeGapY, tree.layoutDirection, tree.canvasWidth, tree.canvasHeight);

        TREE_REGISTRY.put(tree.id, tree);
    }

    // ======================== LAYOUT ========================
    /**
     * Layered layout over the node GRAPH, not a tree: a node sits one layer below its deepest
     * parent, and layers are then ordered to pull each node near the average position of the nodes
     * it descends from. The old recursion allocated a private horizontal band per subtree, which a
     * node with two parents cannot have — it belongs to both bands at once and would be drawn twice.
     *
     * <p>Authored {@code Row}/{@code Column} pin a node, overriding both passes.
     */
    private static void computeTreeLayout(ISkillNode[] nodes, int gapX, int gapY, LayoutDirection direction, int canvasWidth, int canvasHeight)
    {
        if (nodes.length == 0) return;

        boolean vertical = direction == LayoutDirection.TOP_TO_BOTTOM || direction == LayoutDirection.BOTTOM_TO_TOP;

        int[] layerOf = computeLayers(nodes);
        List<List<Integer>> layers = groupByLayer(nodes, layerOf);
        orderLayers(nodes, layers);

        // Along the layers ("slot") vs across them ("depth"). Swapping which axis is which is the
        // only difference between a top-down tree and a left-to-right one.
        int slotStep  = vertical ? NODE_W + gapX : NODE_H + gapY;
        int depthStep = vertical ? NODE_H + gapY : NODE_W + gapX;
        int slotSize  = vertical ? NODE_W : NODE_H;

        int widest = 0;
        for (List<Integer> layer : layers) widest = Math.max(widest, layer.size());
        int fullSpan = widest > 0 ? widest * slotStep - (slotStep - slotSize) : 0;

        for (int depth = 0; depth < layers.size(); depth++)
        {
            List<Integer> layer = layers.get(depth);
            if (layer.isEmpty()) continue;

            // Each layer is centred against the widest one, so a narrow tier sits under the middle
            // of the tier above rather than hugging the left edge.
            int span = layer.size() * slotStep - (slotStep - slotSize);
            int start = (fullSpan - span) / 2;

            for (int slot = 0; slot < layer.size(); slot++)
            {
                ISkillNode node = nodes[layer.get(slot)];
                int cross = start + slot * slotStep;
                int along = depth * depthStep;
                if (vertical) node.setUiPosition(cross, along);
                else node.setUiPosition(along, cross);
            }
        }

        straightenChains(nodes, layers, vertical, slotSize);
        centreAndMirror(nodes, direction, canvasWidth, canvasHeight);
    }

    /**
     * Pulls an only-child directly underneath its only parent, so the commonest link in any tree
     * draws as ONE straight line instead of an elbow. Barycentre ordering gets the slot ORDER right
     * but leaves a node a few pixels off its parent whenever the layers differ in width, and every
     * one of those near-misses became a pair of 90° turns on screen.
     *
     * <p>Top-down in one pass so a whole chain straightens: each node is moved before its own child
     * is considered. A move is skipped when the target range is occupied — an overlapping pair of
     * nodes is worse than a bent line.
     */
    private static void straightenChains(ISkillNode[] nodes, List<List<Integer>> layers, boolean vertical, int slotSize)
    {
        for (int depth = 1; depth < layers.size(); depth++)
        {
            for (int index : layers.get(depth))
            {
                ISkillNode node = nodes[index];
                if (node.getColumn() >= 0) continue; // author pinned it

                int[] parents = node.getParentIndices();
                if (parents.length != 1) continue;

                ISkillNode parent = nodes[parents[0]];
                if (parent.getChildIndices().length != 1) continue;

                int target = vertical ? parent.getUiX() : parent.getUiY();
                int current = vertical ? node.getUiX() : node.getUiY();
                if (target == current) continue;
                if (occupied(nodes, layers.get(depth), index, target, slotSize, vertical)) continue;

                if (vertical) node.setUiPosition(target, node.getUiY());
                else node.setUiPosition(node.getUiX(), target);
            }
        }
    }

    /** Whether another node in the same layer already covers the cross-axis range starting at {@code start}. */
    private static boolean occupied(ISkillNode[] nodes, List<Integer> layer, int mover, int start, int slotSize, boolean vertical)
    {
        for (int index : layer)
        {
            if (index == mover) continue;

            int other = vertical ? nodes[index].getUiX() : nodes[index].getUiY();
            if (start < other + slotSize && other < start + slotSize) return true;
        }
        return false;
    }

    /** Centres the graph on its cross axis and flips it for the two reversed directions. */
    private static void centreAndMirror(ISkillNode[] nodes, LayoutDirection direction, int canvasWidth, int canvasHeight)
    {
        if (direction == LayoutDirection.TOP_TO_BOTTOM || direction == LayoutDirection.BOTTOM_TO_TOP)
        {
            int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
            for (ISkillNode n : nodes) { minX = Math.min(minX, n.getUiX()); maxX = Math.max(maxX, n.getUiX() + NODE_W); }
            int offX = Math.max(0, (canvasWidth - (maxX - minX)) / 2) - minX;
            for (ISkillNode n : nodes) n.setUiPosition(n.getUiX() + offX, n.getUiY());

            if (direction == LayoutDirection.BOTTOM_TO_TOP)
            {
                int maxY = 0;
                for (ISkillNode n : nodes) maxY = Math.max(maxY, n.getUiY() + NODE_H);
                int offY = Math.max(0, canvasHeight - maxY);
                for (ISkillNode n : nodes) n.setUiPosition(n.getUiX(), offY + (maxY - n.getUiY() - NODE_H));
            }
            return;
        }

        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (ISkillNode n : nodes) { minY = Math.min(minY, n.getUiY()); maxY = Math.max(maxY, n.getUiY() + NODE_H); }
        int offY = Math.max(0, (canvasHeight - (maxY - minY)) / 2) - minY;
        for (ISkillNode n : nodes) n.setUiPosition(n.getUiX(), n.getUiY() + offY);

        if (direction == LayoutDirection.RIGHT_TO_LEFT)
        {
            int maxX = 0;
            for (ISkillNode n : nodes) maxX = Math.max(maxX, n.getUiX() + NODE_W);
            int offX = Math.max(0, canvasWidth - maxX);
            for (ISkillNode n : nodes) n.setUiPosition(offX + (maxX - n.getUiX() - NODE_W), n.getUiY());
        }
    }

    /** Longest path from a root, so a node always draws BELOW every parent it has. */
    private static int[] computeLayers(ISkillNode[] nodes)
    {
        int[] layers = new int[nodes.length];
        Arrays.fill(layers, -1);
        boolean[] visiting = new boolean[nodes.length];
        for (int i = 0; i < nodes.length; i++) layerOf(i, nodes, layers, visiting);
        return layers;
    }

    private static int layerOf(int index, ISkillNode[] nodes, int[] layers, boolean[] visiting)
    {
        if (layers[index] >= 0) return layers[index];
        // A cycle in the authored parents would otherwise recurse forever; treating the node
        // already on the stack as a root breaks it and still draws every node exactly once.
        if (visiting[index]) return 0;

        visiting[index] = true;
        int depth = 0;
        for (int parent : nodes[index].getParentIndices())
            if (parent >= 0 && parent < nodes.length) depth = Math.max(depth, layerOf(parent, nodes, layers, visiting) + 1);

        visiting[index] = false;

        int pinned = nodes[index].getRow();
        layers[index] = pinned >= 0 ? pinned : depth;
        return layers[index];
    }

    private static List<List<Integer>> groupByLayer(ISkillNode[] nodes, int[] layerOf)
    {
        int deepest = 0;
        for (int layer : layerOf) deepest = Math.max(deepest, layer);

        List<List<Integer>> layers = new ArrayList<>(deepest + 1);
        for (int i = 0; i <= deepest; i++) layers.add(new ArrayList<>());
        for (int i = 0; i < nodes.length; i++) layers.get(Math.max(0, layerOf[i])).add(i);
        return layers;
    }

    /**
     * Barycentre ordering: repeatedly move each node toward the average slot of its parents (going
     * down) then of its children (coming back up). Four passes is where the crossings stop
     * improving on trees this size, and the authored array order breaks every tie so the result is
     * stable between reloads.
     */
    private static void orderLayers(ISkillNode[] nodes, List<List<Integer>> layers)
    {
        int[] slots = new int[nodes.length];
        for (List<Integer> layer : layers)
            for (int slot = 0; slot < layer.size(); slot++) slots[layer.get(slot)] = slot;

        for (int pass = 0; pass < 4; pass++)
        {
            boolean downward = pass % 2 == 0;
            for (int i = 0; i < layers.size(); i++)
            {
                List<Integer> layer = layers.get(downward ? i : layers.size() - 1 - i);
                if (layer.size() < 2) continue;

                Map<Integer, Double> keys = new HashMap<>(layer.size() * 2);
                for (int index : layer) keys.put(index, barycentre(index, nodes, slots, downward));

                layer.sort((a, b) ->
                {
                    int byKey = Double.compare(keys.get(a), keys.get(b));
                    return byKey != 0 ? byKey : Integer.compare(a, b);
                });
                for (int slot = 0; slot < layer.size(); slot++) slots[layer.get(slot)] = slot;
            }
        }

        applyColumnPins(nodes, layers);
    }

    /** Average slot of the node's neighbours on the side being swept; its own slot when it has none. */
    private static double barycentre(int index, ISkillNode[] nodes, int[] slots, boolean fromParents)
    {
        int[] neighbours = fromParents ? nodes[index].getParentIndices() : nodes[index].getChildIndices();
        if (neighbours.length == 0) return slots[index];

        double total = 0;
        int counted = 0;
        for (int neighbour : neighbours)
        {
            if (neighbour < 0 || neighbour >= slots.length) continue;
            total += slots[neighbour];
            counted++;
        }
        return counted == 0 ? slots[index] : total / counted;
    }

    /** Moves nodes with an authored {@code Column} to that slot; the rest close up around them. */
    private static void applyColumnPins(ISkillNode[] nodes, List<List<Integer>> layers)
    {
        for (List<Integer> layer : layers)
        {
            boolean pinned = false;
            for (int index : layer)
                if (nodes[index].getColumn() >= 0) { pinned = true; break; }

            if (!pinned) continue;

            Integer[] placed = new Integer[layer.size()];
            List<Integer> floating = new ArrayList<>();
            for (int index : layer)
            {
                int column = nodes[index].getColumn();
                if (column < 0) { floating.add(index); continue; }

                // Two nodes pinned to the same slot: the second takes the next free one rather
                // than evicting the first.
                int target = Math.min(column, placed.length - 1);
                while (target < placed.length && placed[target] != null) target++;
                if (target >= placed.length) floating.add(index);
                else placed[target] = index;
            }

            int next = 0;
            for (int slot = 0; slot < placed.length; slot++)
                if (placed[slot] == null && next < floating.size()) placed[slot] = floating.get(next++);

            layer.clear();
            for (Integer index : placed)
                if (index != null) layer.add(index);
        }
    }

    @Override
    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public ISkillNode[] getNodes() {
        return nodes;
    }

    /** Gates that decide whether this tree is offered at all. Empty means "everyone's". */
    public IRequirement[] getRequirements() {
        return requirements;
    }

    public int[][] getEdgePairs() {
        return edgePairs;
    }

    @Nullable
    public ISkillNode getNode(int nodeIndex)
    {
        if (nodeIndex >= 0 && nodeIndex < nodes.length) return nodes[nodeIndex];
        return null;
    }

    @Nullable
    public static SkillTreeData getTree(String id) {
        return TREE_REGISTRY.get(id);
    }

    public static Collection<SkillTreeData> getAllTrees() {
        return TREE_REGISTRY.values();
    }

    @Nonnull
    public static DefaultAssetMap<String, SkillTreeData> getAssetMap()
    {
        if (ASSET_MAP == null)
            ASSET_MAP = (DefaultAssetMap<String, SkillTreeData>) AssetRegistry.getAssetStore(SkillTreeData.class).getAssetMap();
        return ASSET_MAP;
    }

    /**
     * A stat delta authored on a node's effect. The stat NAME is kept verbatim here — the framework
     * has no stat table of its own, so resolving the name to an index is the consuming game's job
     * (see ArcaneContent's StatBonusEffect).
     */
    public static class SkillNodeStatBonus
    {
        public static final BuilderCodec<SkillNodeStatBonus> CODEC;

        private String statName;
        private String modifierKey;
        private float amount;

        public SkillNodeStatBonus() {}

        public SkillNodeStatBonus(String statName, String modifierKey, float amount)
        {
            this.statName = statName;
            this.modifierKey = modifierKey;
            this.amount = amount;
        }

        public String getStatName() {
            return statName;
        }

        public String getModifierKey() {
            return modifierKey;
        }

        public float getAmount() {
            return amount;
        }

        static
        {
            CODEC = BuilderCodec.builder(SkillNodeStatBonus.class, SkillNodeStatBonus::new)
                    .append(new KeyedCodec<>("StatName", Codec.STRING), (b, value) -> b.statName = value, b -> b.statName).add()
                    .append(new KeyedCodec<>("ModifierKey", Codec.STRING), (b, value) -> b.modifierKey = value, b -> b.modifierKey).add()
                    .append(new KeyedCodec<>("Amount", Codec.FLOAT), (b, value) -> b.amount = value != null ? value : 0f, b -> b.amount).add()
                    .build();
        }
    }

    static
    {
        CODEC = AssetBuilderCodec.builder(SkillTreeData.class, SkillTreeData::new, Codec.STRING, (data, value) -> data.id   = value, data -> data.id, (data, value) -> data.data = value, data -> data.data)
                .append(new KeyedCodec<>("DisplayName", Codec.STRING), (data, value) -> data.displayName = value, data -> data.displayName).add()
                .append(new KeyedCodec<>("NodeGapX", Codec.INTEGER), (data, value) -> data.nodeGapX = value != null ? value : 10, data -> data.nodeGapX).add()
                .append(new KeyedCodec<>("NodeGapY", Codec.INTEGER), (data, value) -> data.nodeGapY = value != null ? value : 20, data -> data.nodeGapY).add()
                .append(new KeyedCodec<>("LayoutDirection", Codec.STRING), (data, value) -> data.layoutDirection = parseLayoutDirection(value), data -> data.layoutDirection.name()).add()
                .append(new KeyedCodec<>("CanvasWidth", Codec.INTEGER), (data, value) -> data.canvasWidth  = value != null ? value : 790, data -> data.canvasWidth).add()
                .append(new KeyedCodec<>("CanvasHeight", Codec.INTEGER), (data, value) -> data.canvasHeight = value != null ? value : 460, data -> data.canvasHeight).add()
                .append(new KeyedCodec<>("Requirements", RequirementsCodec.INSTANCE, true), (data, value) -> data.requirements = value != null ? value : IRequirement.EMPTY_ARRAY, data -> data.requirements)
                .documentation("Gates on the whole tree. A tree whose requirements fail is not offered to the player at all — use it for a tree that belongs to a KIND of character, not to a stage of progress.").add()
                .append(new KeyedCodec<>("Nodes", new ArrayCodec<>(SkillNodes.CODEC, ISkillNode[]::new)), (data, value) -> data.nodes = value != null ? value : new ISkillNode[0], data -> data.nodes).add()
                .build();
    }
}
