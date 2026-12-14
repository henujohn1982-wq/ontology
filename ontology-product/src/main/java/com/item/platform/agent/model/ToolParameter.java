package com.item.platform.agent.model;


import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Tool 的一个输入参数定义。 */
public class ToolParameter implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 参数名。 */
    private String name;
    /** JSON Schema 类型：string、integer、number、boolean、array、object。 */
    private String type;
    /** 参数说明。 */
    private String description;
    /** 是否必填。 */
    private boolean required;
    /** OpenAPI 参数位置：path、query、header、cookie、body。 */
    private String location;
    /** 参数格式，例如 date-time、email、uuid。 */
    private String format;
    /** 默认值。 */
    private Object defaultValue;
    /** 参数示例值，来源于 OpenAPI example。 */
    private Object example;
    /** 枚举可选值。 */
    private List<String> enumValues = new ArrayList<String>();
    /** object 属性或 array 元素的子参数。 */
    private List<ToolParameter> children = new ArrayList<ToolParameter>();
    /** String length constraints from JSON Schema. */
    private Integer minLength;
    private Integer maxLength;
    private String pattern;
    /** Numeric constraints from JSON Schema. */
    private BigDecimal minimum;
    private BigDecimal maximum;
    private Boolean exclusiveMinimum;
    private Boolean exclusiveMaximum;
    /** Array constraints from JSON Schema. */
    private Integer minItems;
    private Integer maxItems;
    private Boolean uniqueItems;
    private Integer minProperties;
    private Integer maxProperties;
    /** Additional OpenAPI semantics used by form rendering and validation. */
    private Boolean nullable;
    private Boolean readOnly;
    private Boolean writeOnly;
    private Boolean deprecated;

    public ToolParameter() {
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public boolean isRequired() {
        return required;
    }

    public void setRequired(boolean required) {
        this.required = required;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public String getFormat() {
        return format;
    }

    public void setFormat(String format) {
        this.format = format;
    }

    public Object getDefaultValue() {
        return defaultValue;
    }

    public void setDefaultValue(Object defaultValue) {
        this.defaultValue = defaultValue;
    }

    public Object getExample() {
        return example;
    }

    public void setExample(Object example) {
        this.example = example;
    }

    public List<String> getEnumValues() {
        return enumValues;
    }

    public void setEnumValues(List<String> enumValues) {
        this.enumValues = enumValues == null
                ? new ArrayList<String>() : new ArrayList<String>(enumValues);
    }

    public List<ToolParameter> getChildren() {
        return children;
    }

    public void setChildren(List<ToolParameter> children) {
        this.children = children == null
                ? new ArrayList<ToolParameter>() : new ArrayList<ToolParameter>(children);
    }

    public Integer getMinLength() { return minLength; }
    public void setMinLength(Integer minLength) { this.minLength = minLength; }
    public Integer getMaxLength() { return maxLength; }
    public void setMaxLength(Integer maxLength) { this.maxLength = maxLength; }
    public String getPattern() { return pattern; }
    public void setPattern(String pattern) { this.pattern = pattern; }
    public BigDecimal getMinimum() { return minimum; }
    public void setMinimum(BigDecimal minimum) { this.minimum = minimum; }
    public BigDecimal getMaximum() { return maximum; }
    public void setMaximum(BigDecimal maximum) { this.maximum = maximum; }
    public Boolean getExclusiveMinimum() { return exclusiveMinimum; }
    public void setExclusiveMinimum(Boolean exclusiveMinimum) { this.exclusiveMinimum = exclusiveMinimum; }
    public Boolean getExclusiveMaximum() { return exclusiveMaximum; }
    public void setExclusiveMaximum(Boolean exclusiveMaximum) { this.exclusiveMaximum = exclusiveMaximum; }
    public Integer getMinItems() { return minItems; }
    public void setMinItems(Integer minItems) { this.minItems = minItems; }
    public Integer getMaxItems() { return maxItems; }
    public void setMaxItems(Integer maxItems) { this.maxItems = maxItems; }
    public Boolean getUniqueItems() { return uniqueItems; }
    public void setUniqueItems(Boolean uniqueItems) { this.uniqueItems = uniqueItems; }
    public Integer getMinProperties() { return minProperties; }
    public void setMinProperties(Integer minProperties) { this.minProperties = minProperties; }
    public Integer getMaxProperties() { return maxProperties; }
    public void setMaxProperties(Integer maxProperties) { this.maxProperties = maxProperties; }
    public Boolean getNullable() { return nullable; }
    public void setNullable(Boolean nullable) { this.nullable = nullable; }
    public Boolean getReadOnly() { return readOnly; }
    public void setReadOnly(Boolean readOnly) { this.readOnly = readOnly; }
    public Boolean getWriteOnly() { return writeOnly; }
    public void setWriteOnly(Boolean writeOnly) { this.writeOnly = writeOnly; }
    public Boolean getDeprecated() { return deprecated; }
    public void setDeprecated(Boolean deprecated) { this.deprecated = deprecated; }
}

