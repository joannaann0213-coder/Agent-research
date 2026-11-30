package dev.agentflow.agent.cma.sdk;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.Timeout;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.beta.agents.AgentCreateParams;
import com.anthropic.models.beta.agents.AgentUpdateParams;
import com.anthropic.models.beta.agents.BetaManagedAgentsAgent;
import com.anthropic.models.beta.agents.BetaManagedAgentsAgentToolset20260401Params;
import com.anthropic.models.beta.agents.BetaManagedAgentsAgentToolsetDefaultConfigParams;
import com.anthropic.models.beta.agents.BetaManagedAgentsAlwaysAllowPolicy;
import com.anthropic.models.beta.agents.BetaManagedAgentsAlwaysAskPolicy;
import com.anthropic.models.beta.agents.BetaManagedAgentsAutoPolicy;
import com.anthropic.models.beta.agents.BetaManagedAgentsCustomToolInputSchema;
import com.anthropic.models.beta.agents.BetaManagedAgentsCustomToolParams;
import com.anthropic.models.beta.agents.BetaManagedAgentsMcpToolConfigParams;
import com.anthropic.models.beta.agents.BetaManagedAgentsMcpToolsetDefaultConfigParams;
import com.anthropic.models.beta.agents.BetaManagedAgentsMcpToolsetParams;
import com.anthropic.models.beta.agents.BetaManagedAgentsModelConfigParams;
import com.anthropic.models.beta.agents.BetaManagedAgentsUrlMcpServerParams;
import com.anthropic.models.beta.agents.BetaManagedAgentsWebFetchToolConfigParams;
import com.anthropic.models.beta.agents.BetaManagedAgentsWebSearchToolConfigParams;
import com.anthropic.models.beta.environments.BetaCloudConfigParams;
import com.anthropic.models.beta.environments.BetaLimitedNetworkParams;
import com.anthropic.models.beta.environments.BetaUnrestrictedNetwork;
import com.anthropic.models.beta.environments.EnvironmentCreateParams;
import com.anthropic.models.beta.environments.EnvironmentUpdateParams;
import com.anthropic.models.beta.BetaCurrency;
import com.anthropic.models.beta.BetaMonetaryAmount;
import com.anthropic.models.beta.memorystores.MemoryStoreCreateParams;
import com.anthropic.models.beta.memorystores.memories.BetaManagedAgentsMemory;
import com.anthropic.models.beta.memorystores.memories.BetaManagedAgentsMemoryListItem;
import com.anthropic.models.beta.memorystores.memories.BetaManagedAgentsMemoryView;
import com.anthropic.models.beta.memorystores.memories.BetaManagedAgentsPrecondition;
import com.anthropic.models.beta.memorystores.memories.MemoryCreateParams;
import com.anthropic.models.beta.memorystores.memories.MemoryDeleteParams;
import com.anthropic.models.beta.memorystores.memories.MemoryListParams;
import com.anthropic.models.beta.memorystores.memories.MemoryRetrieveParams;
import com.anthropic.models.beta.memorystores.memories.MemoryUpdateParams;
import com.anthropic.models.beta.memorystores.memoryversions.BetaManagedAgentsActor;
import com.anthropic.models.beta.memorystores.memoryversions.BetaManagedAgentsMemoryVersion;
import com.anthropic.models.beta.memorystores.memoryversions.BetaManagedAgentsMemoryVersionOperation;
import com.anthropic.models.beta.memorystores.memoryversions.BetaManagedAgentsSessionActor;
import com.anthropic.models.beta.memorystores.memoryversions.MemoryVersionListParams;
import com.anthropic.models.beta.memorystores.memoryversions.MemoryVersionRedactParams;
import com.anthropic.models.beta.sessions.BetaManagedAgentsAgentParams;
import com.anthropic.models.beta.sessions.BetaManagedAgentsMemoryStoreResourceParam;
import com.anthropic.models.beta.sessions.BetaManagedAgentsSession;
import com.anthropic.models.beta.sessions.SessionCreateParams;
import com.anthropic.models.beta.sessions.events.BetaManagedAgentsSendSessionEvents;
import com.anthropic.models.beta.sessions.events.BetaManagedAgentsSessionEvent;
import com.anthropic.models.beta.sessions.events.BetaManagedAgentsStreamSessionEvents;
import com.anthropic.models.beta.sessions.events.BetaManagedAgentsUserCustomToolResultEventParams;
import com.anthropic.models.beta.sessions.events.BetaManagedAgentsUserInterruptEventParams;
import com.anthropic.models.beta.sessions.events.BetaManagedAgentsUserMessageEventParams;
import com.anthropic.models.beta.sessions.events.BetaManagedAgentsUserToolConfirmationEventParams;
import com.anthropic.models.beta.sessions.events.EventListParams;
import com.anthropic.models.beta.sessions.events.EventSendParams;
import dev.agentflow.agent.cma.AgentRef;
import dev.agentflow.agent.cma.AgentSpec;
import dev.agentflow.agent.cma.AgentSpec.ToolPolicy;
import dev.agentflow.agent.cma.CmaEvent;
import dev.agentflow.agent.cma.CmaException;
import dev.agentflow.agent.cma.CmaException.Kind;
import dev.agentflow.agent.cma.EnvironmentSpec;
import dev.agentflow.agent.cma.EventStream;
import dev.agentflow.agent.cma.ManagedAgents;
import dev.agentflow.agent.cma.McpCredential;
import dev.agentflow.agent.cma.Memory;
import dev.agentflow.agent.cma.MemoryVersion;
import dev.agentflow.agent.cma.Outgoing;
import dev.agentflow.agent.cma.SessionInfo;
import dev.agentflow.agent.cma.SessionSpec;
import com.anthropic.models.beta.vaults.VaultCreateParams;
import com.anthropic.models.beta.vaults.credentials.BetaManagedAgentsCredential;
import com.anthropic.models.beta.vaults.credentials.BetaManagedAgentsMcpOAuthCreateParams;
import com.anthropic.models.beta.vaults.credentials.BetaManagedAgentsMcpOAuthRefreshParams;
import com.anthropic.models.beta.vaults.credentials.BetaManagedAgentsStaticBearerCreateParams;
import com.anthropic.models.beta.vaults.credentials.BetaManagedAgentsStaticBearerUpdateParams;
import com.anthropic.models.beta.vaults.credentials.BetaManagedAgentsTokenEndpointAuthNoneParam;
import com.anthropic.models.beta.vaults.credentials.CredentialArchiveParams;
import com.anthropic.models.beta.vaults.credentials.CredentialCreateParams;
import com.anthropic.models.beta.vaults.credentials.CredentialListParams;
import com.anthropic.models.beta.vaults.credentials.CredentialUpdateParams;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

