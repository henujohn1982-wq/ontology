package com.item.platform.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Deterministic Tool result rendering extracted from the Agent execution graph. */
final class AgentResultRenderer {

    // Keep the existing log category when moving the rendering implementation.
    private static final Logger log = LoggerFactory.getLogger(AgentExecutionGraph.class);
    private final ObjectMapper objectMapper;

    AgentResultRenderer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 展示标准响应信封中的 data，避免把 success/message 等协议字段当成业务结果。 */
    private JsonNode unwrapResponse(JsonNode root) {
        if (root != null && root.isObject() && root.has("data")
                && root.has("success") && root.get("success").isBoolean()) {
            return root.get("data");
        }
        return root;
    }

    /** 文本模式只展示模型自然语言；模型无可用摘要时给出通用提示，不拼接 JSON 字段路径。 */
    String renderTextResult(String result, String title) {
        String fallback = "查询已完成。请选择数据表格查看完整结构化结果。";
        if (!StringUtils.hasText(result)) {
            return StringUtils.hasText(title) ? "### " + title + "\n\n" + fallback : fallback;
        }
        try {
            JsonNode value = unwrapResponse(objectMapper.readTree(result.trim()));
            if (value != null && value.isTextual() && StringUtils.hasText(value.asText())) {
                String content = value.asText().trim();
                return StringUtils.hasText(title) ? "### " + title + "\n\n" + content : content;
            }
        } catch (Exception ignored) {
            if (isNaturalLanguageResult(result)) {
                return StringUtils.hasText(title) ? "### " + title + "\n\n" + result.trim() : result.trim();
            }
        }
        return StringUtils.hasText(title) ? "### " + title + "\n\n" + fallback : fallback;
    }

    /** 判断模型最终回答是否已经是可直接展示的自然语言，而不是 JSON/代码块。 */
    boolean isNaturalLanguageResult(String content) {
        if (!StringUtils.hasText(content)) return false;
        String text = content.trim();
        if (text.startsWith("{") || text.startsWith("[")) return false;
        if (text.startsWith("```")) return false;
        return !isMarkdownTable(text);
    }

    /** Markdown 表格是结构化结果，不应被当作文本摘要直接透传。 */
    private boolean isMarkdownTable(String text) {
        String[] lines = text.split("\\R");
        for (int index = 0; index + 1 < lines.length; index++) {
            String header = lines[index].trim();
            String separator = lines[index + 1].trim();
            if (header.startsWith("|") && header.endsWith("|")
                    && separator.startsWith("|") && separator.endsWith("|")
                    && separator.matches("\\|\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)+\\|")) {
                return true;
            }
        }
        return false;
    }


    /** Supports flat point arrays and dimension series containing a points array. */
    String renderChart(String result, String displayType, String title) {
        try {
            JsonNode root = unwrapResponse(objectMapper.readTree(result == null ? "{}" : result));
            JsonNode seriesArray = findSeriesArray(root);
            if (seriesArray != null) return renderDimensionChart(seriesArray, displayType, title);
            List<JsonNode> temporalArrays = findTemporalArrays(root);
            if (!temporalArrays.isEmpty()) {
                List<String> rendered = new ArrayList<>();
                for (int index = 0; index < temporalArrays.size(); index++) {
                    String sequenceTitle = index == 0 ? title : title + " - " + (index + 1);
                    String chart = renderTemporalChart(temporalArrays.get(index), displayType, sequenceTitle);
                    if (chart != null) rendered.add(chart);
                }
                return rendered.isEmpty() ? null : String.join("\n", rendered);
            }
            JsonNode points = findPointArray(root);
            return points == null ? null : renderFlatChart(points, displayType, title);
        } catch (Exception exception) {
            log.warn("生成确定性图表失败，保留模型回答: {}", exception.getMessage());
            return null;
        }
    }

