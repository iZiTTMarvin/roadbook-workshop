package com.nmu.tripassistant.agent.graph;

import java.util.Map;

@FunctionalInterface
public interface NodeAction {
    Map<String, Object> apply(OverAllState state) throws Exception;
}
