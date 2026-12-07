package com.item.platform.ontology.spel;

import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.LogicalQueryFactResult.AssembledBusinessObject;
import com.item.platform.ontology.service.ConditionEvaluator;
import com.item.platform.ontology.service.GenericConditionEvaluator;
import org.springframework.context.annotation.Primary;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@Primary
public class SpelConditionEvaluator implements ConditionEvaluator {

    private static final Pattern CONTAINS_SUGAR_PATTERN =
            Pattern.compile("([a-zA-Z0-9_.#'\\[\\]]+)\\s+contains\\s+([a-zA-Z0-9_.#'\"\\[\\]]+)");

    private final ExpressionParser parser = new SpelExpressionParser();
    private final Map<String, Expression> compiledCache = new ConcurrentHashMap<>();
    private final OntologyFactPropertyAccessor propertyAccessor = new OntologyFactPropertyAccessor();

    public ExpressionEvalResult evaluate(String rawExpression, LogicalQueryFactResult assembledResult) {
        EvaluationContext ctx = EvaluationContext.from(assembledResult);
        return evaluate(rawExpression, ctx);
    }
    @Override
    public void validateSyntax(String expression) {
        if (expression == null || expression.isBlank()) {
            return;
        }
        String normalized = normalizeSugar(expression.trim());
        compiledCache.computeIfAbsent(normalized, parser::parseExpression);
    }
    public ExpressionEvalResult evaluate(String rawExpression, EvaluationContext ctx) {
        if (rawExpression == null || rawExpression.isBlank()) {
            return new ExpressionEvalResult(false, List.of(), "未配置表达式，默认返回 false");
        }

        String normalizedExpr = normalizeSugar(rawExpression.trim());
        Expression compiled = compiledCache.computeIfAbsent(normalizedExpr, parser::parseExpression);

        OntologyFactPropertyAccessor.FactRootObject root = new OntologyFactPropertyAccessor.FactRootObject(
                ctx.primaryObject(),
                ctx.relatedObjects(),
                ctx.links()
        );

        SimpleEvaluationContext spelContext = buildSandboxedContext(root);
        Boolean result = compiled.getValue(spelContext, root, Boolean.class);
        boolean matched = Boolean.TRUE.equals(result);

        return new ExpressionEvalResult(
                matched,
                List.copyOf(root.getAccessedFacts()),
                "SpEL 表达式 [" + rawExpression.trim() + "] -> " + matched
        );
    }

    /**
     * 将可读语法糖 `left contains right` 转换为 SpEL 自定义函数调用 `#contains(left, right)`
     */
    private String normalizeSugar(String expr) {
        Matcher matcher = CONTAINS_SUGAR_PATTERN.matcher(expr);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String left = matcher.group(1).trim();
            String right = matcher.group(2).trim();
            matcher.appendReplacement(sb, Matcher.quoteReplacement("#contains(" + left + ", " + right + ")"));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private SimpleEvaluationContext buildSandboxedContext(OntologyFactPropertyAccessor.FactRootObject root) {
        SimpleEvaluationContext context = SimpleEvaluationContext
                .forPropertyAccessors(propertyAccessor)
                .withRootObject(root)
                .withInstanceMethods() // 仅允许基础集合/字符串等安全实例方法
                .build();

        // 暴露根变量，方便表达式显式使用 #primary / #related / #links
        context.setVariable("primary", root.getPrimary());
        context.setVariable("related", root.getRelatedByType());
        context.setVariable("relatedObjects", root.getAllRelated());
        context.setVariable("links", root.getLinks());

        // 注册白名单自定义函数
        registerFunction(context, "contains", OntologySpelFunctions.class, "contains", Object.class, Object.class);
        registerFunction(context, "linkVerified", OntologySpelFunctions.class, "linkVerified",
                AssembledBusinessObject.class, List.class, List.class, String.class);
        registerFunction(context, "anyMatch", OntologySpelFunctions.class, "anyMatch",
                List.class, String.class, Object.class);

        return context;
    }

    private void registerFunction(
            SimpleEvaluationContext context,
            String name,
            Class<?> clazz,
            String methodName,
            Class<?>... paramTypes
    ) {
        try {
            Method method = clazz.getMethod(methodName, paramTypes);
            context.setVariable(name, method);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("注册 SpEL 函数失败: " + name, e);
        }
    }

}
