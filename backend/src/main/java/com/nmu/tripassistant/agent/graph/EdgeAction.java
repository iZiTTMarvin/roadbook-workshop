package com.nmu.tripassistant.agent.graph;

@FunctionalInterface
public interface EdgeAction {
    String apply(OverAllState state) throws Exception;
}