/**
 * The port to Claude Managed Agents over the official Java SDK.
 *
 * <p>Calls that read are retried by the SDK. Calls that send events are not: a send that timed out
 * may have been delivered, and sending it again would hand the agent the same message twice. The
 * caller decides what to do, see {@link CmaException#maybeDelivered()}.
 */
public final class SdkManagedAgents implements ManagedAgents, AutoCloseable {

    /** A stream is silent between events except for heartbeats; without any of them for this long it counts as lost. */
    private static final Duration STREAM_SILENCE = Duration.ofMinutes(2);
    private static final Duration STREAM_LIFETIME = Duration.ofHours(2);
    private static final int EVENTS_PER_PAGE = 1000;

    /** For reads and for changes that come out the same when made again: the SDK retries them. */
    private final AnthropicClient client;
    /**
     * For what is not the same when made again: what is sent into a session, and what is created. An
     * answer that is lost would make the SDK create a second one; the caller is told instead.
     */
    private final AnthropicClient once;
    private final AnthropicClient streaming;

    /**
     * @param client a configured SDK client. It is closed by {@link #close()}
     */
    public SdkManagedAgents(AnthropicClient client) {
        this.client = client;
        this.once = client.withOptions(options -> options.maxRetries(0));
        this.streaming = client.withOptions(options -> options.maxRetries(0)
                .timeout(Timeout.builder().read(STREAM_SILENCE).request(STREAM_LIFETIME).build()));
    }

    /**
     * Connects with an API key. Nothing is read from the process environment: the key and the
     * address are exactly the ones given here.
     *
     * @param baseUrl the address of the API; {@code null} for {@code https://api.anthropic.com}
     * @param requestTimeout how long one ordinary call may take
     */
    public static SdkManagedAgents connect(String apiKey, String baseUrl, Duration requestTimeout) {
        return new SdkManagedAgents(AnthropicOkHttpClient.builder()
                .apiKey(apiKey)
                .baseUrl(baseUrl == null ? "https://api.anthropic.com" : baseUrl)
                .timeout(requestTimeout)
                .build());
    }

    @Override
    public void close() {
        client.close();
    }

    // ================================================================ set-up

    @Override
    public String createEnvironment(EnvironmentSpec spec) {
        return call(() -> {
            EnvironmentCreateParams.Builder params = EnvironmentCreateParams.builder()
                    .name(spec.name())
                    .config(cloud(spec));
            if (spec.description() != null) {
                params.description(spec.description());
            }
            if (!spec.metadata().isEmpty()) {
                EnvironmentCreateParams.Metadata.Builder metadata = EnvironmentCreateParams.Metadata.builder();
                spec.metadata().forEach((key, value) -> metadata.putAdditionalProperty(key, JsonValue.from(value)));
                params.metadata(metadata.build());
            }
            return once.beta().environments().create(params.build()).id();
        });
    }

