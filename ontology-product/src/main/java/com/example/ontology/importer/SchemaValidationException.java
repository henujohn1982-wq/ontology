package com.example.ontology.importer;

import java.util.List;

public class SchemaValidationException extends RuntimeException {
    private final String targetName;
    private final List<String> errors;

    public SchemaValidationException(String targetName, List<String> errors) {
        super(targetName + " 未通过 JSON Schema 校验: " + String.join("; ", errors));
        this.targetName = targetName;
        this.errors = errors;
    }

    public String getTargetName() {
        return targetName;
    }

    public List<String> getErrors() {
        return errors;
    }
}
