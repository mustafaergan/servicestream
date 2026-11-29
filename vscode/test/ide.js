'use strict';
// Runs inside a real VS Code (see test/ide.cmd): starts the sample application through the Java debugger and checks
// that the agent was attached by this extension and reports to it. Writes the outcome to the file named by SS_RESULT.

const vscode = require('vscode');
const fs = require('fs');
const http = require('http');

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

function get(url) {
    return new Promise((resolve, reject) => {
        const request = http.get(url, response => {
            response.resume();
            response.on('end', () => resolve(response.statusCode));
        });
        request.on('error', reject);
        request.setTimeout(3000, () => request.destroy(new Error('timeout')));
    });
}

async function waitFor(what, check, timeout) {
    const until = Date.now() + timeout;
    while (Date.now() < until) {
        try {
            if (await check()) return;
        } catch (e) {
            // not yet
        }
        await sleep(500);
    }
    throw new Error('timed out waiting for ' + what);
}

exports.run = async function () {
    const steps = [];
    const report = error => {
        fs.writeFileSync(process.env.SS_RESULT, JSON.stringify({ ok: !error, error: error ? String(error.stack || error) : null, steps }, null, 2));
    };
    try {
        const extension = vscode.extensions.getExtension('optona.mydebug-service-stream');
        if (!extension) throw new Error('extension not found');
        const api = await extension.activate();
        steps.push('extension activated, capture port ' + api.server.port);

        const java = vscode.extensions.getExtension('redhat.java');
        const javaApi = await java.activate();
        if (javaApi.serverMode !== 'Standard') {
            await new Promise(resolve => javaApi.onDidServerModeChange(mode => { if (mode === 'Standard') resolve(); }));
        }
        await javaApi.serverReady();
        steps.push('Java language server ready');

        let launched = null;
        vscode.debug.onDidStartDebugSession(session => { launched = session.configuration; });
        const folder = vscode.workspace.workspaceFolders[0];
        await waitFor('the Java launch', async () => vscode.debug.startDebugging(folder,
            { type: 'java', name: 'App', request: 'launch', mainClass: 'com.demo.App', console: 'internalConsole' },
            { noDebug: true }), 240000);
        await waitFor('the debug session', () => launched !== null, 30000);
        steps.push('launched with vmArgs: ' + JSON.stringify(launched.vmArgs).replace(/\\\\/g, '\\'));
        if (!String(launched.vmArgs).includes('servicestream-agent.jar')) throw new Error('agent not in vmArgs');

        await waitFor('the sample application', async () => (await get('http://localhost:8085/orders/1')) === 200, 90000);
        await get('http://localhost:8085/call/jdk');
        await get('http://localhost:8085/missing');
        await waitFor('captured exchanges', () => api.store.snapshot('in').length >= 4 && api.store.snapshot('out').length >= 1, 15000);
        steps.push('captured ' + api.store.snapshot('in').length + ' incoming, ' + api.store.snapshot('out').length + ' outgoing');

        await vscode.commands.executeCommand('serviceStream.view.focus');
        await sleep(2500);
        steps.push('view opened');
        await vscode.debug.stopDebugging();
        await sleep(1500);
        report(null);
    } catch (e) {
        try {
            await vscode.debug.stopDebugging();
        } catch (ignored) {
            // nothing to stop
        }
        report(e);
        throw e;
    }
};
