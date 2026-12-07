package com.item.platform.ontology.service;

import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.RuleEvaluationResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public interface ConditionEvaluator {

    record EvaluationContext(
            AssembledBusinessObject primaryObject,
            List<LogicalQueryFactResult.AssembledBusinessObject> relatedObjects,
            List<AssembledLinkRelation> links,
            Map<String, List<AssembledBusinessObject>> relatedByType
    ) {
        public static EvaluationContext from(LogicalQueryFactResult result) {
            AssembledBusinessObject primary = result.primaryObject();
            List<AssembledBusinessObject> related = result.relatedObjects() != null ? result.relatedObjects() : List.of();
            List<AssembledLinkRelation> links = result.links() != null ? result.links() : List.of();

            Map<String, List<AssembledBusinessObject>> grouped = new LinkedHashMap<>();
            for (AssembledBusinessObject obj : related) {
                if (obj != null && obj.objectType() != null) {
                    grouped.computeIfAbsent(obj.objectType(), k -> new ArrayList<>()).add(obj);
                }
            }
            return new EvaluationContext(primary, related, links, grouped);
        }
    }

    record ExpressionEvalResult(
            boolean matched,
            List<RuleEvaluationResult.ReferencedFactSnapshot> usedFacts,
            String summary
    ) {}

    ExpressionEvalResult evaluate(String expression, EvaluationContext ctx);

    /**
     * 启动期或配置热更新时预编译/校验表达式语法合法性
     */
    void validateSyntax(String expression);
}
