package com.item.platform.importer;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/neo4j/ontology/pipeline")
@RequiredArgsConstructor
public class OntologyPipelineController {

    @Autowired
    private OntologyNeo4jIngestService ingestService;

    /**
     * 使用默认配置路径：先校验 JSON Schema，通过后再落库 Neo4j
     */
    @PostMapping("/validate-and-import")
    public  HttpEntity<Map<String, Object>> validateAndIngestDefault() throws IOException {
        return ResponseEntity.ok(ingestService.validateAndIngestConfigured());
    }
}
