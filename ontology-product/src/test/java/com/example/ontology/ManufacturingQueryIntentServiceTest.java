package com.example.ontology;

import com.example.ontology.dto.logical.LogicalQuery;
import com.example.ontology.request.UserRequest;
import com.example.ontology.service.common.LLMService;
import com.example.ontology.manufacturing.service.OntologyLLMQueryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ManufacturingQueryIntentServiceTest {
    private static final String QUERY_JSON = """
            {
              "objectType": "ProductionOrder",
              "filter": {
                "and": [
                  {"link": "dependsOnEquipment", "property": "status", "operator": "eq", "value": "故障停机"},
                  {"property": "status", "operator": "neq", "value": "已完成"}
                ]
              },
              "include": ["dependsOnEquipment"]
            }
            """;


}
