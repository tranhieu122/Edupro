const root = document.querySelector('[data-agent9]');
if (root) {
    const base = (root.dataset.base || '/').replace(/\/+$/, '');
    const find = selector => root.querySelector(selector);
    const error = message => { find('[data-error]').textContent = message; find('[data-error]').hidden = !message; };
    async function api(path, method = 'GET', body) {
        const headers = { Accept: 'application/json' };
        if (method !== 'GET') {
            headers['Content-Type'] = 'application/json';
            const token = document.querySelector('meta[name="csrf-token"]')?.content;
            const name = document.querySelector('meta[name="csrf-header"]')?.content;
            if (token && name) headers[name] = token;
        }
        const response = await fetch(base + path, {method, headers, credentials: 'same-origin', cache: 'no-store', body: body === undefined ? undefined : JSON.stringify(body)});
        const isJson = (response.headers.get('content-type') || '').includes('json');
        const data = isJson ? await response.json() : null;
        if (!response.ok || !isJson) throw new Error(data?.detail || `Không tải được dữ liệu (${response.status}). Vui lòng kiểm tra quyền và cấu hình Phase 09.`);
        return data;
    }
    const node = (tag, text) => { const el = document.createElement(tag); el.textContent = text; return el; };
    async function trace(id) {
        const rows = await api(`/api/admin/collaboration/workflows/${encodeURIComponent(id)}/trace`);
        find('[data-trace]').textContent = JSON.stringify(rows, null, 2);
        const plan = rows.find(row => row.event_type === 'PLAN');
        let nodes = [];
        if (plan?.payload_json) {
            try {
                const parsed = JSON.parse(plan.payload_json);
                if (Array.isArray(parsed?.nodes)) nodes = parsed.nodes;
            } catch {
                nodes = [];
            }
        }
        const states = new Map(rows.filter(row => row.event_type === 'TASK_RESULT').map(row => [row.task_id, row.state]));
        const ns = 'http://www.w3.org/2000/svg';
        const svg = document.createElementNS(ns, 'svg'); svg.setAttribute('viewBox', `0 0 620 ${Math.max(100, nodes.length * 90)}`); svg.setAttribute('role', 'img'); svg.setAttribute('aria-label', 'Quan hệ phụ thuộc giữa các nhiệm vụ');
        nodes.forEach((task, index) => {
            for (const dependency of task.dependencies) {
                const prior = nodes.findIndex(other => other.id === dependency);
                if (prior < 0) continue;
                const path = document.createElementNS(ns, 'path'); path.setAttribute('d', `M 30 ${prior * 90 + 50} L 15 ${prior * 90 + 50} L 15 ${index * 90 + 25} L 30 ${index * 90 + 25}`); path.setAttribute('fill', 'none'); path.setAttribute('stroke', '#7c83af'); svg.append(path);
            }
            const rect = document.createElementNS(ns, 'rect'); rect.setAttribute('x', '30'); rect.setAttribute('y', String(index * 90 + 5)); rect.setAttribute('width', '560'); rect.setAttribute('height', '65'); rect.setAttribute('rx', '10'); rect.setAttribute('fill', states.get(task.id) === 'FAILED' ? '#ffe2e5' : '#eaf0ff'); svg.append(rect);
            const text = document.createElementNS(ns, 'text'); text.setAttribute('x', '45'); text.setAttribute('y', String(index * 90 + 43)); text.textContent = `${task.id} · ${task.agentId} · ${states.get(task.id) || 'WAITING'}`; svg.append(text);
        });
        find('[data-graph]').replaceChildren(svg);
    }
    async function refresh() {
        error('');
        const data = await api('/api/admin/collaboration/overview');
        find('[data-status]').textContent = `${data.enabled ? 'Phase 09 đang bật' : 'Phase 09 đang tắt'} · ${data.active} workflow hoạt động · ${data.queued} đang chờ`;
        find('[data-metrics]').textContent = JSON.stringify({resources: data.resources, metrics: data.metrics}, null, 2);
        find('[data-agents]').replaceChildren(...data.registry.map(entry => {
            const card = node('article', ''); card.append(node('h3', entry.descriptor.name), node('p', `v${entry.descriptor.version} · ${entry.descriptor.needsModel ? 'Model local dùng chung' : 'Deterministic'}`));
            const button = node('button', entry.enabled ? 'Tạm tắt' : 'Bật'); button.type = 'button'; button.addEventListener('click', async () => { try { await api(`/api/admin/collaboration/agents/${encodeURIComponent(entry.descriptor.id)}`, 'POST', {enabled: !entry.enabled}); await refresh(); } catch (e) { error(e.message); } }); card.append(button); return card;
        }));
        find('[data-workflows]').replaceChildren(...data.workflows.map(workflow => {
            const tr = node('tr', ''); [workflow.workflow_id, workflow.profile, workflow.state, new Date(workflow.updated_at).toLocaleString('vi-VN')].forEach(value => tr.append(node('td', value)));
            const td = node('td', ''); const button = node('button', 'Xem đồ thị'); button.type = 'button'; button.addEventListener('click', () => trace(workflow.workflow_id).catch(e => error(e.message))); td.append(button); tr.append(td); return tr;
        }));
    }
    find('[data-refresh]').addEventListener('click', () => refresh().catch(e => error(e.message)));
    find('[data-canary]').addEventListener('submit', async event => {
        event.preventDefault(); const button = event.target.querySelector('button'); button.disabled = true;
        try { const form = new FormData(event.target); await api('/api/assistant/collaboration/workflows', 'POST', {question: form.get('question'), profile: form.get('profile'), requestKey: crypto.randomUUID()}); await refresh(); } catch (e) { error(e.message); } finally { button.disabled = false; }
    });
    refresh().catch(e => error(e.message));
}
