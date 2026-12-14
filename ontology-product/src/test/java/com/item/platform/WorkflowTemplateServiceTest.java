package com.item.platform;

import com.item.platform.common.model.models.*;
import static org.junit.jupiter.api.Assertions.*;

import com.item.platform.common.service.AuthorizeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.nio.file.*;
import java.util.List;

import com.item.platform.common.service.WorkflowTemplateService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

class WorkflowTemplateServiceTest {
  @TempDir Path directory;
  private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
  private final AuthorizeService auth = new AuthorizeService();
  private final WorkflowDraftRequest draft = new WorkflowDraftRequest("处理 E018", new WorkflowDag(
      List.of(new WorkflowNode("impact", "IMPACT_ANALYSIS", "E018", List.of()))));




}
