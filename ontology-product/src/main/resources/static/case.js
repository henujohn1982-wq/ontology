let pendingPlan = null;
let caseBusy = false;
let activeCaseTab = 'create';
let workflowDraft = null;
let draftPreview = null;
let workflowTemplates = [];
let activeTemplateId = null;
const templateStatuses = new Map();

function setCaseBusy(busy) {
  caseBusy = busy;
  for (const id of ['caseRun','caseCancel','intent','actor','templateName','createWorkflowTab','runWorkflowTab','refreshTemplates']) $(id).disabled = busy;
  $('saveWorkflow').disabled = busy || !draftPreview || !$('templateName').value.trim();
  $('caseConfirm').disabled = busy || !$('caseApprovalCheck')?.checked;
  document.querySelectorAll('[data-run-template]').forEach(button => button.disabled = busy);
}
function switchWorkflowTab(tab) {
  if (caseBusy) return;
  activeCaseTab = tab;
  for (const [key, id] of [['create','createWorkflow'],['run','runWorkflow']]) {
    const selected = key === tab;
    $(id+'Panel').hidden = !selected;
    $(id+'Tab').classList.toggle('active', selected);
    $(id+'Tab').setAttribute('aria-selected', String(selected));
    $(id+'Tab').tabIndex = selected ? 0 : -1;
  }
  if (tab === 'run') return refreshWorkflowTemplates();
}
function invalidateCasePlan() {
  pendingPlan = null;
  $('caseConfirm').style.display = 'none';
  $('caseCancel').style.display = 'none';
  $('caseApproval')?.remove();
}
function invalidateWorkflowDraft() {
  workflowDraft = null; draftPreview = null;
  $('draftDag').replaceChildren(); $('draftDag').className = 'workflow-empty';
  $('draftDag').textContent = '需求已更新，请重新点击“方案预案”。';
  $('draftScheme').replaceChildren(); $('draftScheme').className = 'workflow-empty';
  $('draftScheme').textContent = '点击“方案预案”后将在这里生成建议方案。';
  setCaseBusy(false);
}
function workflowStep(target, title, data, isMarkdown = false) {
  const section = document.createElement('div'); section.className = 'step done';
  const body = document.createElement('div'); const label = document.createElement('strong'); label.textContent = title;
  const content = document.createElement(isMarkdown ? 'div' : 'pre');
  if (isMarkdown) { content.className = 'markdown'; content.innerHTML = markdown(data || ''); }
  else content.textContent = pretty(data);
  body.append(label, content); section.append(body); $(target).append(section);
}
function workflowResponse(result) {
  $('json').textContent = pretty(result); $('status').className = 'status ok'; $('status').textContent = 'HTTP 200';
}
function workflowError(error, target) {
  $(target).textContent = error.message;
  $('json').textContent = pretty({error:error.message}); $('status').className = 'status error'; $('status').textContent = '请求失败';
}
// 方案预览和模板运行共用后端的确认数据结构。
function readPreviewConfirmation(result) {
  const confirmation = result?.confirmation;
  if (!Array.isArray(confirmation?.planChanges)) {
    throw new Error('方案预览接口缺少排产变更列表（confirmation.planChanges）');
  }
  return confirmation;
}
function renderCaseConfirmation(confirmation) {
  const section = document.createElement('section');
  section.id = 'caseApproval';
  section.className = 'case-approval';
  const title = document.createElement('h3');
  title.textContent = '请人工确认故障事件与业务动作';
  const source = document.createElement('p');
  source.textContent = '数据来源：' + confirmation.source;
  const event = confirmation.event;
  const fields = document.createElement('dl');
  for (const [label, value] of [
    ['故障事件', event.eventId], ['设备', event.equipmentId],
    ['事件类型 / 来源', `${event.eventType || '—'} / ${event.source || '—'}`],
    ['故障时间', event.occurredAt], ['预计恢复', event.estimatedRecoveryTime],
    ['故障描述', event.description]
  ]) {
    const dt = document.createElement('dt'); dt.textContent = label;
    const dd = document.createElement('dd'); dd.textContent = value;
    fields.append(dt, dd);
  }
  const actions = document.createElement('ol');
  for (const action of confirmation.actions) {
    const item = document.createElement('li');
    item.textContent = action.action === 'AdjustProductionPlan'
      ? `调整 ${action.equipmentId} 的未完成订单排产，预计恢复时间 ${action.estimatedRecoveryTime}`
      : `创建维修工单：设备 ${action.equipmentId}，订单 ${action.productionOrderId}，维修人员 ${action.assigneeId}。方案：${action.repairPlan}`;
    actions.append(item);
  }
  const details = document.createElement('details');
  const summary = document.createElement('summary'); summary.textContent = '查看排产变更与完整动作参数';
  const pre = document.createElement('pre');
  pre.textContent = pretty({planChanges: confirmation.planChanges, actions: confirmation.actions});
  details.append(summary, pre);
  const notice = document.createElement('p'); notice.textContent = confirmation.notice;
  const label = document.createElement('label'); label.className = 'case-approval-check';
  const check = document.createElement('input'); check.type = 'checkbox'; check.id = 'caseApprovalCheck';
  check.onchange = () => { $('caseConfirm').disabled = caseBusy || !check.checked; };
  label.append(check, document.createTextNode('我已核对以上事件、排产变更和维修方案，同意执行这两项业务动作。'));
  section.append(title, source, fields, actions, details, notice, label);
  $('runTimeline').append(section);
}

