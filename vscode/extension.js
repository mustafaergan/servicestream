'use strict';
// MyDebug Service Stream for VS Code: attaches the capture agent to Java launches, lists the incoming and outgoing
// web service calls in a panel view and sends them again.

const vscode = require('vscode');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { CaptureServer } = require('./lib/server');
const { Store, IN, OUT } = require('./lib/store');
const { send } = require('./lib/sender');
const fmt = require('./lib/format');

const VIEW_ID = 'serviceStream.view';

function settings() {
    return vscode.workspace.getConfiguration('serviceStream');
}

/** What the list shows for an exchange; bodies stay in the extension host until a row is selected. */
function summary(e) {
    return {
        id: e.id, dir: e.dir, t: e.t || 0, done: !!e.done, dur: e.dur || 0, method: e.method || '', url: e.url || '',
        status: e.status || 0, err: e.err || null, size: e.resSize || 0,
        via: e.dir === IN ? (e.remote || '') : (e.client || ''),
    };
}

function decode(base64) {
    if (!base64) return Buffer.alloc(0);
    try {
        return Buffer.from(base64, 'base64');
    } catch (e) {
        return Buffer.alloc(0);
    }
}

function responseView(status, error, millis, headers, body, sizeBytes, note, pending) {
    const failed = !!error || status >= 400;
    let line;
    if (pending) line = 'Waiting for the response…';
    else if (error) line = error + '  ·  ' + millis + ' ms';
    else line = 'HTTP ' + status + '  ·  ' + millis + ' ms  ·  ' + fmt.size(sizeBytes);
    let content = fmt.text(body, fmt.header(headers, 'Content-Type'), true);
    if (!content && note) content = '(' + note + ')';
    else if (note) content += '\n\n(' + note + ')';
    return { line, failed, headers: fmt.headersText(headers), body: content };
}

function detail(e) {
    const requestBody = decode(e.reqB);
    const bodyText = requestBody.length === 0 && e.reqNote
        ? ''
        : fmt.text(requestBody, fmt.header(e.reqH, 'Content-Type'), true);
    return {
        id: e.id, dir: e.dir, method: e.method || 'GET', url: e.url || '',
        reqHeaders: fmt.headersText(e.reqH), reqBody: bodyText, reqNote: e.reqNote || null,
        response: responseView(e.status || 0, e.err, e.dur || 0, e.resH || [], decode(e.resB), e.resSize || 0,
            e.resNote || null, !e.done),
    };
}

/** An edited body is typed as plain text; it is compressed again when the request still says it is gzip. */
function encoded(body, contentEncoding) {
    const gzip = contentEncoding && contentEncoding.toLowerCase().includes('gzip');
    return gzip && body.length > 0 ? require('zlib').gzipSync(body) : body;
}

class ServiceStreamView {
    constructor(context, store) {
        this.context = context;
        this.store = store;
        this.view = null;
        store.onChange((direction, exchange) => {
            if (exchange) this.post({ type: 'upsert', row: summary(exchange) });
            else this.post({ type: 'rows', dir: direction, rows: store.snapshot(direction).map(summary) });
        });
    }

    post(message) {
        if (!this.view) return;
        try {
            // Rejects (or throws) when the view was closed in the meantime; the message is not needed then.
            Promise.resolve(this.view.webview.postMessage(message)).catch(() => {});
        } catch (e) {
            // disposed view: nothing to update
        }
    }

    postState() {
        this.post({
            type: 'state', listening: this.store.listening,
            [IN]: this.store.snapshot(IN).map(summary), [OUT]: this.store.snapshot(OUT).map(summary),
        });
    }

    resolveWebviewView(view) {
        this.view = view;
        const media = vscode.Uri.joinPath(this.context.extensionUri, 'media');
        view.webview.options = { enableScripts: true, localResourceRoots: [media] };
        const nonce = crypto.randomBytes(16).toString('hex');
        const script = view.webview.asWebviewUri(vscode.Uri.joinPath(media, 'main.js'));
        const style = view.webview.asWebviewUri(vscode.Uri.joinPath(media, 'main.css'));
        view.webview.html = fs.readFileSync(path.join(this.context.extensionPath, 'media', 'main.html'), 'utf8')
            .replace(/\{\{nonce\}\}/g, nonce)
            .replace(/\{\{csp\}\}/g, view.webview.cspSource)
            .replace('{{script}}', String(script))
            .replace('{{style}}', String(style));
        view.webview.onDidReceiveMessage(message => this.receive(message).catch(e => {
            // Never leave a rejected promise behind; a failed send must also release the Send button.
            if (message && message.type === 'send') {
                this.post({ type: 'sent', dir: message.dir,
                    response: { line: String((e && e.message) || e), failed: true, headers: '', body: '' } });
            }
            vscode.window.showErrorMessage('Service Stream: ' + ((e && e.message) || e));
        }));
        view.onDidDispose(() => { this.view = null; });
    }

    async receive(message) {
        switch (message.type) {
            case 'ready':
                this.postState();
                break;
            case 'select': {
                const exchange = this.store.get(message.dir, message.id);
                if (exchange) this.post({ type: 'detail', detail: detail(exchange) });
                break;
            }
            case 'toggleListening':
                this.store.listening = !this.store.listening;
                await this.context.globalState.update('listening', this.store.listening);
                this.post({ type: 'listening', listening: this.store.listening });
                break;
            case 'clear':
                this.store.clear(message.dir);
                break;
            case 'copyCurl':
                await vscode.env.clipboard.writeText(fmt.curl(message.method, message.url.trim(),
                    fmt.parseHeaders(message.headers), message.body));
                vscode.window.setStatusBarMessage('Service Stream: cURL command copied', 3000);
                break;
            case 'send':
                await this.send(message);
                break;
            case 'export':
                await this.exportRows(message.dir, message.ids);
                break;
            case 'import':
                await this.importRows();
                break;
        }
    }

