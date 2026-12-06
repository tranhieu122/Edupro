import { disposeAuditChart, renderAuditChart } from './audit-chart.js?v=3.0';
import {disposeDashboardCharts, renderDashboardCharts} from './audit-dashboard-charts.js?v=3.0';

export function initAuditTable() {
    const form = document.querySelector('[data-audit-filters]');
    const results = document.querySelector('[data-audit-results]');
    const dashboard = document.querySelector('[data-audit-dashboard]');
    const status = document.querySelector('[data-audit-status]');
    const retry = document.querySelector('[data-audit-retry]');
    if (!form || !results || !dashboard || !status || !retry) return;

    let controller;
    let version = 0;
    let failed;
    const activeFilters = document.querySelector('[data-audit-active-filters]');
    const updated = document.querySelector('[data-audit-updated]');
    const drawer = document.querySelector('[data-audit-drawer]');
    let drawerTrigger;
    const liveToggle = document.querySelector('[data-audit-live]');
    const liveStatus = document.querySelector('[data-audit-live-status]');
    let liveTimer;
    let liveRequest;
    let liveBaseline = null;
    let liveFailures = 0;
    const unchanged = click => click.button === 0
        && !click.ctrlKey && !click.shiftKey && !click.metaKey && !click.altKey;

    async function load(url, { push = true, syncForm = false } = {}) {
        controller?.abort();
        liveRequest?.abort();
        controller = new AbortController();
        const ticket = ++version;
        const moveFocus = results.contains(document.activeElement) || document.activeElement === retry;
        const tableScroll = results.querySelector('.table-scroll')?.scrollLeft || 0;
        failed = null;
        retry.hidden = true;
        status.textContent = 'Đang tải nhật ký…';
        results.setAttribute('aria-busy', 'true');
        try {
            const response = await fetch(url, {
                signal: controller.signal, credentials: 'same-origin',
                headers: {Accept: 'text/html'}
            });
            if (!response.ok || response.redirected) {
                throw new Error(response.redirected || response.status === 401
                    ? 'Phiên đăng nhập đã hết hạn. Hãy đăng nhập lại.'
                    : 'Không tải được nhật ký. Dữ liệu đang xem vẫn được giữ.');
            }
            const page = new DOMParser().parseFromString(await response.text(), 'text/html');
            if (ticket !== version) return;
            const next = page.querySelector('[data-audit-results]');
            const nextDashboard = page.querySelector('[data-audit-dashboard]');
            const nextForm = page.querySelector('[data-audit-filters]');
            if (!next || !nextDashboard || !nextForm) throw new Error('Không tải được nhật ký. Dữ liệu đang xem vẫn được giữ.');
            const restoreFocus = moveFocus && (results.contains(document.activeElement) || document.activeElement === retry
                || document.activeElement === document.body);
            results.replaceChildren(...next.childNodes);
            disposeAuditChart();
            disposeDashboardCharts();
            dashboard.replaceChildren(...nextDashboard.childNodes);
            void renderAuditChart(dashboard.querySelector('[data-audit-chart]'));
            void renderDashboardCharts(dashboard);
            const scroller = results.querySelector('.table-scroll');
            if (scroller) scroller.scrollLeft = tableScroll;
            if (syncForm) {
                for (const [name, value] of new FormData(nextForm)) {
                    const field = form.elements.namedItem(name);
                    if (field) field.value = value;
                }
            }
            if (push && url.href !== location.href) history.pushState(null, '', url);
            status.textContent = results.querySelector('.record-count')?.textContent || 'Đã cập nhật nhật ký.';
            if (updated) updated.textContent = `Cập nhật lúc ${new Intl.DateTimeFormat('vi-VN', {timeZone: 'Asia/Ho_Chi_Minh', hour: '2-digit', minute: '2-digit'}).format(new Date())}`;
            liveBaseline = null;
            if (liveStatus) liveStatus.textContent = '';
            if (liveToggle?.checked) scheduleLive(30_000);
            renderActiveFilters();
            if (restoreFocus) results.querySelector('#audit-table-title')?.focus({preventScroll: true});
        } catch (error) {
            if (ticket !== version || error.name === 'AbortError') return;
            failed = {url, options: {push, syncForm}};
            status.textContent = error instanceof TypeError
                ? 'Mất kết nối. Dữ liệu đang xem vẫn được giữ.'
                : error.message;
            retry.hidden = false;
        } finally {
            if (ticket === version) results.removeAttribute('aria-busy');
        }
    }

    form.addEventListener('submit', event => {
        event.preventDefault();
        const url = new URL(form.getAttribute('action'), location.href);
        url.search = new URLSearchParams(new FormData(form)).toString();
        void load(url);
    });
    const field = name => form.elements.namedItem(name);
    function applyFilter(name, value, extra = {}) {
        const control = field(name);
        if (!control) return;
        control.value = value;
        if (name === 'action') field('group').value = '';
        if (name === 'group') field('action').value = '';
        for (const [key, item] of Object.entries(extra)) if (field(key)) field(key).value = item;
        form.requestSubmit();
    }
    function renderActiveFilters() {
        const exportLink = document.querySelector('[data-audit-export]');
        if (exportLink) {
            const exportUrl = new URL(form.action);
            exportUrl.pathname = `${exportUrl.pathname.replace(/\/$/, '')}/export.csv`;
            exportUrl.search = new URLSearchParams(new FormData(form)).toString();
            exportLink.href = exportUrl.href;
        }
        if (!activeFilters) return;
        activeFilters.replaceChildren();
        for (const name of ['action','group','actorId','actorRole','targetType','result','fromDate','toDate','weekday','hour']) {
            const control = field(name);
            if (!control?.value) continue;
            const label = control.labels?.[0]?.querySelector('span')?.textContent || name;
            const value = control.selectedOptions?.[0]?.textContent || control.value;
            const button = document.createElement('button');
            button.type = 'button';
            button.textContent = `${label}: ${value} ×`;
            button.setAttribute('aria-label', `Bỏ bộ lọc ${label}: ${value}`);
            button.addEventListener('click', () => {
                control.value = '';
                form.requestSubmit();
            });
            activeFilters.append(button);
        }
    }
    form.addEventListener('change', event => {
        if (event.target.matches('select,input[type=date]')) form.requestSubmit();
    });
    document.addEventListener('audit:filter', event => applyFilter(event.detail.name, event.detail.value,
        event.detail.hour != null ? {hour: event.detail.hour} : {}));
    document.querySelectorAll('[data-audit-range]').forEach(button => button.addEventListener('click', () => {
        const format = date => date.toISOString().slice(0, 10);
        const parts = new Intl.DateTimeFormat('en-US', {timeZone: 'Asia/Ho_Chi_Minh',
            year: 'numeric', month: '2-digit', day: '2-digit'}).formatToParts(new Date());
        const today = new Date(`${parts.find(part => part.type === 'year').value}-${parts.find(part => part.type === 'month').value}-${parts.find(part => part.type === 'day').value}T00:00:00Z`);
        const start = new Date(today);
        const range = button.dataset.auditRange;
        if (range === 'yesterday') { start.setUTCDate(start.getUTCDate() - 1); today.setUTCDate(today.getUTCDate() - 1); }
        else if (['7d','30d','90d'].includes(range)) start.setUTCDate(start.getUTCDate() - Number.parseInt(range, 10) + 1);
        else if (range === 'month') start.setUTCDate(1);
        else if (range === 'year') { start.setUTCMonth(0); start.setUTCDate(1); }
        field('fromDate').value = range === 'all' ? '' : format(start);
        field('toDate').value = range === 'all' ? '' : format(today);
        document.querySelectorAll('[data-audit-range]').forEach(item => item.classList.toggle('is-active', item === button));
        form.requestSubmit();
    }));
    document.querySelector('[data-audit-refresh]')?.addEventListener('click', () => void load(new URL(location.href), {push: false}));
    async function checkLive() {
        if (!liveToggle?.checked) return;
        if (document.visibilityState === 'hidden') { scheduleLive(30_000); return; }
        liveRequest?.abort();
        liveRequest = new AbortController();
        try {
            const url = new URL(form.action);
            url.pathname = `${url.pathname.replace(/\/$/, '')}/latest`;
            url.search = new URLSearchParams(new FormData(form)).toString();
            const response = await fetch(url, {credentials: 'same-origin', signal: liveRequest.signal,
                headers: {Accept: 'application/json'}});
            if (!response.ok || response.redirected) throw new Error('Kết nối kiểm tra gián đoạn');
            const latest = await response.json();
            if (liveBaseline !== null && latest.id !== liveBaseline && latest.id != null) {
                liveStatus.textContent = `Có sự kiện mới: ${latest.action}. Nhấn Làm mới để cập nhật.`;
            }
            if (liveBaseline === null) liveBaseline = latest.id;
            liveFailures = 0;
        } catch (error) {
            if (error.name !== 'AbortError') {
                liveFailures++;
                liveStatus.textContent = 'Kiểm tra bản ghi mới tạm gián đoạn.';
            }
        }
        scheduleLive(Math.min(120_000, 30_000 * 2 ** liveFailures));
    }
    function scheduleLive(delay) {
        clearTimeout(liveTimer);
        if (liveToggle?.checked) liveTimer = setTimeout(() => void checkLive(), delay);
    }
    liveToggle?.addEventListener('change', () => {
        clearTimeout(liveTimer);
        liveRequest?.abort();
        liveBaseline = null;
        liveFailures = 0;
        liveStatus.textContent = liveToggle.checked ? 'Đang kiểm tra bản ghi mới…' : 'Đã tắt tự động kiểm tra';
        if (liveToggle.checked) void checkLive();
    });
    dashboard.addEventListener('click', event => {
        const result = event.target.closest('[data-audit-apply-result]');
        const action = event.target.closest('[data-audit-apply-action]');
        if (result) applyFilter('result', result.dataset.auditApplyResult);
        if (action) applyFilter('action', action.dataset.auditApplyAction);
    });
    document.addEventListener('click', event => {
        const detail = event.target.closest('a[data-audit-detail]');
        if (detail && unchanged(event) && drawer?.showModal) {
            event.preventDefault();
            drawerTrigger = detail;
            const content = drawer.querySelector('[data-audit-drawer-content]');
            content.textContent = 'Đang tải chi tiết sự kiện…';
            drawer.showModal();
            drawer.querySelector('[data-audit-drawer-close]')?.focus();
            void fetch(detail.href, {credentials: 'same-origin', headers: {Accept: 'text/html'}})
                .then(async response => {
                    if (!response.ok || response.redirected) throw new Error('Không tải được chi tiết sự kiện.');
                    const page = new DOMParser().parseFromString(await response.text(), 'text/html');
                    const article = page.querySelector('.audit-detail-card');
                    if (!article) throw new Error('Không tải được chi tiết sự kiện.');
                    if (!drawer.open || drawerTrigger !== detail) return;
                    content.replaceChildren();
                    const copy = document.createElement('button');
                    copy.type = 'button';
                    copy.className = 'audit-drawer-copy';
                    copy.textContent = `Sao chép Event ID #${article.dataset.auditEventId}`;
                    copy.addEventListener('click', async () => {
                        await navigator.clipboard.writeText(article.dataset.auditEventId);
                        copy.textContent = 'Đã sao chép Event ID';
                    });
                    content.append(copy, article);
                }).catch(() => { if (drawer.open) content.textContent = 'Không tải được chi tiết. Mở lại liên kết để thử tiếp.'; });
            return;
        }
        const link = event.target.closest('a[data-audit-reset], [data-audit-results] .audit-pagination a');
        if (!link || !unchanged(event)) return;
        event.preventDefault();
        load(new URL(link.href), {syncForm: true});
    });
    retry.addEventListener('click', () => {
        if (!failed) return;
        form.querySelector('[type=submit]')?.focus({preventScroll: true});
        load(failed.url, failed.options);
    });
    drawer?.querySelector('[data-audit-drawer-close]')?.addEventListener('click', () => drawer.close());
    drawer?.addEventListener('click', event => { if (event.target === drawer) drawer.close(); });
    drawer?.addEventListener('close', () => drawerTrigger?.focus({preventScroll: true}));
    window.addEventListener('popstate', () => load(new URL(location.href), {push: false, syncForm: true}));
    window.addEventListener('pagehide', () => {
        version++;
        controller?.abort();
        disposeAuditChart();
        disposeDashboardCharts();
        clearTimeout(liveTimer);
        liveRequest?.abort();
        results.removeAttribute('aria-busy');
        status.textContent = '';
    });
    renderActiveFilters();
    void renderAuditChart(dashboard.querySelector('[data-audit-chart]'));
    void renderDashboardCharts(dashboard);
}
