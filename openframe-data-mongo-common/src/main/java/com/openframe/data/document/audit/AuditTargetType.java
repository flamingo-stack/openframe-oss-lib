package com.openframe.data.document.audit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

@Getter
@RequiredArgsConstructor
public enum AuditTargetType {
    AI_AGENT_CONFIG("AI assistant settings"),
    AI_CLIENT_VIEW("Fae appearance"),
    AI_CONFIG("AI settings"),
    AI_MODEL_CONFIG("AI model settings"),
    AI_ORGANIZATION_CLIENT_CONFIG("Customer Fae settings"),
    AI_TOOL("AI action"),
    ANNOUNCEMENT("Announcement"),
    API_KEY("API key"),
    APPROVAL_REQUEST("AI approval"),
    APPROVAL_RULE("AI approval rule"),
    BASE_AI_POLICY("Base AI policy"),
    BASE_AI_RULE("Base AI rule"),
    BILLING_PLAN("Billing plan"),
    BLOCKED_EMAIL("Blocked email"),
    BLOCKED_EMAIL_DOMAIN("Blocked email domain"),
    BRANDING("Branding"),
    CHAT_ATTACHMENT("Chat attachment"),
    CUSTOMER_USER("End user"),
    DEVICE("Device"),
    DIALOG("AI chat"),
    DIRECTORY_CONNECTION("Directory connection"),
    DIRECTORY_GROUP("Directory group"),
    DIRECTORY_USER("Directory user"),
    DISK_ENCRYPTION("Disk encryption"),
    EXECUTION("Run"),
    FLEET_LABEL("Fleet label"),
    FLEET_POLICY("Fleet policy"),
    FLEET_PROFILE("Fleet profile"),
    FLEET_QUERY("Fleet query"),
    FLEET_SCRIPT("Fleet script"),
    FLEET_SOFTWARE("Fleet software"),
    GUARDRAIL_POLICY("Guardrail policy"),
    IMAGE("Image"),
    INCIDENT_SETTINGS("Incident settings"),
    INSIGHT("Insight"),
    INSIGHT_CHECK("Insight check"),
    INSIGHT_GROUP("Insight group"),
    INSTALL_CODE("Installer file"),
    INTEGRATED_TOOL("Integrated tool"),
    INVITATION("Invitation"),
    INVOICE("Invoice"),
    KB_ARTICLE("KB article"),
    KB_FOLDER("KB folder"),
    LOG("Log"),
    MDM_PROFILE("Windows MDM profile"),
    MEMORY_RULE("Memory rule"),
    MESH_DEVICE_GROUP("MeshCentral device group"),
    OAUTH_CLIENT("OAuth client"),
    ORGANIZATION("Customer"),
    OS_UPDATE("OS update"),
    OS_UPDATE_POLICY("OS update policy"),
    OS_UPDATE_SETTINGS("OS update settings"),
    POLICY_TEMPLATE("AI policy template"),
    PROMO_CODE("Promo code"),
    RECORDING("Recording"),
    REMOTE_ACCESS_POLICY("Remote access policy"),
    REMOTE_ACCESS_REQUEST("Remote access request"),
    REMOTE_SESSION("Remote session"),
    REQUEST("Request"),
    ROLE("Role"),
    SCRIPT("Script"),
    SCRIPT_SCHEDULE("Script schedule"),
    SOFTWARE("Software"),
    SOFTWARE_SCHEDULE("Software schedule"),
    SSO_CONFIG("SSO settings"),
    SUBSCRIPTION("Subscription"),
    TAG("Tag"),
    TENANT("Tenant"),
    TENANT_SLOT("Tenant slot"),
    TENANT_TRUST("Tenant trust level"),
    TICKET("Ticket"),
    TICKET_STATUS("Ticket status"),
    TIME_ENTRY("Time entry"),
    TOKEN_BALANCE("AI token balance"),
    TOOL_ACCOUNT("Tool account"),
    TOOL_AGENT("Tool agent"),
    USER("User"),
    WEBHOOK_ENDPOINT("Webhook endpoint"),
    WEBHOOK_EVENT("Webhook event"),
    WEBHOOK_SETTINGS("Webhook settings");

    private static final Map<String, String> LABELS = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(AuditTargetType::name, AuditTargetType::getLabel));

    private final String label;

    public static String labelOf(String name) {
        return LABELS.getOrDefault(name, name);
    }
}
