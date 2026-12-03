package com.item.platform.common.service;

import com.item.platform.common.model.models.*;
import com.item.platform.model.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** 模板持久化到本地 JSON；仅保存意图和 DAG，每次运行重新生成事件确认方案。 */
@Service
public class WorkflowTemplateService {
  private final ObjectMapper mapper;
  private final Path file;
  private final AuthorizeService auth;
  private final List<WorkflowTemplate> templates;

  public WorkflowTemplateService(ObjectMapper mapper,
      @Value("${ontology.workflow-templates:data/workflow-templates.json}") String file,
      AuthorizeService auth) {
    this.mapper = mapper; this.file = Path.of(file).toAbsolutePath(); this.auth = auth;
    try {
      this.templates = Files.exists(this.file)
          ? new ArrayList<>(mapper.readValue(Files.readString(this.file), new TypeReference<List<WorkflowTemplate>>() {}))
          : new ArrayList<>();
    } catch (IOException e) { throw new IllegalStateException("无法读取工作流模板", e); }
  }

  public synchronized List<WorkflowTemplate> list(String actor) {
    auth.authorize(actor);
    return templates.stream().filter(t -> t.owner().equals(actor)).toList();
  }

  public synchronized WorkflowTemplate get(String actor, String templateId) {
    auth.authorize(actor);
    return templates.stream().filter(t -> t.owner().equals(actor) && t.id().equals(templateId)).findFirst()
        .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "工作流模板不存在"));
  }

  public synchronized WorkflowTemplate save(String actor, String name, WorkflowDraftRequest draft) {
    auth.authorize(actor);
    auth.require(name != null && !name.isBlank() && name.length() <= 100, HttpStatus.BAD_REQUEST, "模板名称需为 1–100 个字符");
    var template = new WorkflowTemplate(UUID.randomUUID().toString(), name.trim(), draft.intent(), draft.dag(), Instant.now(), actor);
    var next = new ArrayList<>(templates); next.add(template);
    try {
      Files.createDirectories(file.getParent());
      Path temporary = Files.createTempFile(file.getParent(), "workflow-templates-", ".tmp");
      mapper.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), next);
      try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
      catch (AtomicMoveNotSupportedException e) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
      templates.add(template);
      return template;
    } catch (IOException e) { throw new IllegalStateException("工作流模板保存失败", e); }
  }
}