    @Override
    public void updateEnvironment(String environmentId, EnvironmentSpec spec) {
        call(() -> {
            EnvironmentUpdateParams.Builder params = EnvironmentUpdateParams.builder()
                    .name(spec.name())
                    .config(cloud(spec));
            if (spec.description() != null) {
                params.description(spec.description());
            }
            return client.beta().environments().update(environmentId, params.build());
        });
    }

    private static BetaCloudConfigParams cloud(EnvironmentSpec spec) {
        BetaCloudConfigParams.Builder config = BetaCloudConfigParams.builder();
        if (spec.unrestricted()) {
            config.networking(BetaUnrestrictedNetwork.builder().build());
        } else {
            config.networking(BetaLimitedNetworkParams.builder()
                    .allowedHosts(spec.allowedHosts())
                    .allowMcpServers(spec.allowMcpServers())
                    .allowPackageManagers(spec.allowPackageManagers())
                    .build());
        }
        return config.build();
    }

    @Override
    public AgentRef createAgent(AgentSpec spec) {
        return call(() -> {
            AgentCreateParams.Builder params = AgentCreateParams.builder()
                    .name(spec.name())
                    .model(model(spec));
            if (spec.description() != null) {
                params.description(spec.description());
            }
            if (spec.system() != null) {
                params.system(spec.system());
            }
            if (spec.sandbox() != null) {
                params.addTool(sandbox(spec.sandbox()));
            }
            for (AgentSpec.McpServer server : spec.mcpServers()) {
                params.addMcpServer(mcpServer(server));
                params.addTool(mcpToolset(server));
            }
            for (AgentSpec.CustomTool tool : spec.customTools()) {
                params.addTool(customTool(tool));
            }
            if (!spec.metadata().isEmpty()) {
                AgentCreateParams.Metadata.Builder metadata = AgentCreateParams.Metadata.builder();
                spec.metadata().forEach((key, value) -> metadata.putAdditionalProperty(key, JsonValue.from(value)));
                params.metadata(metadata.build());
            }
            BetaManagedAgentsAgent agent = once.beta().agents().create(params.build());
            return new AgentRef(agent.id(), agent.version());
        });
    }

    @Override
    public AgentRef updateAgent(AgentRef current, AgentSpec spec) {
        return call(() -> {
            // An update replaces the lists as a whole, so every tool and server is sent again.
            List<AgentUpdateParams.Tool> tools = new ArrayList<>();
            if (spec.sandbox() != null) {
                tools.add(AgentUpdateParams.Tool.ofAgentToolset20260401(sandbox(spec.sandbox())));
            }
            for (AgentSpec.McpServer server : spec.mcpServers()) {
                tools.add(AgentUpdateParams.Tool.ofMcpToolset(mcpToolset(server)));
            }
            for (AgentSpec.CustomTool tool : spec.customTools()) {
                tools.add(AgentUpdateParams.Tool.ofCustom(customTool(tool)));
            }
            AgentUpdateParams.Builder params = AgentUpdateParams.builder()
                    .version(current.version())
                    .name(spec.name())
                    .model(model(spec))
                    .description(Optional.ofNullable(spec.description()))
                    .system(Optional.ofNullable(spec.system()))
                    .tools(tools)
                    .mcpServers(spec.mcpServers().stream().map(SdkManagedAgents::mcpServer).toList());
            AgentUpdateParams.Metadata.Builder metadata = AgentUpdateParams.Metadata.builder();
            spec.metadata().forEach((key, value) -> metadata.putAdditionalProperty(key, JsonValue.from(value)));
            params.metadata(metadata.build());
            BetaManagedAgentsAgent agent = client.beta().agents().update(current.id(), params.build());
            return new AgentRef(agent.id(), agent.version());
        });
    }

    @Override
    public AgentRef getAgent(String agentId) {
        return call(() -> {
            BetaManagedAgentsAgent agent = client.beta().agents().retrieve(agentId);
            return new AgentRef(agent.id(), agent.version());
        });
    }

    private static BetaManagedAgentsModelConfigParams model(AgentSpec spec) {
        BetaManagedAgentsModelConfigParams.Builder model = BetaManagedAgentsModelConfigParams.builder().id(spec.model());
        if (spec.effort() != null) {
            model.effort(BetaManagedAgentsModelConfigParams.Effort.BetaManagedAgentsEffortLevel.of(spec.effort()));
        }
        return model.build();
    }

