package com.cogniatlas.engine;

import com.cogniatlas.domain.KnowledgeModels.*;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Deterministic DAG engine supporting:
 * - Kahn topological sorting
 * - 3-color DFS cycle detection and minimal-edge automatic cycle breaking
 * - Layered coordinate assignment for interactive star-map rendering
 * - Prerequisite unlock propagation
 */
@Component
public class DagEngine {

    public record CycleCheckResult(boolean acyclic, List<String> cyclePath, List<String> topologicalOrder) {}

    public record RepairResult(List<NodeDef> nodes, int brokenEdgeCount, List<String> removedEdges) {}

    public record NodeCoord(String nodeId, int layer, double x, double y, List<String> children) {}

    public CycleCheckResult checkAndSort(List<NodeDef> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return new CycleCheckResult(true, List.of(), List.of());
        }
        Map<String, NodeDef> byId = new LinkedHashMap<>();
        for (NodeDef n : nodes) {
            byId.put(n.id(), n);
        }

        Map<String, List<String>> children = new LinkedHashMap<>();
        Map<String, Integer> inDegree = new LinkedHashMap<>();
        for (NodeDef n : nodes) {
            children.put(n.id(), new ArrayList<>());
            inDegree.put(n.id(), 0);
        }

        for (NodeDef n : nodes) {
            Set<String> seenParents = new LinkedHashSet<>();
            for (String p : safeList(n.parents())) {
                if (byId.containsKey(p) && seenParents.add(p)) {
                    children.get(p).add(n.id());
                    inDegree.merge(n.id(), 1, Integer::sum);
                }
            }
        }

