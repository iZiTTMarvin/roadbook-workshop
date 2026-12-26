package com.nmu.tripassistant.agent.graph;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StateGraphTest {

    @Test
    void reflectionLoopStopsAfterTwoReplans() {
        AtomicInteger plans = new AtomicInteger();
        CompiledGraph graph = new StateGraph()
                .addNode("plan", s -> {
                    plans.incrementAndGet();
                    return Map.of("round", s.intValue("round", 0));
                })
                .addNode("critic", s -> {
                    int round = s.intValue("round", 0);
                    boolean pass = round >= 2;
                    return Map.of("round", round + 1, "route", pass ? "persist" : "replan");
                })
                .addNode("persist", s -> Map.of("done", true))
                .addEdge(StateGraph.START, "plan")
                .addEdge("plan", "critic")
                .addConditionalEdges("critic", s -> s.str("route"), Map.of("replan", "plan", "persist", "persist"))
                .addEdge("persist", StateGraph.END)
                .compile();

        OverAllState state = graph.invoke(Map.of("round", 0)).orElseThrow();
        assertEquals(3, plans.get());
        assertTrue(state.value("done", Boolean.class).orElse(false));
    }

    @Test
    void compiledGraphIsImmutableAfterFurtherBuilderMutations() {
        StateGraph builder = new StateGraph()
                .addNode("a", s -> Map.of("v", 1))
                .addEdge(StateGraph.START, "a")
                .addEdge("a", StateGraph.END);
        CompiledGraph compiled = builder.compile();

        // 编译后再修改原 builder 不影响已编译图
        builder.addNode("b", s -> Map.of("v", 2)).addEdge("a", "b").addEdge("b", StateGraph.END);

        OverAllState state = compiled.invoke(Map.of()).orElseThrow();
        assertEquals(1, state.intValue("v", 0));
    }

    @Test
    void infiniteLoopHitsMaxStepGuard() {
        CompiledGraph graph = new StateGraph()
                .addNode("a", s -> Map.of("x", s.intValue("x", 0) + 1))
                .addEdge(StateGraph.START, "a")
                .addEdge("a", "a")
                .compile();

        assertThrows(GraphStateException.class, () -> graph.invoke(Map.of()));
    }
}
