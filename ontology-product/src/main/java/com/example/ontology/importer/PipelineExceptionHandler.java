package com.example.ontology.importer;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@RestControllerAdvice
public class PipelineExceptionHandler {

    @ExceptionHandler(SchemaValidationException.class)
    public ResponseEntity handleSchemaValidation(SchemaValidationException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                "code", "SCHEMA_VALIDATION_FAILED",
                "target", ex.getTargetName(),
                "message", ex.getMessage(),
                "errors", ex.getErrors()
        ));
    }
}