        PriorityQueue<String> queue = new PriorityQueue<>(Comparator
                .comparingInt((String id) -> byId.get(id).difficulty())
                .thenComparing(id -> id));
        for (var entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.add(entry.getKey());
            }
        }

        List<String> topo = new ArrayList<>();
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            topo.add(cur);
            for (String child : children.get(cur)) {
                int nextDeg = inDegree.merge(child, -1, Integer::sum);
                if (nextDeg == 0) {
                    queue.add(child);
                }
            }
        }

        if (topo.size() == nodes.size()) {
            return new CycleCheckResult(true, List.of(), topo);
        }

        List<String> cycle = findOneCycle(nodes, byId, children);
        return new CycleCheckResult(false, cycle, topo);
    }

    /**
     * Breaks back-edges detected by 3-color DFS so the graph is guaranteed acyclic
     * while preserving valid forward prerequisite edges.
     */
    public RepairResult repairCycles(List<NodeDef> inputNodes) {
        if (inputNodes == null || inputNodes.isEmpty()) {
            return new RepairResult(List.of(), 0, List.of());
        }

        Map<String, NodeDef> byId = new LinkedHashMap<>();
        for (NodeDef n : inputNodes) {
            byId.put(n.id(), n);
        }

        // Mutable parent sets (strip self-loops and unknown IDs first)
        Map<String, LinkedHashSet<String>> parentsMap = new LinkedHashMap<>();
        List<String> removed = new ArrayList<>();
        for (NodeDef n : inputNodes) {
            LinkedHashSet<String> cleaned = new LinkedHashSet<>();
            for (String p : safeList(n.parents())) {
                if (p.equals(n.id())) {
                    removed.add(p + "->" + n.id() + " (self-loop)");
                } else if (!byId.containsKey(p)) {
                    removed.add(p + "->" + n.id() + " (dangling)");
                } else {
                    cleaned.add(p);
                }
            }
            parentsMap.put(n.id(), cleaned);
        }

        // Iteratively remove back-edges until DAG is acyclic
        int safety = inputNodes.size() * inputNodes.size() + 10;
        while (safety-- > 0) {
            Map<String, List<String>> adj = buildChildren(byId.keySet(), parentsMap);
            String[] backEdge = findBackEdge(byId.keySet(), adj);
            if (backEdge == null) {
                break;
            }
            String from = backEdge[0];
            String to = backEdge[1];
            parentsMap.get(to).remove(from);
            removed.add(from + "->" + to + " (cycle)");
        }

        List<NodeDef> repaired = new ArrayList<>(inputNodes.size());
        for (NodeDef n : inputNodes) {
            List<String> nextParents = new ArrayList<>(parentsMap.get(n.id()));
            repaired.add(new NodeDef(
                    n.id(), n.group(), n.title(), nextParents, n.difficulty(),
                    n.summary(), n.keyTerms(), n.lesson(), n.questions(), n.materials(), n.citationIds()
            ));
        }

        return new RepairResult(repaired, removed.size(), removed);
    }

    /**
     * Computes deterministic layered (x, y) coordinates for rendering the Cognitive Atlas star-map.
     */
    public Map<String, NodeCoord> computeLayeredLayout(List<NodeDef> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return Map.of();
        }
        RepairResult safe = repairCycles(nodes);
        List<NodeDef> dagNodes = safe.nodes();
        CycleCheckResult topo = checkAndSort(dagNodes);

        Map<String, NodeDef> byId = new LinkedHashMap<>();
        Map<String, List<String>> childrenMap = new LinkedHashMap<>();
        for (NodeDef n : dagNodes) {
            byId.put(n.id(), n);
            childrenMap.put(n.id(), new ArrayList<>());
        }
        for (NodeDef n : dagNodes) {
            for (String p : safeList(n.parents())) {
                if (childrenMap.containsKey(p)) {
                    childrenMap.get(p).add(n.id());
                }
            }
        }

        // Longest-path layer assignment
        Map<String, Integer> layerOf = new LinkedHashMap<>();
        for (String id : topo.topologicalOrder()) {
            NodeDef n = byId.get(id);
            int maxParentLayer = -1;
            for (String p : safeList(n.parents())) {
                Integer pl = layerOf.get(p);
                if (pl != null && pl > maxParentLayer) {
                    maxParentLayer = pl;
                }
            }
            layerOf.put(id, maxParentLayer + 1);
        }

        Map<Integer, List<String>> buckets = new TreeMap<>();
        for (var e : layerOf.entrySet()) {
            buckets.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey());
        }

        // Sort nodes inside each layer by group and average parent Y to reduce crossings
        Map<String, Double> yPos = new HashMap<>();
        Map<String, NodeCoord> result = new LinkedHashMap<>();
        double colSpacing = 270.0;
        double rowSpacing = 148.0;

        for (var entry : buckets.entrySet()) {
            int layer = entry.getKey();
            List<String> layerIds = entry.getValue();
            layerIds.sort(Comparator
                    .comparingDouble((String id) -> avgParentY(byId.get(id), yPos))
                    .thenComparing(id -> safeStr(byId.get(id).group()))
                    .thenComparing(id -> id));

            double offset = (layerIds.size() - 1) / 2.0;
            for (int i = 0; i < layerIds.size(); i++) {
                String id = layerIds.get(i);
                double x = 140.0 + layer * colSpacing;
                // Gentle vertical organic offset to give a constellation feel while staying cleanly readable
                double wave = ((layer % 2 == 0) ? -14.0 : 14.0) * ((i % 2 == 0) ? 1.0 : -0.6);
                double y = 320.0 + (i - offset) * rowSpacing + wave;
                yPos.put(id, y);
                result.put(id, new NodeCoord(id, layer, x, y, List.copyOf(childrenMap.get(id))));
            }
        }

        return result;
    }

    public boolean areParentsSatisfied(NodeDef node, Set<String> passedNodeIds) {
        List<String> parents = safeList(node.parents());
        if (parents.isEmpty()) {
            return true;
        }
        return passedNodeIds.containsAll(parents);
    }

    private double avgParentY(NodeDef node, Map<String, Double> yPos) {
        List<String> parents = safeList(node.parents());
        if (parents.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        int count = 0;
        for (String p : parents) {
            Double py = yPos.get(p);
            if (py != null) {
                sum += py;
                count++;
            }
        }
        return count == 0 ? 0.0 : sum / count;
    }

    private Map<String, List<String>> buildChildren(Set<String> allIds, Map<String, LinkedHashSet<String>> parentsMap) {
        Map<String, List<String>> adj = new LinkedHashMap<>();
        for (String id : allIds) {
            adj.put(id, new ArrayList<>());
        }
        for (var e : parentsMap.entrySet()) {
            String child = e.getKey();
            for (String parent : e.getValue()) {
                adj.get(parent).add(child);
            }
        }
        return adj;
    }

    private String[] findBackEdge(Set<String> allIds, Map<String, List<String>> adj) {
        Map<String, Integer> color = new HashMap<>(); // 0=white, 1=gray, 2=black
        for (String id : allIds) {
            if (color.getOrDefault(id, 0) == 0) {
                String[] found = dfsBackEdge(id, adj, color);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private String[] dfsBackEdge(String u, Map<String, List<String>> adj, Map<String, Integer> color) {
        color.put(u, 1);
        for (String v : adj.getOrDefault(u, List.of())) {
            int c = color.getOrDefault(v, 0);
            if (c == 1) {
                return new String[]{u, v};
            }
            if (c == 0) {
                String[] res = dfsBackEdge(v, adj, color);
                if (res != null) {
                    return res;
                }
            }
        }
        color.put(u, 2);
        return null;
    }

    private List<String> findOneCycle(List<NodeDef> nodes, Map<String, NodeDef> byId, Map<String, List<String>> adj) {
        Map<String, Integer> color = new HashMap<>();
        Map<String, String> prev = new HashMap<>();
        for (NodeDef n : nodes) {
            if (color.getOrDefault(n.id(), 0) == 0) {
                List<String> cycle = dfsCyclePath(n.id(), adj, color, prev);
                if (!cycle.isEmpty()) {
                    return cycle;
                }
            }
        }
        return List.of();
    }

    private List<String> dfsCyclePath(String u, Map<String, List<String>> adj,
                                      Map<String, Integer> color, Map<String, String> prev) {
        color.put(u, 1);
        for (String v : adj.getOrDefault(u, List.of())) {
            int c = color.getOrDefault(v, 0);
            if (c == 1) {
                LinkedList<String> path = new LinkedList<>();
                path.addFirst(v);
                String cur = u;
                while (cur != null && !cur.equals(v)) {
                    path.addFirst(cur);
                    cur = prev.get(cur);
                }
                path.addFirst(v);
                return path;
            }
            if (c == 0) {
                prev.put(v, u);
                List<String> res = dfsCyclePath(v, adj, color, prev);
                if (!res.isEmpty()) {
                    return res;
                }
            }
        }
        color.put(u, 2);
        return List.of();
    }

    private static List<String> safeList(List<String> list) {
        return list == null ? List.of() : list;
    }

    private static String safeStr(String s) {
        return s == null ? "" : s;
    }
}