    /** 为工具结果生成纯净的 Markdown 表格 */
    String renderTable(String result, String title) {
        try {
            JsonNode root = unwrapResponse(objectMapper.readTree(result == null ? "{}" : result));
            JsonNode seriesArray = findSeriesArray(root);
            if (seriesArray != null) return renderDimensionTable(root, seriesArray, title);
            List<JsonNode> temporalArrays = findTemporalArrays(root);
            List<String> rendered = new ArrayList<>();
            for (int index = 0; index < temporalArrays.size(); index++) {
                String sequenceTitle = index == 0 ? title : title + " - " + (index + 1);
                String table = renderTemporalTable(temporalArrays.get(index), sequenceTitle);
                if (table != null) rendered.add(table);
            }
            int sectionIndex = rendered.size();
            for (JsonNode array : findRenderableArrays(root)) {
                String sectionTitle = rendered.isEmpty() && sectionIndex == 0
                        ? title : title + " - " + (++sectionIndex);
                String table = renderFlatTable(array, sectionTitle);
                if (table != null) rendered.add(table);
            }
            String scalarTable = rendered.isEmpty() ? renderScalarFields(root, title) : null;
            if (scalarTable != null) rendered.add(scalarTable);
            return rendered.isEmpty() ? renderObjectTable(root, title) : String.join("\n\n", rendered);
        } catch (Exception exception) {
            log.warn("生成确定性表格失败，保留模型回答: {}", exception.getMessage());
            return null;
        }
    }

