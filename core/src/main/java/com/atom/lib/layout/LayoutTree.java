package com.atom.lib.layout;

import java.util.*;

public final class LayoutTree {
    private final LayoutNode root;
    private final Map<NodeId,LayoutNode> nodes;
    public LayoutTree(LayoutNode root){this.root=Objects.requireNonNull(root);var map=new LinkedHashMap<NodeId,LayoutNode>();collect(root,map);nodes=Collections.unmodifiableMap(map);}
    private static void collect(LayoutNode node,Map<NodeId,LayoutNode> map){if(map.putIfAbsent(node.id(),node)!=null)throw new IllegalArgumentException("Duplicate node ID: "+node.id());for(var child:node.children())collect(child,map);}
    /**
     * Applies per-frame style overrides before measurement. Keeps node identity keys,
     * child order and leaf measurement functions from the authored tree.
     */
    public LayoutTree withStyles(Map<NodeId, LayoutStyle> overrides) {
        var styles = Map.copyOf(overrides);
        for (var id : styles.keySet()) node(id);
        if (styles.isEmpty()) return this;
        var updated = withStyles(root, styles);
        return updated == root ? this : new LayoutTree(updated);
    }

    private static LayoutNode withStyles(LayoutNode node, Map<NodeId, LayoutStyle> styles) {
        var style = styles.getOrDefault(node.id(), node.style());
        List<LayoutNode> changed = null;
        for (int i = 0; i < node.children().size(); i++) {
            var child = node.children().get(i);
            var updated = withStyles(child, styles);
            if (updated != child) {
                if (changed == null) changed = new ArrayList<>(node.children());
                changed.set(i, updated);
            }
        }
        if (changed == null && style.equals(node.style())) return node;
        return new LayoutNode(node.id(), style, changed == null ? node.children() : changed,
                node.measure(), node.measureRevision());
    }

    public LayoutNode root(){return root;}
    public LayoutNode node(NodeId id){var n=nodes.get(id);if(n==null)throw new IllegalArgumentException("Unknown node ID: "+id);return n;}
    public Collection<LayoutNode> nodes(){return nodes.values();}
}
