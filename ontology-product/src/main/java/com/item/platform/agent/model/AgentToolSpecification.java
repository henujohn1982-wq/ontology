package com.item.platform.agent.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 继承langchain4j的ToolSpecification，扩展属性
 */
public class AgentToolSpecification implements Serializable {

    private static final long serialVersionUID = 1L;


    /** Skill business code owning this tool. */
    private String skillCode;
    /** Product line code. */
    private String productCode;
    /** Remote service code used to locate the OpenAPI service. */
    private String serviceCode;
    /** Stable tool identifier, normally OpenAPI operationId. */
    private String toolCode;
    /** Display name. */
    private String toolName;
    /** Capability description shown to the model and administrators. */
    private String description;
    /** Actual endpoint URL used to invoke this tool. */
    private String toolUrl;
    /** HTTP method used to invoke this tool. */
    private String httpMethod;
    /** Tool execution policy: READ_ONLY or REQUIRES_APPROVAL. */
    private boolean requiresExecutionContext;

    public boolean isRequiresExecutionContext() { return requiresExecutionContext; }

    public void setRequiresExecutionContext(boolean requiresExecutionContext) {
        this.requiresExecutionContext = requiresExecutionContext;
    }

    private String securityType = "READ_ONLY";
    /** Tool 输入参数定义。 */
    private List<ToolParameter> parameters = new ArrayList<ToolParameter>();
    /** Optional response-driven UI display preferences, e.g. x-ui-widget. */
    private Map<String, Object> displayPreference = new LinkedHashMap<String, Object>();
    /** Complete input JSON Schema, including UI extensions and conditional validation. */
    private Map<String, Object> inputSchema = new LinkedHashMap<String, Object>();
    /** Explicit opt-in: a confirmed form authorizes submission, business approval stays in DAG. */
    private boolean workflowSubmission;

    public Map<String, Object> getInputSchema() { return inputSchema; }
    public void setInputSchema(Map<String, Object> value) {
        inputSchema = value == null ? new LinkedHashMap<String, Object>() : new LinkedHashMap<String, Object>(value);
    }
    public boolean isWorkflowSubmission() { return workflowSubmission; }
    public void setWorkflowSubmission(boolean value) { workflowSubmission = value; }

    public AgentToolSpecification() {
    }


    public String getSkillCode() {
        return skillCode;
    }

    public void setSkillCode(String skillCode) {
        this.skillCode = skillCode;
    }

    public String getProductCode() {
        return productCode;
    }

    public void setProductCode(String productCode) {
        this.productCode = productCode;
    }

    public String getServiceCode() {
        return serviceCode;
    }

    public void setServiceCode(String serviceCode) {
        this.serviceCode = serviceCode;
    }

    public String getToolCode() {
        return toolCode;
    }

    public void setToolCode(String toolCode) {
        this.toolCode = toolCode;
    }

    public String getToolName() {
        return toolName;
    }

    public void setToolName(String toolName) {
        this.toolName = toolName;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getToolUrl() {
        return toolUrl;
    }

    public void setToolUrl(String toolUrl) {
        this.toolUrl = toolUrl;
    }

    public String getHttpMethod() {
        return httpMethod;
    }

    public void setHttpMethod(String httpMethod) {
        this.httpMethod = httpMethod;
    }

    public String getSecurityType() {
        return securityType;
    }

    public void setSecurityType(String securityType) {
        this.securityType = securityType == null || securityType.trim().isEmpty()
                ? "READ_ONLY" : securityType.trim().toUpperCase();
    }

    public List<ToolParameter> getParameters() {
        return parameters;
    }

    public void setParameters(List<ToolParameter> parameters) {
        this.parameters = parameters == null
                ? new ArrayList<ToolParameter>()
                : new ArrayList<ToolParameter>(parameters);
    }

    public Map<String, Object> getDisplayPreference() {
        return displayPreference;
    }

    public void setDisplayPreference(Map<String, Object> displayPreference) {
        this.displayPreference = displayPreference == null
                ? new LinkedHashMap<String, Object>()
                : new LinkedHashMap<String, Object>(displayPreference);
    }
}
