package dev.agentflow.agent.api;

import java.util.List;

/** Everything the user's agents remember about them, by agent and then path. */
public record MemoryPage(List<MemoryView> memories) {
}
