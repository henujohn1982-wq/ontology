package com.item.platform.ontology.service;

import com.item.platform.model.RuleEvaluationResult.*;
import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.LogicalQueryFactResult;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class GenericConditionEvaluator implements  ConditionEvaluator{

    private static final Pattern ATOMIC_CMP_PATTERN =
            Pattern.compile("^\\s*([a-zA-Z0-9_.]+)\\s*(==|!=|>=|<=|>|<)\\s*(.+?)\\s*$");

//    public record EvaluationContext(
//            AssembledBusinessObject primaryObject,
//            List<AssembledBusinessObject> relatedObjects,
//            List<AssembledLinkRelation> links,
//            Map<String, List<AssembledBusinessObject>> relatedByType
//    ) {
//        public static EvaluationContext from(LogicalQueryFactResult result) {
//            AssembledBusinessObject primary = result.primaryObject();
//            List<LogicalQueryFactResult.AssembledBusinessObject> related = result.relatedObjects() != null
//                    ? result.relatedObjects()
//                    : List.of();
//            List<AssembledLinkRelation> links = result.links() != null
//                    ? result.links()
//                    : List.of();
//
//            Map<String, List<AssembledBusinessObject>> grouped = new LinkedHashMap<>();
//            for (AssembledBusinessObject obj : related) {
//                if (obj != null && obj.objectType() != null) {
//                    grouped.computeIfAbsent(obj.objectType(), k -> new ArrayList<>()).add(obj);
//                }
//            }
//            return new EvaluationContext(primary, related, links, grouped);
//        }
//    }

//    public record ExpressionEvalResult(
//            boolean matched,
//            List<ReferencedFactSnapshot> usedFacts,
//            String summary
//    ) {}

    /**
     * 计算表达式
     * @param expression
     * @param ctx
     * @return
     */
    public ExpressionEvalResult evaluate(String expression, EvaluationContext ctx) {
        if (expression == null || expression.isBlank()) {
            return new ExpressionEvalResult(false, List.of(), "未配置 conditionExpression，默认未命中");
        }

        List<ReferencedFactSnapshot> usedFacts = new ArrayList<>();
        boolean result = evalOr(expression.trim(), ctx, usedFacts);
        return new ExpressionEvalResult(
                result,
                usedFacts,
                "表达式 [" + expression.trim() + "] 求值结果: " + result
        );
    }
    /**
     * 启动期或配置热更新时预编译/校验表达式语法合法性
     */
    public void validateSyntax(String expression){

    }

    private boolean evalOr(String expr, EvaluationContext ctx, List<ReferencedFactSnapshot> usedFacts) {
        List<String> parts = splitTopLevel(expr, "||");
        if (parts.size() > 1) {
            boolean acc = false;
            for (String p : parts) {
                if (evalAnd(p, ctx, usedFacts)) {
                    acc = true;
                }
            }
            return acc;
        }
        return evalAnd(expr, ctx, usedFacts);
    }

    private boolean evalAnd(String expr, EvaluationContext ctx, List<ReferencedFactSnapshot> usedFacts) {
        List<String> parts = splitTopLevel(expr, "&&");
        if (parts.size() > 1) {
            boolean acc = true;
            for (String p : parts) {
                if (!evalAnd(p, ctx, usedFacts)) {
                    acc = false;
                }
            }
            return acc;
        }
        return evalUnary(expr, ctx, usedFacts);
    }

    private boolean evalUnary(String expr, EvaluationContext ctx, List<ReferencedFactSnapshot> usedFacts) {
        String trimmed = expr.trim();
        if (trimmed.startsWith("!") && !trimmed.startsWith("!=")) {
            return !evalUnary(trimmed.substring(1), ctx, usedFacts);
        }
        if (trimmed.startsWith("(") && trimmed.endsWith(")") && isWrappingParentheses(trimmed)) {
            return evalOr(trimmed.substring(1, trimmed.length() - 1), ctx, usedFacts);
        }
        return evalComparison(trimmed, ctx, usedFacts);
    }

    private boolean evalComparison(String expr, EvaluationContext ctx, List<ReferencedFactSnapshot> usedFacts) {
        Matcher m = ATOMIC_CMP_PATTERN.matcher(expr);
        if (!m.matches()) {
            // 支持单独的布尔路径引用，如 primary.active
            List<ReferencedFactSnapshot> refs = resolvePath(expr.trim(), ctx);
            usedFacts.addAll(refs);
            if (refs.isEmpty()) {
                return false;
            }
            return refs.stream().anyMatch(r -> Boolean.TRUE.equals(r.value())
                    || "true".equalsIgnoreCase(String.valueOf(r.value())));
        }

        String leftPath = m.group(1).trim();
        String operator = m.group(2).trim();
        Object rightValue = parseLiteral(m.group(3).trim());

        List<ReferencedFactSnapshot> leftRefs = resolvePath(leftPath, ctx);
        usedFacts.addAll(leftRefs);

        if (leftRefs.isEmpty()) {
            return false;
        }

        // 对关联对象集合默认采用“存在任一实例满足条件”语义（若只有单个实例则等价于单值比较）
        return leftRefs.stream().anyMatch(ref -> compareValues(ref.value(), operator, rightValue));
    }

    private List<ReferencedFactSnapshot> resolvePath(String path, EvaluationContext ctx) {
        if (path.startsWith("primary.")) {
            String prop = path.substring("primary.".length());
            AssembledBusinessObject p = ctx.primaryObject();
            if (p == null) {
                return List.of();
            }
            Object val = p.attributes() != null ? p.attributes().get(prop) : null;
            return List.of(toSnapshot(path, p, prop, val));
        }

        if (path.startsWith("related.")) {
            String rest = path.substring("related.".length());
            int dotIdx = rest.indexOf('.');
            if (dotIdx <= 0) {
                return List.of();
            }
            String relType = rest.substring(0, dotIdx);
            String prop = rest.substring(dotIdx + 1);

            List<AssembledBusinessObject> candidates = ctx.relatedByType().getOrDefault(relType, List.of());
            if (candidates.isEmpty()) {
                return List.of();
            }
            List<ReferencedFactSnapshot> list = new ArrayList<>(candidates.size());
            for (AssembledBusinessObject obj : candidates) {
                Object val = obj.attributes() != null ? obj.attributes().get(prop) : null;
                list.add(toSnapshot(path, obj, prop, val));
            }
            return list;
        }

        return List.of();
    }

    private ReferencedFactSnapshot toSnapshot(String path, AssembledBusinessObject obj, String prop, Object val) {
        return new ReferencedFactSnapshot(
                path,
                obj.objectType(),
                obj.canonicalId(),
                prop,
                val,
                obj.provenance() != null ? obj.provenance().sourceSystem() : null,
                obj.provenance() != null ? obj.provenance().observedAt() : null,
                obj.provenance() != null ? obj.provenance().freshnessStatus() : null
        );
    }

    private Object parseLiteral(String token) {
        if ((token.startsWith("'") && token.endsWith("'"))
                || (token.startsWith("\"") && token.endsWith("\""))) {
            return token.substring(1, token.length() - 1);
        }
        if ("true".equalsIgnoreCase(token)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(token)) {
            return Boolean.FALSE;
        }
        if ("null".equalsIgnoreCase(token)) {
            return null;
        }
        try {
            return new BigDecimal(token);
        } catch (NumberFormatException ignored) {
            return token;
        }
    }

    private boolean compareValues(Object left, String op, Object right) {
        if (left == null && right == null) {
            return "==".equals(op);
        }
        if (left == null || right == null) {
            return "!=".equals(op);
        }
        if (left instanceof Number || right instanceof Number) {
            try {
                BigDecimal lNum = new BigDecimal(String.valueOf(left));
                BigDecimal rNum = new BigDecimal(String.valueOf(right));
                int cmp = lNum.compareTo(rNum);
                return switch (op) {
                    case "==" -> cmp == 0;
                    case "!=" -> cmp != 0;
                    case ">" -> cmp > 0;
                    case ">=" -> cmp >= 0;
                    case "<" -> cmp < 0;
                    case "<=" -> cmp <= 0;
                    default -> false;
                };
            } catch (NumberFormatException ignored) {
                // 非纯数字则回退字符串比较
            }
        }
        String lStr = String.valueOf(left);
        String rStr = String.valueOf(right);
        return switch (op) {
            case "==" -> lStr.equals(rStr);
            case "!=" -> !lStr.equals(rStr);
            case ">" -> lStr.compareTo(rStr) > 0;
            case ">=" -> lStr.compareTo(rStr) >= 0;
            case "<" -> lStr.compareTo(rStr) < 0;
            case "<=" -> lStr.compareTo(rStr) <= 0;
            default -> false;
        };
    }

    private List<String> splitTopLevel(String expr, String sep) {
        List<String> result = new ArrayList<>();
        int depth = 0;
        boolean inSingle = false;
        boolean inDouble = false;
        int start = 0;
        int i = 0;
        while (i < expr.length()) {
            char c = expr.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (!inSingle && !inDouble) {
                if (c == '(') depth++;
                else if (c == ')') depth--;
                else if (depth == 0 && expr.startsWith(sep, i)) {
                    result.add(expr.substring(start, i));
                    i += sep.length();
                    start = i;
                    continue;
                }
            }
            i++;
        }
        result.add(expr.substring(start));
        return result;
    }

    private boolean isWrappingParentheses(String expr) {
        int depth = 0;
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < expr.length(); i++) {
            char c = expr.charAt(i);
            if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (!inSingle && !inDouble) {
                if (c == '(') depth++;
                else if (c == ')') {
                    depth--;
                    if (depth == 0 && i < expr.length() - 1) {
                        return false;
                    }
                }
            }
        }
        return depth == 0;
    }
}
