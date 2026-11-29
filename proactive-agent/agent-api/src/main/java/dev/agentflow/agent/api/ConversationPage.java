package dev.agentflow.agent.api;

import java.util.List;

/** The user's conversations, the one whose state changed last first. */
public record ConversationPage(List<ConversationView> conversations) {
}