    private static BetaManagedAgentsAgentToolset20260401Params sandbox(AgentSpec.Sandbox sandbox) {
        BetaManagedAgentsAgentToolsetDefaultConfigParams.Builder defaults =
                BetaManagedAgentsAgentToolsetDefaultConfigParams.builder();
        switch (sandbox.policy()) {
            case ALWAYS_ALLOW -> defaults.permissionPolicy(BetaManagedAgentsAlwaysAllowPolicy.builder().build());
            case ALWAYS_ASK -> defaults.permissionPolicy(BetaManagedAgentsAlwaysAskPolicy.builder().build());
            case AUTO -> defaults.permissionPolicy(BetaManagedAgentsAutoPolicy.builder().build());
        }
        // The two web tools are always listed, so that leaving one out can never switch it on.
        return BetaManagedAgentsAgentToolset20260401Params.builder()
                .defaultConfig(defaults.build())
                .addConfig(BetaManagedAgentsWebFetchToolConfigParams.builder().enabled(sandbox.webFetch()).build())
                .addConfig(BetaManagedAgentsWebSearchToolConfigParams.builder().enabled(sandbox.webSearch()).build())
                .build();
    }

    private static BetaManagedAgentsUrlMcpServerParams mcpServer(AgentSpec.McpServer server) {
        return BetaManagedAgentsUrlMcpServerParams.builder().name(server.name()).url(server.url()).build();
    }

    private static BetaManagedAgentsMcpToolsetParams mcpToolset(AgentSpec.McpServer server) {
        BetaManagedAgentsMcpToolsetDefaultConfigParams.Builder defaults =
                BetaManagedAgentsMcpToolsetDefaultConfigParams.builder();
        ToolPolicy policy = server.policy() == null ? ToolPolicy.ALWAYS_ASK : server.policy();
        switch (policy) {
            case ALWAYS_ALLOW -> defaults.permissionPolicy(BetaManagedAgentsAlwaysAllowPolicy.builder().build());
            case ALWAYS_ASK -> defaults.permissionPolicy(BetaManagedAgentsAlwaysAskPolicy.builder().build());
            case AUTO -> defaults.permissionPolicy(BetaManagedAgentsAutoPolicy.builder().build());
        }
        BetaManagedAgentsMcpToolsetParams.Builder toolset = BetaManagedAgentsMcpToolsetParams.builder()
                .mcpServerName(server.name())
                .defaultConfig(defaults.build());
        // The tools whose policy is not the server's. In the order of their names, so that the same set is sent the same way.
        new java.util.TreeMap<>(server.tools()).forEach((tool, own) -> {
            BetaManagedAgentsMcpToolConfigParams.Builder config = BetaManagedAgentsMcpToolConfigParams.builder().name(tool);
            switch (own) {
                case ALWAYS_ALLOW -> config.permissionPolicy(BetaManagedAgentsAlwaysAllowPolicy.builder().build());
                case ALWAYS_ASK -> config.permissionPolicy(BetaManagedAgentsAlwaysAskPolicy.builder().build());
                case AUTO -> config.permissionPolicy(BetaManagedAgentsAutoPolicy.builder().build());
            }
            toolset.addConfig(config.build());
        });
        return toolset.build();
    }

    private static BetaManagedAgentsCustomToolParams customTool(AgentSpec.CustomTool tool) {
        JsonNode schema = tool.inputSchema();
        BetaManagedAgentsCustomToolInputSchema.Builder input = BetaManagedAgentsCustomToolInputSchema.builder();
        BetaManagedAgentsCustomToolInputSchema.Properties.Builder properties =
                BetaManagedAgentsCustomToolInputSchema.Properties.builder();
        schema.path("properties").properties()
                .forEach(property -> properties.putAdditionalProperty(property.getKey(), SdkEvents.sdkValue(property.getValue())));
        input.properties(properties.build());
        List<String> required = new ArrayList<>();
        schema.path("required").forEach(name -> required.add(name.asString()));
        input.required(required);
        // Anything else the schema says, such as additionalProperties, is passed through as it is.
        schema.properties().forEach(entry -> {
            if (!List.of("type", "properties", "required").contains(entry.getKey())) {
                input.putAdditionalProperty(entry.getKey(), SdkEvents.sdkValue(entry.getValue()));
            }
        });
        return BetaManagedAgentsCustomToolParams.builder()
                .name(tool.name())
                .description(tool.description())
                .inputSchema(input.build())
                .build();
    }

    // ================================================================ sessions

