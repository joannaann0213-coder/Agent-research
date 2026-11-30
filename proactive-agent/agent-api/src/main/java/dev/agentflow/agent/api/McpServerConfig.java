package dev.agentflow.agent.api;

/**
 * A third-party system the agent reaches over MCP. Its credential is not part of the agent's
 * configuration; it is stored separately.
 *
 * @param name a short name, unique within the agent
 * @param url the server's HTTPS endpoint
 * @param approval when a call of one of its tools needs somebody's approval: {@code always_ask},
 *     {@code auto} (the platform judges each call) or {@code always_allow}
 * @param approver who approves: {@code app} (the application's back end) or {@code user} (the end
 *     user, in the application's client)
 * @param reversibleTools the tools whose effect can be undone, such as one that reads or drafts or
 *     archives. Every other tool counts as one that cannot be undone: the agent uses it for what the
 *     user asked, and on its own initiative only once the approver has agreed
 */
public record McpServerConfig(String name, String url, String approval, String approver, java.util.List<String> reversibleTools) {

    public McpServerConfig {
        reversibleTools = reversibleTools == null ? java.util.List.of() : java.util.List.copyOf(reversibleTools);
    }

    public McpServerConfig(String name, String url, String approval, String approver) {
        this(name, url, approval, approver, null);
    }
}