async function runCase() {
  if (activeCaseTab === 'run') return refreshWorkflowTemplates();
  if (caseBusy) return;
  const intent = $('intent').value.trim();
  if (!intent) { $('createStatus').textContent = '请输入业务需求'; return; }
  invalidateWorkflowDraft();
  setCaseBusy(true);
  $('createStatus').textContent = 'Supervisor 正在分析并创建工作流…';
  try {
    const result = await request('/api/workflows/draft', $('actor').value.trim(), {method:'POST',body:JSON.stringify({intent})});
    workflowDraft = result;
    $('draftDag').className = ''; $('draftDag').replaceChildren(renderDag(result.dag));
    if (!$('templateName').value.trim()) $('templateName').value = 'E018 故障排产与报修工作流';
    workflowResponse(result);
    $('createStatus').textContent = '工作流已创建，正在运行 DAG 并生成建议方案…';
    const preview = await request('/api/workflows/preview', $('actor').value.trim(), {method:'POST',body:JSON.stringify({intent:result.intent,dag:result.dag})});
    const {planChanges} = readPreviewConfirmation(preview);
    draftPreview = preview; $('draftScheme').className = 'timeline'; $('draftScheme').replaceChildren();
    workflowStep('draftScheme','DAG · 节点运行结果',preview.realtimeData);
    const affectedOrders = planChanges.map(change => change.orderId).join('、');
    const advice = `**受影响订单**　${affectedOrders || '无'}\n\n${preview.analysis || ''}`;
    workflowStep('draftScheme','建议方案 · 排产与维修',advice,true);
    workflowStep('draftScheme','待核对的排产变更',planChanges);
    $('createStatus').textContent = '建议方案已生成，可保存模板；尚未执行业务动作';
    workflowResponse(preview);
  } catch (e) { workflowError(e,'createStatus'); }
  finally { setCaseBusy(false); }
}
async function saveWorkflowTemplate() {
  if (caseBusy || !draftPreview || !$('templateName').value.trim()) return;
  setCaseBusy(true);
  try {
    const result = await request('/api/workflows/templates', $('actor').value.trim(), {method:'POST',body:JSON.stringify({name:$('templateName').value.trim(),planId:draftPreview.planId})});
    $('createStatus').textContent = '模板“'+result.name+'”已保存，可在工作流运行中运行'; workflowResponse(result);
    draftPreview = null;
    setCaseBusy(false); await switchWorkflowTab('run');
  } catch (e) { workflowError(e,'createStatus'); }
  finally { setCaseBusy(false); }
}
function renderWorkflowTemplates() {
  const container = $('workflowTemplates'); container.replaceChildren(); $('templateCount').textContent = workflowTemplates.length;
  if (!workflowTemplates.length) { const empty = document.createElement('div'); empty.className = 'workflow-empty'; empty.textContent = '暂无工作流模板，请先在“工作流创建”中生成方案并保存模板。'; container.append(empty); return; }
  const table = document.createElement('table'); table.className = 'table';
  const head = document.createElement('thead'); const headers = document.createElement('tr');
  for (const name of ['工作流模板','节点','保存时间','状态','操作']) { const th = document.createElement('th'); th.textContent = name; headers.append(th); }
  head.append(headers); const body = document.createElement('tbody');
  for (const template of workflowTemplates) {
    const row = document.createElement('tr'); const name = document.createElement('td');
    const title = document.createElement('div'); title.className = 'workflow-template-name'; title.textContent = template.name;
    const intent = document.createElement('div'); intent.className = 'workflow-template-intent'; intent.textContent = template.intent; name.append(title,intent);
    const count = document.createElement('td'); count.textContent = template.dag.nodes.length;
    const date = document.createElement('td'); date.className = 'workflow-template-date'; date.textContent = new Date(template.createdAt).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false});
    const status = document.createElement('td'); status.textContent = templateStatuses.get(template.id) || '已保存';
    const action = document.createElement('td'); const button = document.createElement('button'); button.className = 'button ghost'; button.textContent = '运行';
    button.dataset.runTemplate = template.id; button.disabled = caseBusy; button.onclick = () => runWorkflowTemplate(template); action.append(button);
    row.append(name,count,date,status,action); body.append(row);
  }
  table.append(head,body); container.append(table);
}
async function refreshWorkflowTemplates() {
  if (caseBusy) return;
  setCaseBusy(true);
  try { workflowTemplates = await request('/api/workflows/templates',$('actor').value.trim()); renderWorkflowTemplates(); }
  catch (e) { workflowError(e,'caseStatus'); }
  finally { setCaseBusy(false); }
}
async function runWorkflowTemplate(template) {
  if (caseBusy) return;
  invalidateCasePlan(); activeTemplateId = template.id;
  $('runningWorkflow').hidden = false; $('runningWorkflowName').textContent = template.name;
  $('runTimeline').replaceChildren(); $('runDag').replaceChildren(renderDag(template.dag));
  $('runStage').textContent = '正在运行'; $('caseStatus').textContent = '正在运行保存的 DAG，生成当前方案…'; setCaseBusy(true);
  try {
    const result = await request('/api/workflows/templates/'+encodeURIComponent(template.id)+'/run',$('actor').value.trim(),{method:'POST'});
    const confirmation = readPreviewConfirmation(result);
    pendingPlan = result;
    workflowStep('runTimeline','DAG · 节点运行结果',result.realtimeData);
    workflowStep('runTimeline','方案 · 人工核对前预览',result.analysis,true);
    renderCaseConfirmation(confirmation);
    $('caseConfirm').style.display = 'inline-block'; $('caseCancel').style.display = 'inline-block';
    $('runStage').textContent = '待人工核对'; $('caseStatus').textContent = 'DAG 已运行并生成方案。请核对事件及动作，勾选确认后执行。';
    templateStatuses.set(template.id,'待人工核对'); renderWorkflowTemplates(); workflowResponse(result);
  } catch (e) { $('runStage').textContent = '运行失败'; workflowError(e,'caseStatus'); }
  finally { setCaseBusy(false); }
}
async function confirmCase() {
  if (caseBusy || !pendingPlan || !$('caseApprovalCheck')?.checked) return;
  setCaseBusy(true); $('caseStatus').textContent = '正在更新设备状态、调整排产并创建维修工单…';
  try {
    const result = await request('/api/case/execute',$('actor').value.trim(),{method:'POST',body:JSON.stringify({planId:pendingPlan.planId,confirmed:true})});
    workflowStep('runTimeline','MES · 已确认的故障事件',result.event);
    workflowStep('runTimeline','Action · 排产调整与维修工单回执',result.actionResults);
    workflowStep('runTimeline','执行结果',result.analysis,true);
    invalidateCasePlan(); $('runStage').textContent = '已执行'; $('caseStatus').textContent = '故障事件已接收，排产已调整，维修工单已创建';
    templateStatuses.set(activeTemplateId,'已执行'); renderWorkflowTemplates(); workflowResponse(result);
  } catch (e) { workflowError(e,'caseStatus'); }
  finally { setCaseBusy(false); }
}
async function cancelCase() {
  if (caseBusy || !pendingPlan) return;
  setCaseBusy(true);
  try {
    await request('/api/case/plans/'+encodeURIComponent(pendingPlan.planId),$('actor').value.trim(),{method:'DELETE'});
    invalidateCasePlan(); $('runStage').textContent = '已取消'; $('caseStatus').textContent = '已取消本次执行，未执行业务动作';
    templateStatuses.set(activeTemplateId,'已取消'); renderWorkflowTemplates();
  } catch (e) { workflowError(e,'caseStatus'); }
  finally { setCaseBusy(false); }
}
function initCaseUI() {
  $('caseRun').onclick = runCase; $('saveWorkflow').onclick = saveWorkflowTemplate;
  $('caseConfirm').onclick = confirmCase; $('caseCancel').onclick = cancelCase;
  $('createWorkflowTab').onclick = () => switchWorkflowTab('create'); $('runWorkflowTab').onclick = () => switchWorkflowTab('run');
  $('refreshTemplates').onclick = refreshWorkflowTemplates;
  $('intent').addEventListener('input',invalidateWorkflowDraft);
  $('templateName').addEventListener('input',() => setCaseBusy(false));
  $('actor').addEventListener('input',() => { invalidateCasePlan(); invalidateWorkflowDraft(); $('runningWorkflow').hidden = true; if(activeCaseTab==='run') refreshWorkflowTemplates(); });
  for (const id of ['createWorkflowTab','runWorkflowTab']) $(id).addEventListener('keydown',event => {
    if(event.key==='ArrowLeft'||event.key==='ArrowRight') { event.preventDefault(); const next = activeCaseTab==='create'?'run':'create'; switchWorkflowTab(next); $(next==='create'?'createWorkflowTab':'runWorkflowTab').focus(); }
  });
  refreshWorkflowTemplates();
}