    async send(message) {
        const method = (message.method || 'GET').trim().toUpperCase();
        const url = (message.url || '').trim();
        if (!url) return;
        const headers = fmt.parseHeaders(message.headers);
        if (message.dir === OUT && settings().get('confirmOutgoing', true) && !['GET', 'HEAD', 'OPTIONS'].includes(method)) {
            const answer = await vscode.window.showWarningMessage('Send outgoing call again?',
                { modal: true, detail: 'This sends a real ' + method + ' request to\n' + url + '\n\nThe other system will process it again.' },
                'Send');
            if (answer !== 'Send') return;
        }
        // An untouched body goes out byte for byte as captured; an edited one as the text in the editor.
        const original = message.id ? this.store.get(message.dir, message.id) : null;
        const body = original && !message.bodyEdited
            ? decode(original.reqB)
            : encoded(Buffer.from(message.body || '', fmt.charset(fmt.header(headers, 'Content-Type'))),
                fmt.header(headers, 'Content-Encoding'));
        this.post({ type: 'sending', dir: message.dir, line: 'Sending ' + method + ' ' + url + ' …' });
        const result = await send(method, url, headers, body);
        const view = responseView(result.status, result.error, result.millis, result.headers, result.body,
            result.body.length, null, false);
        if (result.skippedHeaders.length > 0) view.line += '  ·  not sent: ' + result.skippedHeaders.join(', ');
        this.post({ type: 'sent', dir: message.dir, response: view });
    }

    async exportRows(direction, ids) {
        let rows = this.store.snapshot(direction);
        if (ids && ids.length > 0) rows = rows.filter(e => ids.includes(e.id));
        if (rows.length === 0) return;
        const stamp = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').substring(0, 13);
        const folder = vscode.workspace.workspaceFolders && vscode.workspace.workspaceFolders[0];
        const name = 'service-stream-' + stamp + '.json';
        const target = await vscode.window.showSaveDialog({
            title: 'Export ' + rows.length + (rows.length === 1 ? ' Request' : ' Requests')
                + ' (headers and bodies are saved as captured, tokens included)',
            defaultUri: folder ? vscode.Uri.joinPath(folder.uri, name) : vscode.Uri.file(name),
            filters: { 'JSON files': ['json'] },
        });
        if (!target) return;
        try {
            await vscode.workspace.fs.writeFile(target, Buffer.from(Store.exportText(rows), 'utf8'));
        } catch (e) {
            vscode.window.showErrorMessage('Service Stream: could not write ' + target.fsPath + ': ' + e.message);
        }
    }

    async importRows() {
        const picked = await vscode.window.showOpenDialog({
            title: 'Import Requests', canSelectMany: false, filters: { 'JSON files': ['json'] },
        });
        if (!picked || picked.length === 0) return;
        try {
            const text = Buffer.from(await vscode.workspace.fs.readFile(picked[0])).toString('utf8');
            const count = this.store.importText(text);
            if (count === 0) vscode.window.showInformationMessage('Service Stream: the file contains no requests.');
        } catch (e) {
            vscode.window.showErrorMessage('Service Stream: could not read ' + picked[0].fsPath + ': ' + e.message);
        }
    }
}

/** Adds the capture agent to Java launch configurations (Run and Debug). */
class AgentInjector {
    constructor(context, server, token) {
        this.context = context;
        this.server = server;
        this.token = token;
    }

    resolveDebugConfigurationWithSubstitutedVariables(folder, config) {
        if (!config || config.request !== 'launch' || !settings().get('capture', true)) return config;
        const jar = path.join(this.context.extensionPath, 'agent', 'servicestream-agent.jar');
        if (!this.server.port || !fs.existsSync(jar)) return config;
        const argument = '-javaagent:' + jar;
        if (Array.isArray(config.vmArgs)) {
            config.vmArgs = config.vmArgs.concat(argument);
        } else {
            const quoted = /\s/.test(argument) ? '"' + argument + '"' : argument;
            config.vmArgs = ((config.vmArgs || '') + ' ' + quoted).trim();
        }
        // The options travel in the environment: the launch command is typed into a shell, where '|' would not survive.
        const name = String(config.name || config.mainClass || 'java').replace(/[|+=]/g, ' ');
        const max = Math.max(1, settings().get('maxBodyKb', 512)) * 1024;
        config.env = Object.assign({}, config.env, {
            SERVICESTREAM_AGENT: 'port=' + this.server.port + '|token=' + this.token + '|name=' + name + '|max=' + max,
        });
        return config;
    }
}

async function activate(context) {
    const store = new Store();
    store.listening = context.globalState.get('listening', true);
    const token = crypto.randomBytes(16).toString('hex');
    const output = vscode.window.createOutputChannel('Service Stream');
    const server = new CaptureServer(store, token, line => output.appendLine(line));
    try {
        await server.start();
        output.appendLine('listening for the capture agent on 127.0.0.1:' + server.port);
    } catch (e) {
        output.appendLine('could not open the capture port: ' + e.message);
    }
    const view = new ServiceStreamView(context, store);
    context.subscriptions.push(
        output,
        { dispose: () => server.dispose() },
        vscode.window.registerWebviewViewProvider(VIEW_ID, view, { webviewOptions: { retainContextWhenHidden: true } }),
        vscode.debug.registerDebugConfigurationProvider('java', new AgentInjector(context, server, token)),
        vscode.commands.registerCommand('serviceStream.show', () => vscode.commands.executeCommand(VIEW_ID + '.focus')),
    );
    return { store, server, token }; // for tests
}

function deactivate() {}

module.exports = { activate, deactivate, AgentInjector, detail, summary };
