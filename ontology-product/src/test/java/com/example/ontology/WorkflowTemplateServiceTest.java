package com.example.ontology;

import static com.example.ontology.Model.*;
import static org.junit.jupiter.api.Assertions.*;

import com.example.ontology.service.common.AuthorizeService;
import com.example.ontology.service.common.WorkflowTemplateService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.nio.file.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

class WorkflowTemplateServiceTest {
  @TempDir Path directory;
  private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
  private final AuthorizeService auth = new AuthorizeService();
  private final WorkflowDraftRequest draft = new WorkflowDraftRequest("处理 E018", new WorkflowDag(
      List.of(new WorkflowNode("impact", "IMPACT_ANALYSIS", "E018", List.of()))));

  @Test
  void templatesSurviveServiceRestartWithSameDag() {
    Path file = directory.resolve("templates.json");
    var service = new WorkflowTemplateService(json, file.toString(), auth);
    var template = service.save("leader-l03", "我的模板", draft);
    var restarted = new WorkflowTemplateService(json, file.toString(), auth);
    assertEquals(List.of(template), restarted.list("leader-l03"));
    assertEquals(draft.dag(), restarted.get("leader-l03", template.id()).dag());
  }

  @Test
  void rejectsUnauthorizedAndInvalidNames() {
    var service = new WorkflowTemplateService(json, directory.resolve("templates.json").toString(), auth);
    assertThrows(ResponseStatusException.class, () -> service.save("outsider", "模板", draft));
    assertThrows(ResponseStatusException.class, () -> service.save("leader-l03", " ", draft));
    assertThrows(ResponseStatusException.class, () -> service.get("leader-l03", "missing"));
    assertTrue(service.list("leader-l03").isEmpty());
  }

  @Test
  void failedSaveDoesNotCreateInMemoryRecord() throws Exception {
    Path parent = directory.resolve("file-not-directory"); Files.writeString(parent, "occupied");
    var service = new WorkflowTemplateService(json, parent.resolve("templates.json").toString(), auth);
    assertThrows(IllegalStateException.class, () -> service.save("leader-l03", "模板", draft));
    assertTrue(service.list("leader-l03").isEmpty());
  }
}
