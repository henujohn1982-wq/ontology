package com.example.ontology.service.orderproduct;

import java.util.List;

public class OntologyValidationException extends RuntimeException {
    private final List<String> violations;

    public OntologyValidationException(List<String> violations) {
        super("逻辑查询未通过本体定义校验: " + String.join("; ", violations));
        this.violations = violations;
    }

    public List<String> getViolations() {
        return violations;
    }
}
