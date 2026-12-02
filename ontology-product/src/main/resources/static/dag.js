/* Render the Supervisor's dependency graph without external libraries. */
function renderDag(dag) {
  const root = document.createElement('div');
  root.className = 'dag';
  const nodes = Array.isArray(dag?.nodes) ? dag.nodes : [];
  const raw = document.createElement('details');
  const summary = document.createElement('summary');
  summary.textContent = '查看 DAG JSON';
  const pre = document.createElement('pre');
  pre.textContent = JSON.stringify(dag, null, 2);
  raw.append(summary, pre);
  const message = document.createElement('p');
  root.append(message);
  const byId = new Map(nodes.map(n => [n?.id, n]));
  const levels = new Map();
  let remaining = [...nodes];
  let invalid = !nodes.length || byId.size !== nodes.length || nodes.some(n =>
    !n || typeof n.id !== 'string' || !n.id ||
    (n.dependsOn != null && !Array.isArray(n.dependsOn)) ||
    (n.dependsOn || []).some(id => !byId.has(id)));
  while (!invalid && remaining.length) {
    const ready = remaining.filter(n => (n.dependsOn || []).every(id => levels.has(id)));
    if (!ready.length) { invalid = true; break; }
    ready.forEach(n => levels.set(n.id, Math.max(-1, ...(n.dependsOn || []).map(id => levels.get(id))) + 1));
    remaining = remaining.filter(n => !levels.has(n.id));
  }
  if (invalid) {
    message.textContent = nodes.length ? '无法绘制：节点 ID、依赖引用无效或存在循环依赖，请查看原始 JSON。' : '暂无执行节点。';
    root.append(raw);
    return root;
  }
  const groups = [];
  nodes.forEach(n => (groups[levels.get(n.id)] ||= []).push(n));
  const width = Math.max(320, ...groups.map(g => g.length * 240 + 32));
  const height = groups.length * 160 + 24;
  const positions = new Map();
  groups.forEach((group, row) => group.forEach((n, col) => positions.set(n.id, {
    x: (width - group.length * 240) / 2 + col * 240 + 10, y: row * 160 + 24
  })));
  const ns = 'http://www.w3.org/2000/svg';
  const svgEl = (tag, attrs = {}, text) => {
    const el = document.createElementNS(ns, tag);
    Object.entries(attrs).forEach(([key, value]) => el.setAttribute(key, value));
    if (text !== undefined) el.textContent = text;
    return el;
  };
  const viewport = document.createElement('div');
  viewport.className = 'dag-viewport';
  viewport.tabIndex = 0;
  viewport.setAttribute('aria-label', 'DAG 执行计划，可横向滚动');
  const svg = svgEl('svg', {width, height, viewBox: `0 0 ${width} ${height}`, role: 'group', 'aria-label': '执行计划依赖图，箭头由前置节点指向后续节点'});
  const markerId = 'dag-arrow-' + (++renderDag.sequence);
  const defs = svgEl('defs');
  const marker = svgEl('marker', {id: markerId, viewBox: '0 0 10 10', refX: 9, refY: 5, markerWidth: 7, markerHeight: 7, orient: 'auto'});
  marker.append(svgEl('path', {d: 'M 0 0 L 10 5 L 0 10 z', fill: '#8194b4'}));
  defs.append(marker); svg.append(defs);
  let edgeCount = 0;
  nodes.forEach(n => [...new Set(n.dependsOn || [])].forEach(id => {
    const a = positions.get(id), b = positions.get(n.id);
    const x1 = a.x + 110, y1 = a.y + 104, x2 = b.x + 110, y2 = b.y;
    const edge = svgEl('path', {d: `M ${x1} ${y1} C ${x1} ${y1 + 28}, ${x2} ${y2 - 28}, ${x2} ${y2}`, fill: 'none', stroke: '#8194b4', 'stroke-width': 2, 'marker-end': `url(#${markerId})`});
    edge.append(svgEl('title', {}, `${id} → ${n.id}`)); svg.append(edge); edgeCount++;
  }));
  const labels = {IMPACT_ANALYSIS: '故障影响分析', PRODUCTION_PLAN_PREVIEW: '排产调整计划', MAINTENANCE_PLAN: '设备维修方案'};
  const detail = document.createElement('div');
  detail.className = 'dag-detail';
  detail.textContent = '点击节点查看参数及依赖。';
  const short = value => String(value).length > 24 ? String(value).slice(0, 23) + '…' : String(value);
  nodes.forEach(n => {
    const {x, y} = positions.get(n.id);
    const group = svgEl('g', {transform: `translate(${x} ${y})`, tabindex: 0, role: 'button', 'aria-label': `${n.id}：${labels[n.type] || n.type}，依赖 ${(n.dependsOn || []).join('、') || '无'}`, 'aria-pressed': 'false', class: 'dag-node'});
    group.append(svgEl('title', {}, JSON.stringify(n, null, 2)), svgEl('rect', {width: 220, height: 104, rx: 12}), svgEl('text', {x: 14, y: 25, class: 'dag-id'}, short(n.id)), svgEl('text', {x: 14, y: 52, class: 'dag-label'}, short(labels[n.type] || n.type || '未知类型')), svgEl('text', {x: 14, y: 79, class: 'dag-equipment'}, short('设备：' + (n.equipmentId || '未指定'))));
    const select = () => {
      svg.querySelectorAll('.dag-node').forEach(el => el.setAttribute('aria-pressed', String(el === group)));
      detail.textContent = `节点 ${n.id} · ${n.type}\n前置依赖：${(n.dependsOn || []).join('、') || '无（起始节点）'}\n参数：${JSON.stringify(n, null, 2)}`;
    };
    group.addEventListener('click', select);
    group.addEventListener('keydown', event => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); select(); } });
    svg.append(group);
  });
  message.textContent = `${nodes.length} 个节点 · ${edgeCount} 条依赖 · ${groups.length} 层；箭头表示前置依赖，同层节点无相互依赖。`;
  viewport.append(svg); root.append(viewport, detail, raw);
  return root;
}
renderDag.sequence = 0;