    @Override
    public String createSession(SessionSpec spec) {
        return call(() -> {
            SessionCreateParams.Builder params = SessionCreateParams.builder()
                    .agent(BetaManagedAgentsAgentParams.builder()
                            .id(spec.agent().id())
                            .version(spec.agent().version())
                            .build())
                    .environmentId(spec.environmentId());
            if (spec.title() != null) {
                params.title(spec.title());
            }
            if (!spec.metadata().isEmpty()) {
                SessionCreateParams.Metadata.Builder metadata = SessionCreateParams.Metadata.builder();
                spec.metadata().forEach((key, value) -> metadata.putAdditionalProperty(key, JsonValue.from(value)));
                params.metadata(metadata.build());
            }
            if (!spec.vaultIds().isEmpty()) {
                params.vaultIds(spec.vaultIds());
            }
            for (SessionSpec.MemoryMount mount : spec.memory()) {
                BetaManagedAgentsMemoryStoreResourceParam.Builder resource = BetaManagedAgentsMemoryStoreResourceParam.builder()
                        .memoryStoreId(mount.storeId())
                        .access(mount.readOnly() ? BetaManagedAgentsMemoryStoreResourceParam.Access.READ_ONLY
                                : BetaManagedAgentsMemoryStoreResourceParam.Access.READ_WRITE);
                if (mount.instructions() != null) {
                    resource.instructions(mount.instructions());
                }
                params.addResource(resource.build());
            }
            if (spec.budgetUsd() != null) {
                params.limitBudget(BetaMonetaryAmount.builder().amount(spec.budgetUsd().toPlainString()).currency(BetaCurrency.USD).build());
            }
            return once.beta().sessions().create(params.build()).id();
        });
    }

    @Override
    public SessionInfo getSession(String sessionId) {
        return call(() -> {
            BetaManagedAgentsSession session = client.beta().sessions().retrieve(sessionId);
            SessionInfo.Status status = switch (session.status().asString()) {
                case "idle" -> SessionInfo.Status.IDLE;
                case "running" -> SessionInfo.Status.RUNNING;
                case "rescheduling" -> SessionInfo.Status.RESCHEDULING;
                case "terminated" -> SessionInfo.Status.TERMINATED;
                default -> SessionInfo.Status.UNKNOWN;
            };
            // Amounts are in minor units, as a string of digits. The platform has no currency but US dollars yet.
            Long listCostCents = session.usage().listCost()
                    .filter(cost -> "USD".equals(cost.currency().asString()) && cost.amount().matches("\\d{1,15}"))
                    .map(cost -> Long.parseLong(cost.amount()))
                    .orElse(null);
            return new SessionInfo(session.id(), status, session.archivedAt().isPresent(),
                    new AgentRef(session.agent().id(), session.agent().version()),
                    SdkEvents.strings(session.metadata()._additionalProperties()), listCostCents);
        });
    }

    @Override
    public List<CmaEvent> listEvents(String sessionId, Instant createdSince) {
        return call(() -> {
            EventListParams.Builder params = EventListParams.builder()
                    .order(EventListParams.Order.ASC)
                    .limit(EVENTS_PER_PAGE);
            if (createdSince != null) {
                params.createdAtGte(OffsetDateTime.ofInstant(createdSince, ZoneOffset.UTC));
            }
            List<CmaEvent> events = new ArrayList<>();
            for (BetaManagedAgentsSessionEvent event
                    : client.beta().sessions().events().list(sessionId, params.build()).autoPager()) {
                events.add(SdkEvents.of(event));
            }
            return events;
        });
    }

    @Override
    public EventStream openStream(String sessionId) {
        return call(() -> new SdkStream(sessionId, streaming.beta().sessions().events().streamStreaming(sessionId)));
    }

    @Override
    public List<CmaEvent> send(String sessionId, List<Outgoing> events) {
        return call(() -> {
            EventSendParams.Builder params = EventSendParams.builder();
            for (Outgoing event : events) {
                switch (event) {
                    case Outgoing.UserMessage message -> params.addEvent(
                            BetaManagedAgentsUserMessageEventParams.builder().addTextContent(message.text()).build());
                    case Outgoing.Interrupt interrupt -> params.addEvent(
                            BetaManagedAgentsUserInterruptEventParams.builder().build());
                    case Outgoing.ToolConfirmation confirmation -> {
                        BetaManagedAgentsUserToolConfirmationEventParams.Builder answer =
                                BetaManagedAgentsUserToolConfirmationEventParams.builder()
                                        .toolUseId(confirmation.toolUseId())
                                        .result(confirmation.allow()
                                                ? BetaManagedAgentsUserToolConfirmationEventParams.Result.ALLOW
                                                : BetaManagedAgentsUserToolConfirmationEventParams.Result.DENY);
                        if (!confirmation.allow() && confirmation.denyMessage() != null) {
                            answer.denyMessage(confirmation.denyMessage());
                        }
                        params.addEvent(answer.build());
                    }
                    case Outgoing.CustomToolResult result -> params.addEvent(
                            BetaManagedAgentsUserCustomToolResultEventParams.builder()
                                    .customToolUseId(result.customToolUseId())
                                    .addTextContent(result.text())
                                    .isError(result.error())
                                    .build());
                }
            }
            BetaManagedAgentsSendSessionEvents sent = once.beta().sessions().events().send(sessionId, params.build());
            return sent.data().orElse(List.of()).stream().map(SdkEvents::of).toList();
        });
    }

