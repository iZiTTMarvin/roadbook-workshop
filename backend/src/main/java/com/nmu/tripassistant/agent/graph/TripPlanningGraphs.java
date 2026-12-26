package com.nmu.tripassistant.agent.graph;

import com.nmu.tripassistant.agent.node.BudgetNode;
import com.nmu.tripassistant.agent.node.CollectorNode;
import com.nmu.tripassistant.agent.node.CriticNode;
import com.nmu.tripassistant.agent.node.IntentRouterNode;
import com.nmu.tripassistant.agent.node.LocalPatchNode;
import com.nmu.tripassistant.agent.node.PersistNode;
import com.nmu.tripassistant.agent.node.PlannerNode;
import org.springframework.stereotype.Component;

import java.util.Map;

import static com.nmu.tripassistant.agent.graph.StateGraph.END;
import static com.nmu.tripassistant.agent.graph.StateGraph.START;

@Component
public class TripPlanningGraphs {

    private final IntentRouterNode intent;
    private final CollectorNode collector;
    private final PlannerNode planner;
    private final BudgetNode budget;
    private final CriticNode critic;
    private final PersistNode persist;
    private final LocalPatchNode patch;

    public TripPlanningGraphs(IntentRouterNode intent, CollectorNode collector, PlannerNode planner,
                              BudgetNode budget, CriticNode critic, PersistNode persist, LocalPatchNode patch) {
        this.intent = intent;
        this.collector = collector;
        this.planner = planner;
        this.budget = budget;
        this.critic = critic;
        this.persist = persist;
        this.patch = patch;
    }

    public CompiledGraph fullPlan() {
        return new StateGraph()
                .addNode("intent", intent::apply)
                .addNode("collect", collector::apply)
                .addNode("plan", planner::apply)
                .addNode("budget", budget::apply)
                .addNode("critic", critic::apply)
                .addNode("persist", persist::apply)
                .addEdge(START, "intent")
                .addConditionalEdges("intent", state -> state.str(TripStateKeys.ROUTE),
                        Map.of("collect", "collect", "clarify", END))
                .addEdge("collect", "plan")
                .addEdge("plan", "budget")
                .addEdge("budget", "critic")
                .addConditionalEdges("critic", state -> state.str(TripStateKeys.ROUTE),
                        Map.of("replan", "plan", "persist", "persist"))
                .addEdge("persist", END)
                .compile();
    }

    public CompiledGraph localPatch() {
        return new StateGraph()
                .addNode("patch", patch::apply)
                .addNode("collect", collector::apply)
                .addNode("plan", planner::apply)
                .addNode("budget", budget::apply)
                .addNode("critic", critic::apply)
                .addNode("persist", persist::apply)
                .addEdge(START, "patch")
                .addEdge("patch", "collect")
                .addEdge("collect", "plan")
                .addEdge("plan", "budget")
                .addEdge("budget", "critic")
                .addConditionalEdges("critic", state -> state.str(TripStateKeys.ROUTE),
                        Map.of("replan", "plan", "persist", "persist"))
                .addEdge("persist", END)
                .compile();
    }
}
