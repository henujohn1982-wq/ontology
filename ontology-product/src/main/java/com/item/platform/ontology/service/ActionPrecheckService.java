package com.item.platform.ontology.service;
import com.item.platform.model.RuleEvaluationResult;
import com.item.platform.model.RuleEvaluationResult.*;
import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import com.item.platform.ontology.request.ActionExecuteRequest;
import com.item.platform.ontology.request.ActionExecuteRequest.*;
import org.springframework.beans.factory.annotation.Autowired;
import com.item.platform.ontology.service.GenericConditionEvaluator.*;
import org.springframework.stereotype.Service;
import com.item.platform.ontology.service.ConditionEvaluator.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

@Service
public class ActionPrecheckService extends  Baseservice {
    @Autowired
    private GenericConditionEvaluator conditionEvaluator;
    @Autowired
    private OntologyQueryService ontologyQueryService;
    @Autowired
    private OntologyFactService ontologyFactService;
    /**
     * 第五步主入口：基于第四步返回的 List<GenericRuleEvaluationOutcome> 与本体 ActionDef 执行重新核验
     */
    public List<ActionPrecheckReport> recheckBeforeExecution(OntologySchema ontologySchema,ActionExecuteRequest request) {
        String domain = ontologySchema.domain();
        FactSnapshot snapshot = ontologyFactService.loadFactSnapshot(ontologySchema,request.principal().getRoles());
        ActionSchema actionSchema = getActionSchema(ontologySchema,request.actionName());
        List<RuleEvaluationResult> evaluationResults = request.evaluationResults();
        if (evaluationResults == null || evaluationResults.isEmpty()) {
            return List.of(recheckSingle(ontologySchema, snapshot,actionSchema, request, null));
        }

        List<ActionExecuteRequest.ActionPrecheckReport> reports = new ArrayList<>(evaluationResults.size());
        for (RuleEvaluationResult evaluationResult : evaluationResults) {
            reports.add(recheckSingle(ontologySchema, snapshot,actionSchema, request, evaluationResult));
        }
        return reports;
    }
    public ActionSchema getActionSchema(OntologySchema ontologySchema,String actionName){
        ActionSchema actionSchema = ontologySchema.actions().stream()
                .filter(action -> Objects.equals(action.name(), actionName))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "领域 [" + ontologySchema.domain() + "] 中未定义 ActionSchema: " + actionName
                ));
        return actionSchema;
    }
    private ActionPrecheckReport recheckSingle(
            OntologySchema ontologySchema,
            FactSnapshot snapshot,
            ActionSchema actionSchema,
            ActionExecuteRequest request,
            RuleEvaluationResult basis
    ) {
        String now = Instant.now().toString();
        String precheckId = "PRE-" + UUID.randomUUID().toString().substring(0, 8);
        String basisEvalId = basis != null ? basis.evaluationId() : null;

        List<PrecheckCheckDetail> checks = new ArrayList<>();
        List<String> blockingReasons = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        Map<String, Object> resolvedParams = resolveParameters(actionSchema, request, basis);
        String idemKey = resolveIdempotencyKey(actionSchema, request, resolvedParams, basisEvalId);


        // 2. 依据有效性核验（若传入了第四步评估结果，校验其是否命中与目标一致）
        if (basis != null) {
            boolean basisMatched = basis.matched();
            checks.add(new PrecheckCheckDetail(
                    "EVALUATION_BASIS_MATCHED", "BASIS", basisMatched, true,
                    basisMatched
                            ? "第四步规则 [" + basis.ruleId() + "] 已命中（" + basis.derivedProperty() + "=" + basis.derivedValue() + "）"
                            : "第四步规则 [" + basis.ruleId() + "] 未命中，不满足触发前提"
            ));
            if (!basisMatched) {
                blockingReasons.add("评估依据 [" + basisEvalId + "] 未命中规则条件");
            }
        }

        // 3. 角色权限核验
        boolean roleOk = hasRoleAccess(actionSchema.allowedRoles(), request.principal().getRoles().getFirst());
        String roleMsg = roleOk
                ? "角色 [" + request.principal().getRoles().getFirst() + "] 具备执行权限"
                : "角色 [" + request.principal().getRoles().getFirst() + "] 无权执行 Action [" + actionSchema.name() + "]";
        checks.add(new PrecheckCheckDetail("ROLE_PERMISSION", "ROLE", roleOk, true, roleMsg));
        if (!roleOk) {
            blockingReasons.add(roleMsg);
        }

        // 4. 参数契约核验
        List<String> paramErrors = validateParameters(actionSchema, resolvedParams);
        boolean paramsOk = paramErrors.isEmpty();
        checks.add(new PrecheckCheckDetail(
                "PARAMETER_CONTRACT", "PARAMETER", paramsOk, true,
                paramsOk ? "参数契约校验通过" : String.join("; ", paramErrors)
        ));
        blockingReasons.addAll(paramErrors);

        // 5. 从事实数据源重新拉取最新主对象、关联对象与已核验关系，并求值 ActionDef.preconditions
        EvaluationContext liveContext = rebuildLiveEvaluationContext(ontologySchema,snapshot, request, basis, resolvedParams);
        for (PreconditionSchema pre : actionSchema.preConditionsOrDefault()) {
            ExpressionEvalResult eval = conditionEvaluator.evaluate(pre.expression(), liveContext);
            boolean passed = eval.matched();
            boolean blocking = pre.isBlockingOrDefault();
            String msg = passed
                    ? "前置条件 [" + pre.code() + "] 通过: " + pre.expression()
                    : ((pre.errorMessage() != null && !pre.errorMessage().isBlank())
                       ? pre.errorMessage()
                       : "前置条件 [" + pre.code() + "] 未通过: " + pre.expression());

            checks.add(new PrecheckCheckDetail(pre.code(), "PRECONDITION", passed, blocking, msg));
            if (!passed) {
                if (blocking) {
                    blockingReasons.add(msg);
                } else {
                    warnings.add(msg);
                }
            }
        }


        // 6. 审批状态核验
        String approvalStatus = "NOT_REQUIRED";
        boolean approvalBlocked = false;
        if (actionSchema.requiresApproval()) {
            if (Boolean.TRUE.equals(request.approvalGranted())) {
                approvalStatus = "APPROVED";
                checks.add(new PrecheckCheckDetail("APPROVAL_CHECK", "APPROVAL", true, false, "审批已通过"));
            } else {
                approvalStatus = "PENDING";
                approvalBlocked = true;
                String msg = "需要审批角色 [" + actionSchema.approvalRole() + "] 审批通过后方可执行";
                checks.add(new PrecheckCheckDetail("APPROVAL_CHECK", "APPROVAL", false, false, msg));
            }
        }

        String decision;
        boolean readyToExecute;
        if (!blockingReasons.isEmpty()) {
            decision = "REJECTED";
            readyToExecute = false;
        } else if (approvalBlocked) {
            decision = "PENDING_APPROVAL";
            readyToExecute = false;
        } else {
            decision = "READY";
            readyToExecute = true;
        }

        return new ActionPrecheckReport(
                precheckId,
                ontologySchema.domain(),
                actionSchema.name(),
                idemKey,
                basisEvalId,
                readyToExecute,
                decision,
                approvalStatus,
                resolvedParams,
                checks,
                blockingReasons,
                warnings,
                now
        );
    }

    private Map<String, Object> resolveParameters(
            ActionSchema actionDef,
            ActionExecuteRequest request,
            RuleEvaluationResult basis
    ) {
        Map<String, Object> resolved = new LinkedHashMap<>();
        if (request.parameters() != null) {
            resolved.putAll(request.parameters());
        }
        return resolved;
    }

    private String resolveIdempotencyKey(
            ActionSchema actionDef,
            ActionExecuteRequest request,
            Map<String, Object> params,
            String basisEvalId
    ) {
        if (request.idempotencyKey() != null && !request.idempotencyKey().isBlank()) {
            return request.idempotencyKey();
        }
        return actionDef.name() + ":" + (basisEvalId != null ? basisEvalId : UUID.randomUUID());
    }
    private List<String> validateParameters(ActionSchema actionDef, Map<String, Object> params) {
        List<String> errors = new ArrayList<>();
        for (ActionParameterSchema spec : actionDef.parametersOrDefault()) {
            Object val = params.get(spec.name());
            if (spec.isRequiredOrDefault() && (val == null || String.valueOf(val).isBlank())) {
                errors.add("缺少必填参数 [" + spec.name() + "]");
                continue;
            }
            if (val != null && spec.allowedValues() != null && !spec.allowedValues().isEmpty()) {
                boolean matched = spec.allowedValues().stream()
                        .anyMatch(v -> Objects.equals(String.valueOf(v), String.valueOf(val)));
                if (!matched) {
                    errors.add("参数 [" + spec.name() + "] 值 [" + val + "] 不在允许范围内");
                }
            }
            if (val != null && spec.type() != null && !matchesType(spec.type(), val)) {
                errors.add("参数 [" + spec.name() + "] 类型不匹配，期望 [" + spec.type() + "]");
            }
        }
        return errors;
    }

    private boolean matchesType(String type, Object val) {
        return switch (type.toUpperCase(Locale.ROOT)) {
            case "STRING" -> val instanceof String;
            case "BOOLEAN" -> val instanceof Boolean;
            case "INTEGER" -> {
                if (val instanceof Integer || val instanceof Long) yield true;
                try { new BigDecimal(String.valueOf(val)).intValueExact(); yield true; }
                catch (Exception e) { yield false; }
            }
            case "NUMBER" -> {
                if (val instanceof Number) yield true;
                try { new BigDecimal(String.valueOf(val)); yield true; }
                catch (Exception e) { yield false; }
            }
            case "LIST" -> val instanceof Collection<?>;
            default -> true;
        };
    }

    /**
     * 依据第四步引用对象、参数值与本体对象定义，从事实数据源重新查询最新状态并构建求值上下文
     */
    private EvaluationContext rebuildLiveEvaluationContext(
            OntologySchema ontologySchema,
            FactSnapshot snapshot,
            ActionExecuteRequest request,
            RuleEvaluationResult basis,
            Map<String, Object> resolvedParams
    ) {
        AssembledBusinessObject livePrimary = null;
        if (basis != null && basis.targetObjectType() != null && basis.targetCanonicalId() != null) {
            livePrimary =   ontologyFactService.findObject(ontologySchema,basis.targetObjectType(), basis.targetCanonicalId()).orElse(null);
        }

        // 用 Map 去重收集最新关联对象
        Map<String, AssembledBusinessObject> relatedMap = new LinkedHashMap<>();

        // 1) 从第四步 referencedFacts 定位关联对象并重新回查最新事实
        if (basis != null && basis.supportingFacts() != null) {
            for (ReferencedFactSnapshot ref : basis.supportingFacts()) {
                if (ref.objectType() != null && ref.canonicalId() != null) {
                    boolean isPrimary = livePrimary != null
                            && ref.objectType().equals(livePrimary.objectType())
                            && ref.canonicalId().equals(livePrimary.canonicalId());
                    if (!isPrimary) {
                        ontologyFactService.findObject(ontologySchema,ref.objectType(), ref.canonicalId())
                                .ifPresent(obj -> relatedMap.put(obj.objectType() + ":" + obj.canonicalId(), obj));
                    }
                }
            }
        }

        // 2) 结合本体 LinkDef 与参数名称动态解析关联实体 ID（无需硬编码对象名）
        Collection<LinkSchema> linkDefs = ontologySchema.links();
        for (Map.Entry<String, Object> param : resolvedParams.entrySet()) {
            if (param.getValue() == null) continue;
            String key = param.getKey();
            String idVal = String.valueOf(param.getValue());
            for (LinkSchema link : linkDefs) {
                // 若参数名与关系目标对象或参数键匹配（如 assigneeId -> MaintenanceEngineer, equipmentId -> Equipment）
                if (matchesParameterToLinkTarget(key, link.to())) {
                    ontologyFactService.findObject(ontologySchema,link.to(), idVal)
                            .ifPresent(obj -> relatedMap.put(obj.objectType() + ":" + obj.canonicalId(), obj));
                }
            }
        }

        // 3) 注入操作人上下文（related.Actor.*）
        Map<String, Object> actorAttrs = new LinkedHashMap<>();
        actorAttrs.put("userId", request.principal().getUserId());
        actorAttrs.put("role", request.principal().getRoles().getFirst());
//        if (request.actorAttributes() != null) {
//            actorAttrs.putAll(request.actorAttributes());
//        }
        AssembledBusinessObject actorObj = new AssembledBusinessObject("Actor", request.principal().getUserId(), actorAttrs, null);
        relatedMap.put("Actor:" + request.principal().getUserId(), actorObj);

        List<LogicalQueryFactResult.AssembledLinkRelation> verifiedLinks = snapshot.verifiedLinks();
        LogicalQueryFactResult liveResult = new LogicalQueryFactResult(
                livePrimary,
                new ArrayList<>(relatedMap.values()),
                verifiedLinks
        );
        return EvaluationContext.from(liveResult);
    }

    private boolean matchesParameterToLinkTarget(String paramName, String targetObjectType) {
        if (paramName == null || targetObjectType == null) return false;
        String lowerParam = paramName.toLowerCase(Locale.ROOT);
        String lowerTarget = targetObjectType.toLowerCase(Locale.ROOT);
        if (lowerParam.equals(lowerTarget + "id")) {
            return true;
        }
        // 常见指派/目标语义后缀映射（如 assigneeId 对应目标对象包含 Engineer）
        return ("assigneeid".equals(lowerParam) && lowerTarget.contains("engineer"))
                || ("targetid".equals(lowerParam) && !lowerParam.isBlank());
    }
}
