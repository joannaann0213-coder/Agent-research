package dev.agentflow.agent.server.profile;

import dev.agentflow.agent.api.AgentProfileRequest;
import dev.agentflow.agent.api.CoordinatorConfig;
import dev.agentflow.agent.api.McpServerConfig;
import dev.agentflow.agent.api.WorkerConfig;
import java.util.ArrayList;
import java.util.List;

/**
 * Nothing holds up a main agent's session: it is the one that serves the user. A tool call that
 * waits there for somebody's approval would, so a main agent's tool servers whose calls can wait
 * are not in its own session. Each of them is a role of its own instead, with an agent of its own
 * behind it, which the service keeps in step with the main agent: the main agent hands it the call
 * like any task, the call waits for its approval in that agent's session, and what came of it is
 * reported to the main agent, which tells the user in its own words.
 *
 * <p>The agents behind these roles are stored like any profile, under a key that no application's
 * agent can have: the main agent's key and the server's name, with {@link #SEPARATOR} between them.
 */
public final class CallRoles {

    /** What separates the main agent's key from the server's name. The keys of an application's agents cannot contain it. */
    public static final String SEPARATOR = "~";

    private CallRoles() {
    }

    /** Whether a call of the server can wait for somebody's approval: under every policy but {@code always_allow}. */
    public static boolean waits(McpServerConfig server) {
        return !"always_allow".equals(server.approval());
    }

    /** The servers in the agent's own session: for a main agent, those whose calls never wait; for any other agent, all of them. */
    public static List<McpServerConfig> ownServers(AgentProfileRequest config) {
        List<McpServerConfig> servers = config.mcpServers() == null ? List.of() : config.mcpServers();
        return config.coordinator() == null ? servers : servers.stream().filter(server -> !waits(server)).toList();
    }

    /** The servers of a main agent whose calls are made in sessions of their own. None for any other agent. */
    public static List<McpServerConfig> heldServers(AgentProfileRequest config) {
        List<McpServerConfig> servers = config.mcpServers() == null ? List.of() : config.mcpServers();
        return config.coordinator() == null ? List.of() : servers.stream().filter(CallRoles::waits).toList();
    }

    /**
     * The main agent's roster as it delegates: its workers, then a role for each of its servers whose
     * calls wait. {@code null} for an agent that is not a main agent.
     */
    public static CoordinatorConfig roster(String agentKey, AgentProfileRequest config) {
        CoordinatorConfig coordinator = config.coordinator();
        if (coordinator == null) {
            return null;
        }
        List<WorkerConfig> workers = new ArrayList<>(coordinator.workers() == null ? List.of() : coordinator.workers());
        for (McpServerConfig server : heldServers(config)) {
            workers.add(role(agentKey, server));
        }
        return new CoordinatorConfig(List.copyOf(workers), coordinator.maxActiveTasks(), coordinator.proactivity());
    }

    /**
     * The role of a server whose calls wait. Its tasks start at once: the approval of the call is the
     * confirmation, and the person is not asked twice.
     */
    static WorkerConfig role(String mainKey, McpServerConfig server) {
        return new WorkerConfig(server.name(), agentKey(mainKey, server.name()), "Makes calls to the tools of " + server.name()
                + " for you, in a session of its own. Each call " + when(server) + " for " + approver(server)
                + "'s approval before it runs, and you stay free for the user meanwhile. Say exactly which call to make, with "
                + "what, and why.", WorkerConfig.ALWAYS_ALLOW);
    }

    /** The server whose calls a main agent hands over under {@code role}, if it is one of those. */
    public static java.util.Optional<McpServerConfig> server(AgentProfileRequest main, String role) {
        return heldServers(main).stream().filter(server -> server.name().equals(role)).findFirst();
    }

    /** The key of the agent that makes a main agent's calls to a server. */
    public static String agentKey(String mainKey, String server) {
        return mainKey + SEPARATOR + server;
    }

    /** Whether the agent is one that makes a main agent's calls to a server. */
    public static boolean isCallAgent(String agentKey) {
        return agentKey != null && agentKey.contains(SEPARATOR);
    }

    /**
     * What the agent that makes a main agent's calls to a server is: the main agent's model, that one
     * server, and the job of making the calls it is handed, exactly, and of reporting what came of them.
     */
    static AgentProfileRequest callAgent(AgentProfileRequest main, McpServerConfig server) {
        String instructions = "You make calls to the tools of " + server.name() + " for " + main.name()
                + ", the agent that looks after the user. Each task says which call to make: make exactly that call, with "
                + "the input it gives or that follows from it, and make no other. The call " + when(server) + " for "
                + approver(server) + "'s approval before it runs; you are told what was decided. When it has run, or was "
                + "declined, end your turn with a report of a sentence or two of what came of it. The main agent reads your "
                + "report; nobody else does. Do not ask anybody anything.";
        String name = main.name() + ": " + server.name();
        return new AgentProfileRequest(name.length() <= 200 ? name : name.substring(0, 200), main.model(), main.effort(),
                instructions, null, List.of(server), main.sessionBudgetUsd(), null, null);
    }

    private static String when(McpServerConfig server) {
        return "auto".equals(server.approval()) ? "may wait" : "waits";
    }

    private static String approver(McpServerConfig server) {
        return "user".equals(server.approver()) ? "the user" : "the application";
    }
}
