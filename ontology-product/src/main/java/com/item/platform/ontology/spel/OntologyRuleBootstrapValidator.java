package com.item.platform.ontology.spel;

import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import com.item.platform.ontology.service.Baseservice;
import com.item.platform.ontology.service.OntologyQueryService;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Component
public class OntologyRuleBootstrapValidator {
    @Autowired
    private OntologyQueryService ontologyQueryService;
    @Autowired
    private SpelConditionEvaluator conditionEvaluator;
    @PostConstruct
    public void precompileAndValidateAll() {
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(Baseservice.DEFAULT_DOMAIN, List.of("PRODUCTION_SUPERVISOR"));
        Set<String> knownObjectTypes = ontologySchema.objects().stream()
                .map(ObjectSchema::name)
                .collect(Collectors.toSet());

        // 1. 预编译第四步所有规则表达式（失败即快速暴露配置错误，避免运行时才报错）
        for (RuleSchema rule : ontologySchema.rules()) {
            if (rule.isEnabledOrDefault() && rule.conditionExpression() != null) {
                conditionEvaluator.validateSyntax(rule.conditionExpression());
                log.info("已预编译本体规则 [{} {}]: {}", rule.ruleId(), rule.version(), rule.conditionExpression());
            }
        }

        // 2. 预编译第五步所有 Action 的前置条件表达式
        for (ActionSchema action : ontologySchema.actions()) {
            for (PreconditionSchema pre : action.preConditionsOrDefault()) {
                conditionEvaluator.validateSyntax(pre.expression());
                log.info("已预编译 Action [{}] 前置条件 [{}]: {}", action.name(), pre.code(), pre.expression());
            }
        }
    }
}
