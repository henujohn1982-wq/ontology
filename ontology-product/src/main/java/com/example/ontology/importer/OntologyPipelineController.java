package com.example.ontology.importer;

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

    /**
     * 动态传入四份文件路径：先校验再落库 Neo4j
     */
//    @PostMapping("/validate-and-ingest/files")
//    public HttpEntity<Map<String, Object>>  validateAndIngestByFiles(
//            @RequestParam String ontologySchemaLocation,
//            @RequestParam String ontologyDataLocation,
//            @RequestParam String factsSchemaLocation,
//            @RequestParam String factsDataLocation
//    ) throws IOException {
//        return ResponseEntity.ok(ingestService.validateAndIngest(
//                ontologySchemaLocation, ontologyDataLocation, factsSchemaLocation, factsDataLocation
//        ));
//    }
}
