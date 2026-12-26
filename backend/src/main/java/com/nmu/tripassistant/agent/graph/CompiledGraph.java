package com.nmu.tripassistant.agent.graph;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Optional;

public class CompiledGraph {

    private static final Logger log = LoggerFactory.getLogger(CompiledGraph.class);
    private static final int MAX_STEPS = 32;

    private final Map<String, NodeAction> nodes;
    private final Map<String, String> edges;
    private final Map<String, StateGraph.ConditionalEdge> conditionals;

    CompiledGraph(Map<String, NodeAction> nodes,
                  Map<String, String> edges,
                  Map<String, StateGraph.ConditionalEdge> conditionals) {
        this.nodes = nodes;
        this.edges = edges;
        this.conditionals = conditionals;
    }

    public Optional<OverAllState> invoke(Map<String, Object> input) {
        OverAllState state = new OverAllState(input);
        String current = nextOf(StateGraph.START, state);
        int steps = 0;
        while (current != null && !StateGraph.END.equals(current)) {
            if (steps++ > MAX_STEPS) {
                throw new GraphStateException("图执行超过最大步数，可能存在环");
            }
            NodeAction action = nodes.get(current);
            if (action == null) {
                throw new GraphStateException("未知节点: " + current);
            }
            try {
                Map<String, Object> delta = action.apply(state);
                if (delta != null) {
                    delta.forEach(state::put);
                }
            } catch (GraphStateException e) {
                throw e;
            } catch (Exception e) {
                log.error("node {} failed", current, e);
                throw new GraphStateException("节点执行失败: " + current, e);
            }
            current = nextOf(current, state);
        }
        return Optional.of(state);
    }

    private String nextOf(String from, OverAllState state) {
        StateGraph.ConditionalEdge conditional = conditionals.get(from);
        if (conditional != null) {
            try {
                String key = conditional.condition().apply(state);
                String target = conditional.mappings().get(key);
                if (target == null) {
                    throw new GraphStateException("条件边无匹配: " + from + " -> " + key);
                }
                return target;
            } catch (GraphStateException e) {
                throw e;
            } catch (Exception e) {
                throw new GraphStateException("条件边求值失败: " + from, e);
            }
        }
        return edges.get(from);
    }
}
