package com.example.ontology;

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