    // ================================================================ credentials

    @Override
    public String createVault(String displayName, Map<String, String> metadata) {
        return call(() -> {
            VaultCreateParams.Builder params = VaultCreateParams.builder().displayName(displayName);
            if (!metadata.isEmpty()) {
                VaultCreateParams.Metadata.Builder tags = VaultCreateParams.Metadata.builder();
                metadata.forEach((key, value) -> tags.putAdditionalProperty(key, JsonValue.from(value)));
                params.metadata(tags.build());
            }
            return once.beta().vaults().create(params.build()).id();
        });
    }

    @Override
    public String createCredential(String vaultId, McpCredential credential) {
        return call(() -> {
            CredentialCreateParams.Builder params = CredentialCreateParams.builder().vaultId(vaultId);
            if (credential.displayName() != null) {
                params.displayName(credential.displayName());
            }
            if (credential.bearerToken() != null) {
                params.auth(BetaManagedAgentsStaticBearerCreateParams.builder()
                        .mcpServerUrl(credential.mcpServerUrl()).token(credential.bearerToken()).build());
            } else {
                McpCredential.OAuth oauth = credential.oauth();
                BetaManagedAgentsMcpOAuthCreateParams.Builder auth = BetaManagedAgentsMcpOAuthCreateParams.builder()
                        .mcpServerUrl(credential.mcpServerUrl()).accessToken(oauth.accessToken());
                if (oauth.expiresAt() != null) {
                    auth.expiresAt(OffsetDateTime.ofInstant(oauth.expiresAt(), ZoneOffset.UTC));
                }
                if (oauth.refresh() != null) {
                    McpCredential.Refresh refresh = oauth.refresh();
                    BetaManagedAgentsMcpOAuthRefreshParams.Builder renewal = BetaManagedAgentsMcpOAuthRefreshParams.builder()
                            .refreshToken(refresh.refreshToken()).clientId(refresh.clientId()).tokenEndpoint(refresh.tokenEndpoint());
                    switch (refresh.tokenEndpointAuth() == null ? "none" : refresh.tokenEndpointAuth()) {
                        case "client_secret_basic" -> renewal.clientSecretBasicTokenEndpointAuth(refresh.clientSecret());
                        case "client_secret_post" -> renewal.clientSecretPostTokenEndpointAuth(refresh.clientSecret());
                        default -> renewal.tokenEndpointAuth(BetaManagedAgentsTokenEndpointAuthNoneParam.builder().build());
                    }
                    if (refresh.scope() != null) {
                        renewal.scope(refresh.scope());
                    }
                    auth.refresh(renewal.build());
                }
                params.auth(auth.build());
            }
            // Not repeated behind the caller's back: a repeat after a lost answer would meet the first one.
            return once.beta().vaults().credentials().create(params.build()).id();
        });
    }

    @Override
    public void updateCredential(String vaultId, String credentialId, String bearerToken) {
        call(() -> client.beta().vaults().credentials().update(CredentialUpdateParams.builder()
                .vaultId(vaultId).credentialId(credentialId)
                .auth(BetaManagedAgentsStaticBearerUpdateParams.builder().token(bearerToken).build())
                .build()));
    }

    @Override
    public void archiveCredential(String vaultId, String credentialId) {
        call(() -> client.beta().vaults().credentials().archive(CredentialArchiveParams.builder()
                .vaultId(vaultId).credentialId(credentialId).build()));
    }

    @Override
    public List<McpCredential.Stored> listCredentials(String vaultId) {
        return call(() -> {
            List<McpCredential.Stored> stored = new ArrayList<>();
            for (BetaManagedAgentsCredential credential : client.beta().vaults().credentials()
                    .list(CredentialListParams.builder().vaultId(vaultId).build()).autoPager()) {
                stored.add(new McpCredential.Stored(credential.id(), credential.auth().mcpServerUrl().orElse(null),
                        credential.archivedAt().isPresent()));
            }
            return stored;
        });
    }

    // ================================================================ memory

