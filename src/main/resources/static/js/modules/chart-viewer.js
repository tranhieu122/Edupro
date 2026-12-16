const numberFormat = new Intl.NumberFormat('vi-VN');

const escapeCsv = (value) => {
    const text = String(value ?? '');
    return /[",\n]/.test(text) ? `"${text.replaceAll('"', '""')}"` : text;
};

export const buildChartCsv = (rows) => {
    if (!Array.isArray(rows) || !rows.length) return '';
    const columns = Object.keys(rows[0]);
    return '\ufeff' + [columns, ...rows.map((row) => columns.map((column) => row[column]))]
        .map((row) => row.map(escapeCsv).join(','))
        .join('\n');
};

const download = (content, filename, type) => {
    if (typeof content === 'string' && content.startsWith('data:')) {
        const link = document.createElement('a');
        link.href = content;
        link.download = filename;
        link.click();
        return;
    }
    const blob = content instanceof Blob ? content : new Blob([content], { type });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = filename;
    link.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
};

let viewer = null;

const ensureViewer = () => {
    if (viewer) return viewer;
    const dialog = document.createElement('dialog');
    dialog.className = 'chart-viewer-dialog';
    dialog.setAttribute('aria-labelledby', 'chart-viewer-title');
    dialog.innerHTML = `
        <div class="chart-viewer-shell">
            <header class="chart-viewer-header">
                <div><span class="chart-viewer-kicker">XEM BIỂU ĐỒ TƯƠNG TÁC</span><h2 id="chart-viewer-title"></h2></div>
                <div class="chart-viewer-header-actions">
                    <button type="button" class="chart-viewer-header-btn" data-chart-modal-png aria-label="Tải biểu đồ PNG">↓<span>PNG</span></button>
                    <button type="button" class="chart-viewer-header-btn" data-chart-modal-csv aria-label="Tải dữ liệu CSV">▤<span>CSV</span></button>
                    <button type="button" class="chart-viewer-close" data-chart-viewer-close aria-label="Đóng biểu đồ">×</button>
                </div>
            </header>
            <div class="chart-viewer-stats" data-chart-viewer-stats></div>
            <div class="chart-viewer-content" data-chart-viewer-content></div>
        </div>`;
    document.body.append(dialog);

    const disposeModalChart = () => {
        dialog._modalObserver?.disconnect();
        dialog._modalObserver = null;
        dialog._modalChart?.dispose();
        dialog._modalChart = null;
        dialog._modalActions = null;
    };

    const close = () => {
        if (dialog.open) dialog.close();
    };
    dialog.querySelector('[data-chart-viewer-close]').addEventListener('click', close);
    dialog.querySelector('[data-chart-modal-png]').addEventListener('click', () => {
        dialog._modalActions?.exportPng?.();
    });
    dialog.querySelector('[data-chart-modal-csv]').addEventListener('click', () => {
        dialog._modalActions?.exportCsv?.();
    });
    dialog.addEventListener('click', (event) => {
        if (event.target === dialog) close();
    });
    dialog.addEventListener('close', () => {
        disposeModalChart();
        dialog.querySelector('[data-chart-viewer-content]').replaceChildren();
        dialog._returnFocus?.focus();
        dialog._returnFocus = null;
    });
    viewer = { dialog, close, disposeModalChart };
    return viewer;
};

const formatStat = (value) => numberFormat.format(Math.max(0, Number(value) || 0));

export const attachChartViewer = ({ chart, host, title, getRows, getStats }) => {
    if (!chart || !host || host.dataset.chartViewerBound === 'true') return;
    const card = host.closest('.dashboard-echarts-card, .audit-chart-card, .dashboard-structure-card, .dashboard-insights, .audit-trend-panel, .audit-donut-panel') || host.parentElement;
    if (!card) return;
    host.dataset.chartViewerBound = 'true';
    const header = card.querySelector('.dashboard-echarts-card-head, .dashboard-insight-heading, .audit-panel-heading, .audit-chart-heading, .audit-chart-header');
    const toolbar = document.createElement('div');
    toolbar.className = 'chart-viewer-toolbar';
    toolbar.innerHTML = `
        <button type="button" data-chart-viewer-expand aria-label="Xem mở rộng">↗<span>Xem</span></button>
        <button type="button" data-chart-viewer-png aria-label="Tải biểu đồ PNG">↓<span>PNG</span></button>
        <button type="button" data-chart-viewer-csv aria-label="Tải dữ liệu CSV">▤<span>CSV</span></button>
        <button type="button" data-chart-viewer-copy aria-label="Sao chép biểu đồ">⧉<span>Sao chép</span></button>`;
    (header || card).append(toolbar);

    const writeStats = (target) => {
        const stats = typeof getStats === 'function' ? getStats() : [];
        target.hidden = stats.length === 0;
        target.replaceChildren(...stats.map((stat) => {
            const item = document.createElement('div');
            item.className = 'chart-viewer-stat';
            if (stat.tone) item.dataset.tone = String(stat.tone);
            const labelEl = document.createElement('span');
            labelEl.textContent = String(stat.label ?? '');
            labelEl.title = String(stat.label ?? '');
            const valueEl = document.createElement('strong');
            valueEl.textContent = String(stat.formatted ?? formatStat(stat.value));
            item.append(labelEl, valueEl);
            return item;
        }));
    };

    const exportRows = () => (typeof getRows === 'function' ? getRows() : []);
    const slug = () => (title || 'bieu-do').toLowerCase().replace(/[^a-z0-9]+/gi, '-').replace(/^-|-$/g, '') || 'bieu-do';

    const exportPng = () => {
        const dataUrl = chart.getDataURL({ type: 'png', pixelRatio: 2, backgroundColor: '#ffffff' });
        download(dataUrl, `${slug()}.png`, 'image/png');
    };

    const exportCsv = () => {
        const csv = buildChartCsv(exportRows());
        if (!csv) return;
        download(csv, `${slug()}.csv`, 'text/csv;charset=utf-8');
    };

    const statsHost = card.querySelector('[data-chart-viewer-stats]') || (() => {
        const stats = document.createElement('div');
        stats.className = 'chart-viewer-stats';
        if (host.parentElement === card) {
            card.insertBefore(stats, host);
        } else if (header && header.parentElement === card) {
            header.insertAdjacentElement('afterend', stats);
        } else {
            card.insertBefore(stats, card.firstChild);
        }
        return stats;
    })();
    host._chartViewerRefreshStats = () => writeStats(statsHost);

    const open = () => {
        const state = ensureViewer();
        const dialog = state.dialog;
        state.disposeModalChart();
        const content = dialog.querySelector('[data-chart-viewer-content]');
        const titleEl = dialog.querySelector('#chart-viewer-title');
        const stats = dialog.querySelector('[data-chart-viewer-stats]');
        const csvBtn = dialog.querySelector('[data-chart-modal-csv]');
        titleEl.textContent = title || 'Biểu đồ';
        stats.replaceChildren();
        writeStats(stats);
        if (csvBtn) csvBtn.hidden = exportRows().length === 0;
        dialog._modalActions = { exportPng, exportCsv };
        dialog._returnFocus = toolbar.querySelector('[data-chart-viewer-expand]');

        const liveHost = document.createElement('div');
        liveHost.className = 'chart-viewer-chart';
        content.replaceChildren(liveHost);

        if (!dialog.open && typeof dialog.showModal === 'function') dialog.showModal();

        const echarts = window.echarts;
        if (echarts && typeof chart.getOption === 'function') {
            requestAnimationFrame(() => {
                if (!dialog.open || !liveHost.isConnected) return;
                const liveChart = echarts.init(liveHost, null, { renderer: 'svg' });
                try {
                    liveChart.setOption(chart.getOption(), true);
                } catch (_) {
                    liveChart.dispose();
                    const clone = host.cloneNode(true);
                    clone.removeAttribute('data-chart-viewer-bound');
                    clone.classList.add('chart-viewer-chart');
                    content.replaceChildren(clone);
                    return;
                }
                dialog._modalChart = liveChart;
                if (typeof ResizeObserver === 'function') {
                    const observer = new ResizeObserver(() => liveChart.resize());
                    observer.observe(liveHost);
                    dialog._modalObserver = observer;
                }
                liveChart.resize();
            });
        } else {
            const clone = host.cloneNode(true);
            clone.removeAttribute('data-chart-viewer-bound');
            clone.classList.add('chart-viewer-chart');
            content.replaceChildren(clone);
            requestAnimationFrame(() => chart.resize());
        }

        dialog.querySelector('[data-chart-viewer-close]').focus();
    };

    toolbar.querySelector('[data-chart-viewer-expand]').addEventListener('click', open);
    toolbar.querySelector('[data-chart-viewer-png]').addEventListener('click', exportPng);
    toolbar.querySelector('[data-chart-viewer-csv]').addEventListener('click', exportCsv);
    toolbar.querySelector('[data-chart-viewer-copy]').addEventListener('click', async (event) => {
        const button = event.currentTarget;
        const label = button.querySelector('span');
        try {
            const dataUrl = chart.getDataURL({ type: 'png', pixelRatio: 2, backgroundColor: '#ffffff' });
            const response = await fetch(dataUrl);
            const blob = await response.blob();
            if (navigator.clipboard?.write && window.ClipboardItem) {
                await navigator.clipboard.write([new ClipboardItem({ [blob.type]: blob })]);
            } else {
                await navigator.clipboard.writeText(exportRows().map((row) => Object.values(row).join(' — ')).join('\n'));
            }
            button.classList.add('is-copied');
            if (label) label.textContent = 'Đã chép';
            window.setTimeout(() => {
                button.classList.remove('is-copied');
                if (label) label.textContent = 'Sao chép';
            }, 1400);
        } catch (_) {
            // Clipboard access is optional and can be denied by the browser.
        }
    });

    host._chartViewerRefreshStats();
};

export const formatChartNumber = (value) => numberFormat.format(Number(value) || 0);
