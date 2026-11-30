package dev.agentflow.agent.cma.fake;

import dev.agentflow.agent.cma.AgentSpec;
import dev.agentflow.agent.cma.CmaEvent;
import java.util.List;
import java.util.Map;

/**
 * What the scripted model can see when it is asked for its next step.
 *
 * @param userMessage the message that started the turn
 * @param step 0 when the turn starts, then one more for every time the model is asked again
 * @param toolResults the results that came in since the previous step; empty at step 0
 * @param history every stored event of the session so far, oldest first
 * @param memory the memory stores the session has mounted, as they are now
 */
public record ModelContext(
        String sessionId,
        AgentSpec agent,
        Map<String, String> sessionMetadata,
        String userMessage,
        int step,
        List<ToolOutcome> toolResults,
        List<CmaEvent> history,
        List<Mounted> memory) {

    /**
     * A memory store as the agent finds it in its sandbox.
     *
     * @param dir where it is mounted, such as {@code /mnt/memory/notes}
     * @param files the content of each memory, by its path in the store
     */
    public record Mounted(String dir, boolean readOnly, Map<String, String> files) {
    }

    /** Where the session's first memory store is mounted; {@code null} when it has none. */
    public String memoryDir() {
        return memory.isEmpty() ? null : memory.getFirst().dir();
    }

    /** What the first memory store holds at {@code path}; {@code null} when it holds nothing there or there is none. */
    public String remembered(String path) {
        return memory.isEmpty() ? null : memory.getFirst().files().get(path);
    }

    /** The result of the call of {@code tool} since the previous step, or {@code null}. */
    public ToolOutcome resultOf(String tool) {
        return toolResults.stream().filter(result -> tool.equals(result.tool())).findFirst().orElse(null);
    }

    /** Every message the session has received, oldest first. */
    public List<String> userMessages() {
        return history.stream()
                .filter(event -> event instanceof CmaEvent.UserMessage)
                .map(event -> ((CmaEvent.UserMessage) event).text())
                .toList();
    }
}