    @Override
    public String createMemoryStore(String name, String description, Map<String, String> metadata) {
        return call(() -> {
            MemoryStoreCreateParams.Builder params = MemoryStoreCreateParams.builder().name(name);
            if (description != null) {
                params.description(description);
            }
            if (!metadata.isEmpty()) {
                MemoryStoreCreateParams.Metadata.Builder tags = MemoryStoreCreateParams.Metadata.builder();
                metadata.forEach((key, value) -> tags.putAdditionalProperty(key, JsonValue.from(value)));
                params.metadata(tags.build());
            }
            return once.beta().memoryStores().create(params.build()).id();
        });
    }

    @Override
    public List<Memory> listMemories(String storeId) {
        return call(() -> {
            List<Memory> memories = new ArrayList<>();
            listUnder(storeId, null, memories, new java.util.HashSet<>());
            memories.sort(java.util.Comparator.comparing(Memory::path));
            return memories;
        });
    }

    /**
     * Lists the memories under a path. Where the platform answers with a prefix, a directory of
     * memories that it did not walk into, the memories under it are listed in turn.
     */
    private void listUnder(String storeId, String prefix, List<Memory> into, java.util.Set<String> walked) {
        MemoryListParams.Builder params = MemoryListParams.builder().memoryStoreId(storeId).view(BetaManagedAgentsMemoryView.FULL);
        if (prefix != null) {
            params.pathPrefix(prefix);
        }
        for (BetaManagedAgentsMemoryListItem item : client.beta().memoryStores().memories().list(params.build()).autoPager()) {
            item.memory().ifPresent(memory -> into.add(memoryOf(memory)));
            item.memoryPrefix().ifPresent(directory -> {
                String under = directory.path().endsWith("/") ? directory.path() : directory.path() + "/";
                if ((prefix == null || under.length() > prefix.length()) && walked.add(under)) {
                    listUnder(storeId, under, into, walked);
                }
            });
        }
    }

    @Override
    public Memory getMemory(String storeId, String memoryId) {
        return call(() -> memoryOf(client.beta().memoryStores().memories().retrieve(MemoryRetrieveParams.builder()
                .memoryStoreId(storeId).memoryId(memoryId).view(BetaManagedAgentsMemoryView.FULL).build())));
    }

    @Override
    public Memory createMemory(String storeId, String path, String content) {
        return call(() -> memoryOf(once.beta().memoryStores().memories().create(MemoryCreateParams.builder()
                .memoryStoreId(storeId).path(path).content(content).view(BetaManagedAgentsMemoryView.FULL).build())));
    }

    @Override
    public Memory updateMemory(String storeId, String memoryId, String path, String content, String expectedSha256) {
        return call(() -> {
            MemoryUpdateParams.Builder params = MemoryUpdateParams.builder().memoryStoreId(storeId).memoryId(memoryId)
                    .view(BetaManagedAgentsMemoryView.FULL);
            if (path != null) {
                params.path(path);
            }
            if (content != null) {
                params.content(content);
            }
            if (expectedSha256 != null) {
                params.precondition(BetaManagedAgentsPrecondition.builder().type(JsonValue.from("content_sha256"))
                        .contentSha256(expectedSha256).build());
            }
            // A change that depends on the content is not made again: made twice, the second would find the content
            // it made itself, and fail.
            return memoryOf((expectedSha256 == null ? client : once).beta().memoryStores().memories().update(params.build()));
        });
    }

    @Override
    public void deleteMemory(String storeId, String memoryId) {
        call(() -> client.beta().memoryStores().memories()
                .delete(MemoryDeleteParams.builder().memoryStoreId(storeId).memoryId(memoryId).build()));
    }

    @Override
    public List<MemoryVersion> listMemoryVersions(String storeId, String memoryId, String sessionId, Instant createdSince) {
        return call(() -> {
            MemoryVersionListParams.Builder params = MemoryVersionListParams.builder().memoryStoreId(storeId);
            if (memoryId != null) {
                params.memoryId(memoryId);
            }
            if (sessionId != null) {
                params.sessionId(sessionId);
            }
            if (createdSince != null) {
                params.createdAtGte(createdSince.atOffset(ZoneOffset.UTC));
            }
            List<MemoryVersion> versions = new ArrayList<>();
            for (BetaManagedAgentsMemoryVersion version : client.beta().memoryStores().memoryVersions().list(params.build())
                    .autoPager()) {
                versions.add(new MemoryVersion(version.id(), version.memoryId(), operationOf(version.operation()),
                        version.path().orElse(null),
                        version.createdBy().flatMap(BetaManagedAgentsActor::session).map(BetaManagedAgentsSessionActor::sessionId)
                                .orElse(null),
                        version.createdAt().toInstant(), version.redactedAt().isPresent()));
            }
            return versions;
        });
    }