    String renderApiKeyQuotaPagination(String result) {
        try {
            JsonNode page = objectMapper.readTree(result).path("pagination");
            int pageNo = page.path("pageNo").asInt();
            int pageSize = page.path("pageSize").asInt();
            long total = page.path("total").asLong(-1);
            if (pageNo < 1 || pageSize < 1 || total < 0) return null;
            String label = "第 " + pageNo + " 页，每页 " + pageSize + " 条，共 " + total + " 条。";
            if (total == 0) return "暂无匹配的申请额度记录。" + label;
            if ((long) (pageNo - 1) * pageSize >= total) return "当前页没有记录，请选择较小的页码。" + label;
            return (long) pageNo * pageSize < total ? label + "还有后续记录，可指定下一页继续查询。" : label;
        } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
            return null;
        }
    }

    private String renderDimensionTable(JsonNode root, JsonNode seriesArray, String title) {
        if (!seriesArray.isArray() || seriesArray.isEmpty()) return null;
        String statType = findStatType(root);

        // 收集所有时间分类、维度键名与所有度量字段
        List<String> categories = new ArrayList<>();
        String dimKey = "dimension";
        Set<String> metricKeys = new LinkedHashSet<>();

        for (JsonNode group : seriesArray) {
            String currentDimKey = firstDimensionKey(group);
            if (currentDimKey != null && !"dimension".equals(currentDimKey)) {
                dimKey = currentDimKey;
            }
            JsonNode points = group.path("points");
            if (!points.isArray()) continue;
            for (JsonNode pt : points) {
                String cat = firstDateOrCategory(pt);
                if (cat != null && !categories.contains(cat)) {
                    categories.add(cat);
                }
                Iterator<Map.Entry<String, JsonNode>> fields = pt.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> e = fields.next();
                    String k = e.getKey();
                    if (!isDateField(k) && !e.getValue().isContainerNode()) {
                        metricKeys.add(k);
                    }
                }
            }
        }

        if (metricKeys.isEmpty()) return null;

        String dimCol = dimensionLabel(dimKey);
        boolean singleTime = categories.size() <= 1;

        StringBuilder sb = new StringBuilder();
        if (StringUtils.hasText(title)) {
            sb.append("### ").append(title).append("\n\n");
        }

        if (singleTime) {
            sb.append("| ").append(dimCol);
            for (String mk : metricKeys) {
                sb.append(" | ").append(metricLabel(statType, mk));
            }
            sb.append(" |\n| :---");
            for (int i = 0; i < metricKeys.size(); i++) {
                sb.append(" | :---");
            }
            sb.append(" |\n");

            for (JsonNode group : seriesArray) {
                String name = firstDimension(group);
                if (name == null) continue;
                JsonNode points = group.path("points");
                JsonNode firstPt = points.isArray() && points.size() > 0 ? points.get(0) : null;
                sb.append("| ").append(name);
                for (String mk : metricKeys) {
                    JsonNode valNode = firstPt == null ? null : firstPt.get(mk);
                    sb.append(" | ").append(formatJsonValue(valNode, mk));
                }
                sb.append(" |\n");
            }
        } else {
            sb.append("| 日期 | ").append(dimCol);
            for (String mk : metricKeys) {
                sb.append(" | ").append(metricLabel(statType, mk));
            }
            sb.append(" |\n| :--- | :---");
            for (int i = 0; i < metricKeys.size(); i++) {
                sb.append(" | :---");
            }
            sb.append(" |\n");

            for (JsonNode group : seriesArray) {
                String name = firstDimension(group);
                if (name == null) continue;
                JsonNode points = group.path("points");
                if (!points.isArray()) continue;
                for (JsonNode pt : points) {
                    String date = firstDateOrCategory(pt);
                    sb.append("| ").append(date != null ? date : "-").append(" | ").append(name);
                    for (String mk : metricKeys) {
                        JsonNode valNode = pt.get(mk);
                        sb.append(" | ").append(formatJsonValue(valNode, mk));
                    }
                    sb.append(" |\n");
                }
            }
        }
        return sb.toString();
    }

    private String renderFlatTable(JsonNode points, String title) {
        return renderGenericTable(points, title);
    }

    /**
     * 无日期字段的扁平列表：按 JSON 字段顺序整表输出，文本列原样展示，数值列格式化。
     * 不含任何业务字段专用分支，列名来自 {@link #columnLabel(String)}。
     */
    private String renderGenericTable(JsonNode points, String title) {
        if (!points.isArray() || points.isEmpty()) return null;
        List<String> columns = new ArrayList<>();
        for (JsonNode point : points) {
            if (!point.isObject()) continue;
            Iterator<String> fieldNames = point.fieldNames();
            while (fieldNames.hasNext()) {
                String field = fieldNames.next();
                if (!columns.contains(field)) columns.add(field);
            }
        }
        if (columns.isEmpty() && points.elements().hasNext()) columns.add("value");
        if (columns.isEmpty()) return null;

        StringBuilder sb = new StringBuilder();
        if (StringUtils.hasText(title)) sb.append("### ").append(title).append("\n\n");

        sb.append("|");
        for (String column : columns) sb.append(" ").append(escapeTableCell(columnLabel(column))).append(" |");
        sb.append("\n|");
        for (int i = 0; i < columns.size(); i++) sb.append(" :--- |");
        sb.append("\n");

        for (JsonNode pt : points) {
            sb.append("|");
            for (String column : columns) {
                JsonNode value = pt.isObject() ? pt.get(column) : ("value".equals(column) ? pt : null);
                sb.append(" ").append(escapeTableCell(formatJsonValue(value, column))).append(" |");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    /** 统一对象结果的保底表格，保留标量、数组和嵌套对象，不静默丢弃字段。 */
    private String renderObjectTable(JsonNode object, String title) {
        if (object == null || object.isNull()) return null;
        if (!object.isObject()) return renderTextResult(object.toString(), title);
        StringBuilder sb = new StringBuilder();
        if (StringUtils.hasText(title)) sb.append("### ").append(title).append("\n\n");
        sb.append("| 字段 | 值 |\n| :--- | :--- |\n");
        Iterator<Map.Entry<String, JsonNode>> fields = object.fields();
        boolean hasField = false;
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            hasField = true;
            sb.append("| ").append(escapeTableCell(columnLabel(field.getKey()))).append(" | ")
                    .append(escapeTableCell(formatJsonValue(field.getValue(), field.getKey()))).append(" |\n");
        }
        return hasField ? sb.toString() : null;
    }

    private String escapeTableCell(String value) {
        if (value == null) return "-";
        return value.replace("|", "&#124;")
                .replace(String.valueOf((char) 13), "")
                .replace(String.valueOf((char) 10), "<br/>");
    }

    /** 文本列中文表头映射，未命中时回退为原始字段名。 */
    private String columnLabel(String key) {
        return key == null ? "字段" : key;
    }

    private String renderDimensionChart(JsonNode outer, String displayType, String title) throws Exception {
        LinkedHashMap<String, Map<String, Number>> seriesCatValues = new LinkedHashMap<>();
        Map<String, String> seriesMetrics = new LinkedHashMap<>();
        Map<String, String> seriesGroups = new LinkedHashMap<>();
        Map<String, String> seriesUnits = new LinkedHashMap<>();
        List<String> categories = new ArrayList<>();
        for (JsonNode group : outer) {
            JsonNode points = group.path("points");
            if (!points.isArray()) continue;
            String name = firstDimension(group);
            for (JsonNode point : points) {
                if (!point.isObject()) continue;
                String category = firstDateOrCategory(point);
                if (category == null) category = String.valueOf(categories.size() + 1);
                if (!categories.contains(category)) categories.add(category);
                Iterator<Map.Entry<String, JsonNode>> fields = point.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> entry = fields.next();
                    if (isDateField(entry.getKey())) continue;
                    Number metric = chartNumber(entry.getValue());
                    if (metric == null) continue;
                    String fieldKey = entry.getKey();
                    String key = name == null ? fieldKey
                            : ("value".equalsIgnoreCase(fieldKey) ? name : name + " - " + fieldKey);
                    seriesCatValues.computeIfAbsent(key, ignored -> new LinkedHashMap<>())
                            .put(category, metric);
                    seriesMetrics.put(key, fieldKey);
                    if (name != null) seriesGroups.put(key, name);
                    if (isPercentageValue(entry.getValue())) seriesUnits.put(key, "%");
                }
            }
        }
        // 对齐所有 series 到 categories；缺失值保持为空，避免伪造 0 丢失原始语义。
        LinkedHashMap<String, List<Number>> values = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Number>> entry : seriesCatValues.entrySet()) {
            List<Number> alignedData = new ArrayList<>();
            for (String cat : categories) {
                alignedData.add(entry.getValue().get(cat));
            }
            values.put(entry.getKey(), alignedData);
        }
        return buildChart(displayType, title, categories, values, seriesMetrics, seriesGroups, seriesUnits);
    }

    /**
     * 根据时间对象数组生成图表。优先展开记录中的嵌套对象数组，避免顶层 total 抢占明细序列。
     */
    private String renderTemporalChart(JsonNode temporalArray, String displayType, String title) throws Exception {
        List<String> categories = new ArrayList<>();
        LinkedHashMap<String, Map<String, Number>> seriesValues = new LinkedHashMap<>();
        Map<String, String> seriesMetrics = new LinkedHashMap<>();
        Map<String, String> seriesGroups = new LinkedHashMap<>();
        Map<String, String> seriesUnits = new LinkedHashMap<>();
        for (JsonNode record : temporalArray) {
            if (!record.isObject()) continue;
            String category = firstDateOrCategory(record);
            if (category == null) category = String.valueOf(categories.size() + 1);
            if (!categories.contains(category)) categories.add(category);

            // 命名嵌套数组的字段名始终是一级指标；即使当前记录只有一个非空数组，
            // 也不能把数组元素中的子指标名提升为一级指标。
            for (Map.Entry<String, JsonNode> nested : namedObjectArrayChildren(record)) {
                if (!looksLikeDimensionArray(nested.getValue())) continue;
                addDimensionValues(nested.getKey(), nested.getValue(), category,
                        seriesValues, seriesMetrics, seriesGroups, seriesUnits);
            }
            addDirectNumericValues(record, category, seriesValues, seriesMetrics, seriesGroups, seriesUnits);
        }

        LinkedHashMap<String, List<Number>> aligned = alignSeries(categories, seriesValues);
        return buildChart(displayType, title, categories, aligned, seriesMetrics, seriesGroups, seriesUnits);
    }

    /** 将时间序列转换为宽表格式 Markdown 表格，保留所有嵌套维度与完整度量字段（含数值、百分比等）。 */
    private String renderTemporalTable(JsonNode temporalArray, String title) {
        if (!temporalArray.isArray() || temporalArray.isEmpty()) return null;

        // 1. 动态探测是否存在嵌套维度数组（如 productLineTraffics）
        boolean hasNestedDimensions = temporalArray.elements().hasNext()
                && hasDimensionArrayInTemporalRecords(temporalArray);

        // 2. 收集所有唯一的度量/属性列名，以及维度键名
        String dimKey = "dimension";
        Set<String> metricKeys = new LinkedHashSet<>();

        for (JsonNode record : temporalArray) {
            if (!record.isObject()) continue;
            if (hasNestedDimensions) {
                for (JsonNode nested : objectArrayChildren(record)) {
                    if (!looksLikeDimensionArray(nested)) continue;
                    for (JsonNode item : nested) {
                        String currentDimKey = firstDimensionKey(item);
                        if (currentDimKey != null && !"dimension".equals(currentDimKey)) {
                            dimKey = currentDimKey;
                        }
                        Iterator<Map.Entry<String, JsonNode>> fields = item.fields();
                        while (fields.hasNext()) {
                            Map.Entry<String, JsonNode> entry = fields.next();
                            String k = entry.getKey();
                            if (!k.equals(currentDimKey) && !isDateField(k) && !entry.getValue().isContainerNode()) {
                                metricKeys.add(k);
                            }
                        }
                    }
                }
                Iterator<Map.Entry<String, JsonNode>> fields = record.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> entry = fields.next();
                    if (!isDateField(entry.getKey()) && !entry.getValue().isContainerNode()) {
                        metricKeys.add(entry.getKey());
                    }
                }
            } else {
                Iterator<Map.Entry<String, JsonNode>> fields = record.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> entry = fields.next();
                    String k = entry.getKey();
                    if (!isDateField(k) && !entry.getValue().isContainerNode()) {
                        metricKeys.add(k);
                    }
                }
            }
        }

        if (metricKeys.isEmpty()) return null;

        String dimCol = dimensionLabel(dimKey);
        StringBuilder sb = new StringBuilder();
        if (StringUtils.hasText(title)) sb.append("### ").append(title).append("\n\n");

        // 3. 构建表头
        if (hasNestedDimensions) {
            sb.append("| 日期 | ").append(dimCol);
            for (String mk : metricKeys) {
                sb.append(" | ").append(metricLabel(null, mk));
            }
            sb.append(" |\n| :--- | :---");
            for (int i = 0; i < metricKeys.size(); i++) {
                sb.append(" | :---");
            }
            sb.append(" |\n");
        } else {
            sb.append("| 日期");
            for (String mk : metricKeys) {
                sb.append(" | ").append(metricLabel(null, mk));
            }
            sb.append(" |\n| :---");
            for (int i = 0; i < metricKeys.size(); i++) {
                sb.append(" | :---");
            }
            sb.append(" |\n");
        }

        // 4. 构建数据行（宽表一行包含日期、维度、以及该维度的所有度量字段）
        int rows = 0;
        for (JsonNode record : temporalArray) {
            if (!record.isObject()) continue;
            String category = firstDateOrCategory(record);
            if (category == null) category = "-";

            if (hasNestedDimensions) {
                for (JsonNode nested : objectArrayChildren(record)) {
                    if (!looksLikeDimensionArray(nested)) continue;
                    for (JsonNode item : nested) {
                        String dimension = firstDimension(item);
                        sb.append("| ").append(category).append(" | ")
                                .append(dimension == null ? "-" : dimension);
                        for (String mk : metricKeys) {
                            JsonNode valNode = item.get(mk);
                            sb.append(" | ").append(formatJsonValue(valNode, mk));
                        }
                        sb.append(" |\n");
                        rows++;
                    }
                }
                boolean hasDirectValues = false;
                for (String mk : metricKeys) {
                    if (record.has(mk) && !record.get(mk).isContainerNode() && !isDateField(mk)) {
                        hasDirectValues = true;
                        break;
                    }
                }
                if (hasDirectValues) {
                    sb.append("| ").append(category).append(" | -");
                    for (String mk : metricKeys) {
                        sb.append(" | ").append(formatJsonValue(record.get(mk), mk));
                    }
                    sb.append(" |\n");
                    rows++;
                }
            } else {
                sb.append("| ").append(category);
                for (String mk : metricKeys) {
                    JsonNode valNode = record.get(mk);
                    sb.append(" | ").append(formatJsonValue(valNode, mk));
                }
                sb.append(" |\n");
                rows++;
            }
        }
        return rows == 0 ? null : sb.toString();
    }

    private List<JsonNode> findTemporalArrays(JsonNode node) {
        List<JsonNode> result = new ArrayList<>();
        collectTemporalArrays(node, result);
        return result;
    }

    private void collectTemporalArrays(JsonNode node, List<JsonNode> result) {
        if (node == null) return;
        if (node.isArray() && !node.isEmpty() && containsTemporalRecord(node)) {
            result.add(node);
            return;
        }
        if (node.isObject() || node.isArray()) {
            Iterator<JsonNode> children = node.elements();
            while (children.hasNext()) collectTemporalArrays(children.next(), result);
        }
    }

    /** 收集非时间序列数组，包含对象数组和标量数组，供表格完整展示。 */
    private List<JsonNode> findRenderableArrays(JsonNode node) {
        List<JsonNode> result = new ArrayList<>();
        collectRenderableArrays(node, result);
        return result;
    }

    private void collectRenderableArrays(JsonNode node, List<JsonNode> result) {
        if (node == null) return;
        if (node.isArray()) {
            if (node.isEmpty() || containsTemporalRecord(node)) return;
            result.add(node);
            return;
        }
        if (node.isObject()) {
            Iterator<JsonNode> children = node.elements();
            while (children.hasNext()) collectRenderableArrays(children.next(), result);
        }
    }

    private String renderScalarFields(JsonNode object, String title) {
        if (object == null || !object.isObject()) return null;
        StringBuilder sb = new StringBuilder();
        Iterator<Map.Entry<String, JsonNode>> fields = object.fields();
        boolean hasField = false;
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            boolean emptyArray = field.getValue().isArray() && field.getValue().isEmpty();
            if ((!field.getValue().isValueNode() && !emptyArray) || field.getValue().isNull()) continue;
            if (!hasField) {
                if (StringUtils.hasText(title)) sb.append("### ").append(title).append("\n\n");
                sb.append("| 字段 | 值 |\n| :--- | :--- |\n");
            }
            hasField = true;
            sb.append("| ").append(escapeTableCell(columnLabel(field.getKey()))).append(" | ")
                    .append(escapeTableCell(formatJsonValue(field.getValue(), field.getKey()))).append(" |\n");
        }
        return hasField ? sb.toString() : null;
    }

    private boolean containsTemporalRecord(JsonNode array) {
        for (JsonNode item : array) {
            if (item.isObject() && hasExplicitTemporalField(item)) return true;
        }
        return false;
    }

    private boolean hasExplicitTemporalField(JsonNode node) {
        String[] fields = {"dateLabel", "timeLabel", "date", "time", "category"};
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value != null && value.isValueNode() && !value.isNull()
                    && StringUtils.hasText(value.asText())) return true;
        }
        Iterator<Map.Entry<String, JsonNode>> entries = node.fields();
        while (entries.hasNext()) {
            Map.Entry<String, JsonNode> entry = entries.next();
            if (!isDateField(entry.getKey()) || !entry.getValue().isNumber()) continue;
            long value = entry.getValue().asLong();
            if ((value >= 100000000000L && value <= 4102444800000L)
                    || (value >= 1000000000L && value <= 4102444800L)) return true;
        }
        return false;
    }

    private boolean hasDimensionArrayInTemporalRecords(JsonNode temporalArray) {
        for (JsonNode record : temporalArray) {
            if (record.isObject() && objectArrayChildren(record).stream().anyMatch(this::looksLikeDimensionArray)) {
                return true;
            }
        }
        return false;
    }

    private List<JsonNode> objectArrayChildren(JsonNode object) {
        List<JsonNode> result = new ArrayList<>();
        Iterator<JsonNode> children = object.elements();
        while (children.hasNext()) {
            JsonNode child = children.next();
            if (child.isArray() && !child.isEmpty() && child.get(0).isObject()) result.add(child);
        }
        return result;
    }

    private List<Map.Entry<String, JsonNode>> namedObjectArrayChildren(JsonNode object) {
        List<Map.Entry<String, JsonNode>> result = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> fields = object.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            JsonNode child = field.getValue();
            if (child.isArray() && !child.isEmpty() && child.get(0).isObject()) {
                result.add(field);
            }
        }
        return result;
    }


    private boolean looksLikeDimensionArray(JsonNode array) {
        if (!array.isArray() || array.isEmpty()) return false;
        for (JsonNode item : array) {
            if (!item.isObject() || firstDimension(item) == null) return false;
            boolean hasNumber = false;
            Iterator<JsonNode> fields = item.elements();
            while (fields.hasNext()) {
                if (chartNumber(fields.next()) != null) {
                    hasNumber = true;
                    break;
                }
            }
            if (hasNumber) return true;
        }
        return false;
    }

    /** Preserve the parent array field as the metric for named temporal responses. */
    private void addDimensionValues(String metricName, JsonNode dimensions, String category,
                                    LinkedHashMap<String, Map<String, Number>> target,
                                    Map<String, String> seriesMetrics,
                                    Map<String, String> seriesGroups,
                                    Map<String, String> seriesUnits) {
        for (JsonNode item : dimensions) {
            String dimension = firstDimension(item);
            if (dimension == null) continue;
            Iterator<Map.Entry<String, JsonNode>> fields = item.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (isDateField(entry.getKey())) continue;
                Number value = chartNumber(entry.getValue());
                if (value == null) continue;
                String key = dimension + " - " + metricName + " - " + entry.getKey();
                target.computeIfAbsent(key, ignored -> new LinkedHashMap<>()).put(category, value);
                seriesMetrics.put(key, metricName);
                seriesGroups.put(key, dimension);
                if (isPercentageValue(entry.getValue())) seriesUnits.put(key, "%");
            }
        }
    }

    private void addDirectNumericValues(JsonNode record, String category,
                                        LinkedHashMap<String, Map<String, Number>> target,
                                        Map<String, String> seriesMetrics,
                                        Map<String, String> seriesGroups,
                                        Map<String, String> seriesUnits) {
        Iterator<Map.Entry<String, JsonNode>> fields = record.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (isDateField(entry.getKey())) continue;
            Number value = chartNumber(entry.getValue());
            if (value == null) continue;
            target.computeIfAbsent(entry.getKey(), ignored -> new LinkedHashMap<>())
                    .put(category, value);
            seriesMetrics.put(entry.getKey(), entry.getKey());
            if (isPercentageValue(entry.getValue())) seriesUnits.put(entry.getKey(), "%");
        }
    }

    private boolean isPercentageValue(JsonNode value) {
        return value != null && value.isTextual() && value.asText().trim().endsWith("%");
    }

    /** 读取所有可识别的数值字段，并兼容带单位后缀的数字字符串。 */
    private Number chartNumber(JsonNode value) {
        if (value == null || value.isNull()) return null;
        if (value.isNumber()) return number(value);
        if (!value.isTextual()) return null;
        String text = value.asText().trim();
        if (text.endsWith("%")) text = text.substring(0, text.length() - 1).trim();
        text = text.replace(",", "");
        try {
            return new java.math.BigDecimal(text);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private LinkedHashMap<String, List<Number>> alignSeries(List<String> categories,
                                                              LinkedHashMap<String, Map<String, Number>> source) {
        LinkedHashMap<String, List<Number>> result = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Number>> entry : source.entrySet()) {
            List<Number> values = new ArrayList<>();
            for (String category : categories) values.add(entry.getValue().get(category));
            result.put(entry.getKey(), values);
        }
        return result;
    }

    private String renderFlatChart(JsonNode points, String displayType, String title) throws Exception {
        List<String> categories = new ArrayList<>();
        LinkedHashMap<String, Map<Integer, Number>> sparseValues = new LinkedHashMap<>();
        int pointIndex = 0;
        for (JsonNode point : points) {
            if (!point.isObject()) {
                categories.add(String.valueOf(categories.size() + 1));
                pointIndex++;
                continue;
            }
            String category = firstDateOrCategory(point);
            if (category == null) category = String.valueOf(categories.size() + 1);
            categories.add(category);
            Iterator<Map.Entry<String, JsonNode>> fields = point.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (isDateField(entry.getKey())) continue;
                Number metric = chartNumber(entry.getValue());
                if (metric == null) continue;
                sparseValues.computeIfAbsent(entry.getKey(), ignored -> new LinkedHashMap<>())
                        .put(pointIndex, metric);
            }
            pointIndex++;
        }
        LinkedHashMap<String, List<Number>> values = new LinkedHashMap<>();
        for (Map.Entry<String, Map<Integer, Number>> entry : sparseValues.entrySet()) {
            List<Number> aligned = new ArrayList<>();
            for (int index = 0; index < categories.size(); index++) {
                aligned.add(entry.getValue().get(index));
            }
            values.put(entry.getKey(), aligned);
        }
        return buildChart(displayType, title, categories, values);
    }

    private String buildChart(String displayType, String title, List<String> categories,
                              LinkedHashMap<String, List<Number>> values) throws Exception {
        return buildChart(displayType, title, categories, values, Map.of(), Map.of(), Map.of());
    }

    private String buildChart(String displayType, String title, List<String> categories,
                              LinkedHashMap<String, List<Number>> values,
                              Map<String, String> seriesMetrics,
                              Map<String, String> seriesGroups,
                              Map<String, String> seriesUnits) throws Exception {
        if (categories.isEmpty() || values.isEmpty()) return null;
        Map<String, Object> chart = new LinkedHashMap<>();
        chart.put("type", displayType);
        chart.put("title", title);
        chart.put("categories", categories);
        List<Map<String, Object>> series = new ArrayList<>();
        for (Map.Entry<String, List<Number>> entry : values.entrySet()) {
            if (entry.getValue().size() != categories.size()) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", entry.getKey());
            if (seriesMetrics.containsKey(entry.getKey())) item.put("metric", seriesMetrics.get(entry.getKey()));
            if (seriesGroups.containsKey(entry.getKey())) item.put("group", seriesGroups.get(entry.getKey()));
            if (seriesUnits.containsKey(entry.getKey())) item.put("unit", seriesUnits.get(entry.getKey()));
            item.put("data", entry.getValue());
            series.add(item);
        }
        if (series.isEmpty()) return null;
        chart.put("series", series);
        return "```chart\n" + objectMapper.writeValueAsString(chart) + "\n```";
    }

    private JsonNode findSeriesArray(JsonNode node) {
        if (node == null) return null;
        if (node.isArray() && node.size() > 0 && node.get(0).isObject()
                && node.get(0).path("points").isArray()) return node;
        if (node.isObject()) {
            Iterator<JsonNode> children = node.elements();
            while (children.hasNext()) {
                JsonNode found = findSeriesArray(children.next());
                if (found != null) return found;
            }
        }
        return null;
    }

    private JsonNode findPointArray(JsonNode node) {
        if (node == null) return null;
        if (node.isArray() && node.size() > 0 && node.get(0).isObject()
                && !node.get(0).path("points").isArray()) return node;
        if (node.isObject()) {
            Iterator<JsonNode> children = node.elements();
            while (children.hasNext()) {
                JsonNode found = findPointArray(children.next());
                if (found != null) return found;
            }
        }
        return null;
    }

    private String firstDimension(JsonNode node) {
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (entry.getValue().isTextual() && !"points".equals(entry.getKey())) return entry.getValue().asText();
        }
        return null;
    }

    private String firstText(JsonNode node, String... names) {
        for (String name : names) {
            JsonNode value = node.get(name);
            if (value != null && value.isValueNode() && !value.isNull()) return value.asText();
        }
        return null;
    }

    private String firstDateOrCategory(JsonNode node) {
        String[] textDateFields = {"dateLabel", "timeLabel", "date", "time", "category"};
        for (String fieldName : textDateFields) {
            JsonNode value = node.get(fieldName);
            if (value != null && value.isTextual() && !value.asText().isEmpty()) {
                return value.asText();
            }
        }
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (isDateField(entry.getKey()) && entry.getValue().isNumber()) {
                long epoch = entry.getValue().asLong();
                if (epoch >= 100000000000L && epoch <= 4102444800000L) {
                    return Instant.ofEpochMilli(epoch).atZone(ZoneOffset.UTC)
                            .toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE);
                }
                if (epoch >= 1000000000L && epoch <= 4102444800L) {
                    return Instant.ofEpochSecond(epoch).atZone(ZoneOffset.UTC)
                            .toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE);
                }
            }
        }
        fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (entry.getValue().isTextual() && !entry.getValue().asText().isEmpty()
                    && !isDateField(entry.getKey())) {
                return entry.getValue().asText();
            }
        }
        return null;
    }

    private boolean isDateField(String fieldName) {
        if (fieldName == null) {
            return false;
        }
        String normalized = fieldName.toLowerCase(java.util.Locale.ROOT);
        return "category".equals(normalized)
                || normalized.contains("date")
                || normalized.contains("time")
                || normalized.contains("timestamp")
                || normalized.contains("epoch");
    }

    private Number number(JsonNode value) {
        return value.isIntegralNumber() ? value.longValue() : value.decimalValue();
    }

    private String findStatType(JsonNode root) {
        if (root == null) return null;
        if (root.has("statType")) return root.get("statType").asText();
        if (root.has("data") && root.get("data").has("statType")) return root.get("data").get("statType").asText();
        return null;
    }

    private String firstDimensionKey(JsonNode node) {
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (entry.getValue().isTextual() && !"points".equals(entry.getKey())) return entry.getKey();
        }
        return "dimension";
    }

    private String dimensionLabel(String key) {
        return key == null ? "维度" : key;
    }

    private String metricLabel(String statType, String fieldKey) {
        return fieldKey == null ? "数值" : fieldKey;
    }

    private String formatJsonValue(JsonNode valNode, String metricKey) {
        if (valNode == null || valNode.isNull()) return "-";
        if (valNode.isNumber()) {
            return formatValue(number(valNode), metricKey);
        }
        if (valNode.isContainerNode()) return valNode.toString();
        String text = valNode.asText();
        return StringUtils.hasText(text) ? text : "-";
    }

    private String formatValue(Number number, String metricName) {
        if (number == null) return "-";
        if (number instanceof Long || number instanceof Integer || number.doubleValue() == Math.floor(number.doubleValue())) {
            return String.format("%,d", number.longValue());
        }
        return String.format("%.4f", number.doubleValue());
    }

}
