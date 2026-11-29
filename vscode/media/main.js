// The Service Stream view: lists on the left, the request (editable), its response and the last send on the right.
(function () {
    'use strict';
    const vscode = acquireVsCodeApi();
    const $ = id => document.getElementById(id);

    const state = {
        dir: 'in',
        listening: true,
        rows: { in: [], out: [] },
        filter: '',
        selected: { in: new Set(), out: new Set() },
        anchor: { in: null, out: null },
        shown: { in: null, out: null },      // detail loaded into the request editor, per direction
        edits: { in: null, out: null },      // editor content kept while the other direction is shown
        sent: { in: null, out: null },
        pane: { in: 'request', out: 'request' },
        sending: false,
    };

    const EMPTY = {
        in: 'No incoming requests yet. Start the application with Run or Debug and call one of its services.',
        out: 'No outgoing calls yet. Start the application with Run or Debug; calls it makes to other services appear here.',
        stopped: 'Listening is stopped. Press the red button to list requests again.',
    };

    function time(t) {
        if (!t) return '';
        const d = new Date(t);
        const two = n => String(n).padStart(2, '0');
        return two(d.getHours()) + ':' + two(d.getMinutes()) + ':' + two(d.getSeconds());
    }

    function size(bytes) {
        if (bytes < 1024) return bytes + ' B';
        if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
        return (bytes / (1024 * 1024)).toFixed(1) + ' MB';
    }

    function path(row) {
        if (row.dir !== 'in') return row.url;
        const scheme = row.url.indexOf('://');
        const slash = scheme < 0 ? -1 : row.url.indexOf('/', scheme + 3);
        return slash < 0 ? row.url : row.url.substring(slash);
    }

    function statusText(row) {
        if (row.err) return 'ERR';
        if (!row.done) return '…';
        return row.status ? String(row.status) : '';
    }

    function visibleRows() {
        const needle = state.filter.trim().toLowerCase();
        const rows = state.rows[state.dir];
        if (!needle) return rows;
        return rows.filter(r => (r.method + ' ' + r.url + ' ' + statusText(r)).toLowerCase().includes(needle));
    }

    function cell(text, className) {
        const td = document.createElement('td');
        td.textContent = text;
        if (className) td.className = className;
        td.title = text;
        return td;
    }

    function renderRows() {
        const body = $('rows');
        const rows = visibleRows();
        const selected = state.selected[state.dir];
        body.textContent = '';
        for (const row of rows) {
            const tr = document.createElement('tr');
            tr.dataset.id = row.id;
            if (selected.has(row.id)) tr.className = 'selected';
            const bad = !!row.err || row.status >= 400;
            tr.append(cell(time(row.t)), cell(row.method), cell(statusText(row), row.done || row.err ? (bad ? 'bad' : 'ok') : ''),
                cell(path(row)), cell(row.done ? row.dur + ' ms' : ''), cell(row.done ? size(row.size) : ''), cell(row.via));
            body.append(tr);
        }
        $('empty').textContent = rows.length > 0 ? '' : (state.listening ? EMPTY[state.dir] : EMPTY.stopped);
        $('countIn').textContent = state.rows.in.length ? '(' + state.rows.in.length + ')' : '';
        $('countOut').textContent = state.rows.out.length ? '(' + state.rows.out.length + ')' : '';
        updateButtons();
    }

    function updateButtons() {
        const hasUrl = $('url').value.trim() !== '';
        $('send').disabled = state.sending || !hasUrl;
        $('sendButton').disabled = state.sending || !hasUrl;
        $('curl').disabled = !hasUrl;
        $('export').disabled = state.rows[state.dir].length === 0;
        $('listen').className = 'tool' + (state.listening ? '' : ' stopped');
        $('listen').title = state.listening ? 'Stop listening' : 'Start listening';
    }

    function showResponse(prefix, response, placeholder) {
        const line = $(prefix + 'Line');
        line.textContent = response ? response.line : (placeholder || '');
        line.className = 'status' + (response && response.failed ? ' bad' : '');
        $(prefix + 'Headers').value = response ? response.headers : '';
        $(prefix + 'Body').value = response ? response.body : '';
    }

    function showPane(name) {
        state.pane[state.dir] = name;
        for (const tab of $('detailTabs').children) tab.classList.toggle('active', tab.dataset.pane === name);
        for (const pane of ['request', 'response', 'sent']) $('pane-' + pane).classList.toggle('hidden', pane !== name);
    }

    function loadEditor(d) {
        $('method').value = d ? d.method : 'GET';
        $('url').value = d ? d.url : '';
        $('reqHeaders').value = d ? d.reqHeaders : '';
        $('reqBody').value = d ? d.reqBody : '';
        $('reqNote').textContent = d && d.reqNote ? '(' + d.reqNote + ')' : '';
    }

    function showDetail(d) {
        state.shown[state.dir] = d;
        loadEditor(d);
        showResponse('res', d ? d.response : null);
        updateButtons();
    }

    function saveEdits() {
        state.edits[state.dir] = { method: $('method').value, url: $('url').value, headers: $('reqHeaders').value, body: $('reqBody').value };
    }

    function switchDirection(dir) {
        if (dir === state.dir) return;
        saveEdits();
        state.dir = dir;
        for (const tab of $('dirTabs').children) tab.classList.toggle('active', tab.dataset.dir === dir);
        const d = state.shown[dir];
        const edits = state.edits[dir];
        loadEditor(d);
        if (edits) {
            $('method').value = edits.method;
            $('url').value = edits.url;
            $('reqHeaders').value = edits.headers;
            $('reqBody').value = edits.body;
        }
        showResponse('res', d ? d.response : null);
        showResponse('sent', state.sent[dir], 'Select a request and press ▶ to send it again. The response appears here.');
        showPane(state.pane[dir]);
        renderRows();
    }

    function select(id, event) {
        const dir = state.dir;
        const selected = state.selected[dir];
        const ids = visibleRows().map(r => r.id);
        if (event && event.shiftKey && state.anchor[dir] && ids.includes(state.anchor[dir])) {
            const a = ids.indexOf(state.anchor[dir]);
            const b = ids.indexOf(id);
            selected.clear();
            for (let i = Math.min(a, b); i <= Math.max(a, b); i++) selected.add(ids[i]);
        } else if (event && (event.ctrlKey || event.metaKey)) {
            if (selected.has(id)) selected.delete(id); else selected.add(id);
            state.anchor[dir] = id;
        } else {
            selected.clear();
            selected.add(id);
            state.anchor[dir] = id;
        }
        renderRows();
        const shown = state.shown[dir];
        if (selected.has(id) && (!shown || shown.id !== id)) vscode.postMessage({ type: 'select', dir, id });
    }

    function send() {
        if (state.sending || $('url').value.trim() === '') return;
        const shown = state.shown[state.dir];
        vscode.postMessage({
            type: 'send', dir: state.dir, id: shown ? shown.id : null,
            method: $('method').value, url: $('url').value, headers: $('reqHeaders').value, body: $('reqBody').value,
            bodyEdited: !shown || $('reqBody').value !== shown.reqBody,
        });
    }

    function upsert(row) {
        const rows = state.rows[row.dir];
        const at = rows.findIndex(r => r.id === row.id);
        if (at >= 0) rows[at] = row; else { rows.unshift(row); if (rows.length > 1000) rows.pop(); }
        if (row.dir === state.dir) renderRows(); else updateCounts();
        // A pending exchange that completed: refresh the response, leave the (possibly edited) request alone.
        const shown = state.shown[row.dir];
        if (at >= 0 && shown && shown.id === row.id) vscode.postMessage({ type: 'select', dir: row.dir, id: row.id, refresh: true });
    }

    function updateCounts() {
        $('countIn').textContent = state.rows.in.length ? '(' + state.rows.in.length + ')' : '';
        $('countOut').textContent = state.rows.out.length ? '(' + state.rows.out.length + ')' : '';
    }

    function setRows(dir, rows) {
        state.rows[dir] = rows;
        const ids = new Set(rows.map(r => r.id));
        for (const id of Array.from(state.selected[dir])) if (!ids.has(id)) state.selected[dir].delete(id);
        if (state.shown[dir] && !ids.has(state.shown[dir].id)) {
            state.shown[dir] = null;
            state.edits[dir] = null;
            if (dir === state.dir) showDetail(null);
        }
        if (dir === state.dir) renderRows(); else updateCounts();
    }

    window.addEventListener('message', event => {
        const m = event.data;
        switch (m.type) {
            case 'state':
                state.listening = m.listening;
                setRows('in', m.in);
                setRows('out', m.out);
                renderRows();
                break;
            case 'rows':
                setRows(m.dir, m.rows);
                break;
            case 'upsert':
                upsert(m.row);
                break;
            case 'listening':
                state.listening = m.listening;
                renderRows();
                break;
            case 'detail': {
                const d = m.detail;
                const shown = state.shown[d.dir];
                if (shown && shown.id === d.id) {       // completion of the shown exchange: only the response changes
                    shown.response = d.response;
                    if (d.dir === state.dir) showResponse('res', d.response);
                } else {
                    state.shown[d.dir] = d;
                    state.edits[d.dir] = null;
                    if (d.dir === state.dir) showDetail(d);
                }
                break;
            }
            case 'sending':
                state.sending = true;
                state.sent[m.dir] = { line: m.line, failed: false, headers: '', body: '' };
                if (m.dir === state.dir) { showResponse('sent', state.sent[m.dir]); showPane('sent'); }
                else state.pane[m.dir] = 'sent';
                updateButtons();
                break;
            case 'sent':
                state.sending = false;
                state.sent[m.dir] = m.response;
                if (m.dir === state.dir) showResponse('sent', m.response);
                updateButtons();
                break;
        }
    });

    $('dirTabs').addEventListener('click', e => {
        const tab = e.target.closest('.tab');
        if (tab) switchDirection(tab.dataset.dir);
    });
    $('detailTabs').addEventListener('click', e => {
        const tab = e.target.closest('.tab');
        if (tab) showPane(tab.dataset.pane);
    });
    $('rows').addEventListener('click', e => {
        const tr = e.target.closest('tr');
        if (tr) select(tr.dataset.id, e);
    });
    $('rows').addEventListener('dblclick', e => {
        if (e.target.closest('tr')) send();
    });
    $('rows').addEventListener('mousedown', e => { if (e.shiftKey) e.preventDefault(); }); // no text selection on shift-click
    $('filter').addEventListener('input', () => { state.filter = $('filter').value; renderRows(); });
    $('listen').addEventListener('click', () => vscode.postMessage({ type: 'toggleListening' }));
    $('send').addEventListener('click', send);
    $('sendButton').addEventListener('click', send);
    $('curl').addEventListener('click', () => vscode.postMessage({
        type: 'copyCurl', method: $('method').value.trim().toUpperCase() || 'GET', url: $('url').value,
        headers: $('reqHeaders').value, body: $('reqBody').value,
    }));
    $('clear').addEventListener('click', () => vscode.postMessage({ type: 'clear', dir: state.dir }));
    $('export').addEventListener('click', () => vscode.postMessage({
        type: 'export', dir: state.dir, ids: Array.from(state.selected[state.dir]),
    }));
    $('import').addEventListener('click', () => vscode.postMessage({ type: 'import' }));
    $('url').addEventListener('input', updateButtons);

    showResponse('sent', null, 'Select a request and press ▶ to send it again. The response appears here.');
    renderRows();
    vscode.postMessage({ type: 'ready' });
}());