    private static MemoryVersion.Operation operationOf(BetaManagedAgentsMemoryVersionOperation operation) {
        return switch (operation.value()) {
            case CREATED -> MemoryVersion.Operation.CREATED;
            case DELETED -> MemoryVersion.Operation.DELETED;
            default -> MemoryVersion.Operation.MODIFIED;
        };
    }

    @Override
    public void deleteMemoryStore(String storeId) {
        call(() -> client.beta().memoryStores().delete(storeId));
    }

    @Override
    public void deleteVault(String vaultId) {
        call(() -> client.beta().vaults().delete(vaultId));
    }

    @Override
    public void deleteSession(String sessionId) {
        call(() -> client.beta().sessions().delete(sessionId));
    }

    @Override
    public void redactMemoryVersion(String storeId, String versionId) {
        call(() -> client.beta().memoryStores().memoryVersions()
                .redact(MemoryVersionRedactParams.builder().memoryStoreId(storeId).memoryVersionId(versionId).build()));
    }

    private static Memory memoryOf(BetaManagedAgentsMemory memory) {
        return new Memory(memory.id(), memory.path(), memory.content().orElse(null), memory.contentSha256(),
                memory.contentSizeBytes(), memory.createdAt().toInstant(), memory.updatedAt().toInstant());
    }

    // ================================================================ errors

    private static <T> T call(Supplier<T> request) {
        try {
            return request.get();
        } catch (AnthropicException e) {
            throw translate(e);
        }
    }

    static CmaException translate(AnthropicException error) {
        if (error instanceof AnthropicServiceException response) {
            int status = response.statusCode();
            boolean overloaded = status == 529
                    || response.errorType().map(type -> "overloaded_error".equals(type.asString())).orElse(false);
            Kind kind = overloaded ? Kind.OVERLOADED : switch (status) {
                case 401, 403 -> Kind.UNAUTHORIZED;
                case 404 -> Kind.NOT_FOUND;
                case 409 -> Kind.CONFLICT;
                case 429 -> Kind.RATE_LIMITED;
                default -> status >= 500 ? Kind.SERVER : Kind.INVALID_REQUEST;
            };
            return new CmaException(kind, status, response.errorType().map(type -> type.asString()).orElse(null),
                    response.apiMessage().orElse(String.valueOf(response.getMessage())), retryAfter(response), error);
        }
        // No response at all: a refused or broken connection, a timeout, or an answer that could not be read.
        return CmaException.connection(String.valueOf(error.getMessage()), error);
    }

    private static Duration retryAfter(AnthropicServiceException response) {
        for (String value : response.headers().values("retry-after")) {
            try {
                return Duration.ofMillis(Math.round(Double.parseDouble(value.trim()) * 1000));
            } catch (NumberFormatException e) {
                // an HTTP date is allowed here too; the caller then falls back to its own delay
            }
        }
        return null;
    }

    // ================================================================ the stream

    /**
     * The SDK's stream is a blocking iterator. A thread of its own drains it into a queue, so that
     * the reader can wait with a time limit and do other things in between.
     */
    private static final class SdkStream implements EventStream {

        private record End(Throwable cause) {
        }

        private final String sessionId;
        private final StreamResponse<BetaManagedAgentsStreamSessionEvents> response;
        private final LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        private volatile boolean closed;

        SdkStream(String sessionId, StreamResponse<BetaManagedAgentsStreamSessionEvents> response) {
            this.sessionId = sessionId;
            this.response = response;
            Thread.ofVirtual().name("cma-stream-" + sessionId).start(this::pump);
        }

        private void pump() {
            try {
                for (BetaManagedAgentsStreamSessionEvents event : response) {
                    CmaEvent converted = SdkEvents.of(event);
                    if (converted != null) {
                        queue.add(converted);
                    }
                }
                queue.add(new End(null));
            } catch (RuntimeException e) {
                queue.add(new End(e));
            }
        }

        @Override
        public Optional<CmaEvent> poll(Duration timeout) {
            if (closed) {
                throw CmaException.connection("the stream is closed", null);
            }
            Object next;
            try {
                next = queue.poll(timeout.toNanos(), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw CmaException.connection("interrupted while waiting for an event", e);
            }
            if (next instanceof End end) {
                closed = true;
                response.close();
                throw CmaException.connection("the stream of session " + sessionId
                        + (end.cause() == null ? " ended" : " was lost: " + end.cause().getMessage()), end.cause());
            }
            return Optional.ofNullable((CmaEvent) next);
        }

        @Override
        public void close() {
            closed = true;
            response.close();
        }
    }
}
