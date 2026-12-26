package com.nmu.tripassistant.agent.graph;

public class GraphStateException extends RuntimeException {
    public GraphStateException(String message) {
        super(message);
    }

    public GraphStateException(String message, Throwable cause) {
        super(message, cause);
    }
}
