package com.nmu.tripassistant.agent.graph;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 有向状态图编排器。编程模型对齐 Spring AI Alibaba Graph：
 * addNode / addEdge / addConditionalEdges / compile。
 * 选用 Boot 3 线自研同构运行时，避免 SAA 2.1 将工程拖到 Spring Boot 4。
 */
public class StateGraph {

    public static final String START = "__START__";
    public static final String END = "__END__";

    private final Map<String, NodeAction> nodes = new LinkedHashMap<>();
    private final Map<String, String> edges = new LinkedHashMap<>();
    private final Map<String, ConditionalEdge> conditionals = new LinkedHashMap<>();

    public StateGraph addNode(String id, NodeAction action) {
        if (START.equals(id) || END.equals(id)) {
            throw new GraphStateException("非法节点标识: " + id);
        }
        if (nodes.containsKey(id)) {
            throw new GraphStateException("重复节点: " + id);
        }
        nodes.put(id, action);
        return this;
    }

    public StateGraph addEdge(String from, String to) {
        edges.put(from, to);
        return this;
    }

    public StateGraph addConditionalEdges(String from, EdgeAction condition, Map<String, String> mappings) {
        if (mappings == null || mappings.isEmpty()) {
            throw new GraphStateException("条件边映射为空: " + from);
        }
        conditionals.put(from, new ConditionalEdge(condition, Map.copyOf(mappings)));
        return this;
    }

    public CompiledGraph compile() {
        if (!edges.containsKey(START) && !conditionals.containsKey(START)) {
            throw new GraphStateException("缺少 START 出边");
        }
        return new CompiledGraph(Map.copyOf(nodes), Map.copyOf(edges), Map.copyOf(conditionals));
    }

    public record ConditionalEdge(EdgeAction condition, Map<String, String> mappings) {
    }
}
