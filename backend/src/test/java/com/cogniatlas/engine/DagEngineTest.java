package com.cogniatlas.engine;

import com.cogniatlas.domain.KnowledgeModels.NodeDef;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DagEngineTest {

    private final DagEngine dagEngine = new DagEngine();

    private NodeDef node(String id, List<String> parents, int diff) {
        return new NodeDef(id, "P1", "Node " + id, parents, diff,
                "Summary for " + id + " with sufficient detail.", List.of("term"),
                null, List.of(), List.of(), List.of());
    }

    @Test
    void detectsAcyclicGraphAndProducesValidTopologicalOrder() {
        List<NodeDef> nodes = List.of(
                node("n01", List.of(), 1),
                node("n02", List.of("n01"), 1),
                node("n03", List.of("n01"), 2),
                node("n04", List.of("n02", "n03"), 3)
        );
        DagEngine.CycleCheckResult res = dagEngine.checkAndSort(nodes);
        assertThat(res.acyclic()).isTrue();
        assertThat(res.topologicalOrder()).containsExactly("n01", "n02", "n03", "n04");
    }

    @Test
    void detectsAndRepairsCyclesAndSelfLoops() {
        List<NodeDef> cyclic = List.of(
                node("n01", List.of("n03"), 1),
                node("n02", List.of("n01", "n02"), 2), // self-loop + valid edge
                node("n03", List.of("n02", "ghost"), 3) // dangling parent + closes cycle
        );

        assertThat(dagEngine.checkAndSort(cyclic).acyclic()).isFalse();

        DagEngine.RepairResult repaired = dagEngine.repairCycles(cyclic);
        assertThat(repaired.brokenEdgeCount()).isGreaterThanOrEqualTo(3);
        assertThat(dagEngine.checkAndSort(repaired.nodes()).acyclic()).isTrue();
    }

    @Test
    void computesIncreasingLayeredXCoordinates() {
        List<NodeDef> nodes = List.of(
                node("n01", List.of(), 1),
                node("n02", List.of("n01"), 2),
                node("n03", List.of("n02"), 3)
        );
        Map<String, DagEngine.NodeCoord> layout = dagEngine.computeLayeredLayout(nodes);
        assertThat(layout.get("n01").layer()).isEqualTo(0);
        assertThat(layout.get("n02").layer()).isEqualTo(1);
        assertThat(layout.get("n03").layer()).isEqualTo(2);
        assertThat(layout.get("n03").x()).isGreaterThan(layout.get("n02").x());
        assertThat(layout.get("n02").x()).isGreaterThan(layout.get("n01").x());
    }
}
