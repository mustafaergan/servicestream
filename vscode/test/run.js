'use strict';
// End-to-end check without the VS Code UI: activates the extension against a stub of the vscode module, starts
// the sample application the way the Java debugger would (vmArgs + env from the launch configuration), and checks
// what the capture agent reports. Needs: SAMPLE_CP (file with the sample's runtime class path) and JAVA (java.exe).

const Module = require('module');
const assert = require('assert');
const fs = require('fs');
const http = require('http');
const path = require('path');
const { spawn } = require('child_process');

const root = path.join(__dirname, '..');
const state = new Map();
const config = { capture: true, confirmOutgoing: true, maxBodyKb: 512 };
const stub = {
    workspace: { getConfiguration: () => ({ get: (key, fallback) => (key in config ? config[key] : fallback) }) },
    window: {
        createOutputChannel: () => ({ appendLine: line => console.log('  [output] ' + line), dispose() {} }),
        registerWebviewViewProvider: () => ({ dispose() {} }),
    },
    debug: { registerDebugConfigurationProvider: (type, provider) => { stub.provider = provider; return { dispose() {} }; } },
    commands: { registerCommand: () => ({ dispose() {} }), executeCommand: () => {} },
    Uri: { joinPath: () => ({}), file: p => ({ fsPath: p }) },
    env: { clipboard: { writeText: async () => {} } },
};
const load = Module._load;
Module._load = function (request, ...rest) {
    return request === 'vscode' ? stub : load.call(this, request, ...rest);
};

const extension = require('../extension');
const { send } = require('../lib/sender');
const { Store } = require('../lib/store');
const fmt = require('../lib/format');

function get(url, options, body) {
    return new Promise((resolve, reject) => {
        const request = http.request(url, options || {}, response => {
            response.resume();
            response.on('end', () => resolve(response.statusCode));
        });
        request.on('error', reject);
        request.end(body);
    });
}

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function waitFor(what, check, timeout) {
    const until = Date.now() + timeout;
    while (Date.now() < until) {
        try {
            if (await check()) return;
        } catch (e) {
            // not yet
        }
        await sleep(300);
    }
    throw new Error('timed out waiting for ' + what);
}

async function main() {
    const context = {
        extensionPath: root, extensionUri: {}, subscriptions: [],
        globalState: { get: (k, d) => (state.has(k) ? state.get(k) : d), update: async (k, v) => { state.set(k, v); } },
    };
    const { store, server } = await extension.activate(context);
    assert.ok(server.port > 0, 'capture port');

    // What the Java debugger would get for a launch.
    const launch = stub.provider.resolveDebugConfigurationWithSubstitutedVariables(null,
        { type: 'java', request: 'launch', name: 'App', mainClass: 'com.demo.App', vmArgs: '-Xmx256m' });
    assert.ok(launch.vmArgs.startsWith('-Xmx256m ') && launch.vmArgs.includes('-javaagent:'), 'vmArgs: ' + launch.vmArgs);
    assert.ok(/^port=\d+\|token=[0-9a-f]{32}\|name=App\|max=524288$/.test(launch.env.SERVICESTREAM_AGENT), 'env');
    const array = stub.provider.resolveDebugConfigurationWithSubstitutedVariables(null,
        { type: 'java', request: 'launch', name: 'x', vmArgs: ['-Xmx1g'] });
    assert.strictEqual(array.vmArgs.length, 2);
    const attach = stub.provider.resolveDebugConfigurationWithSubstitutedVariables(null, { type: 'java', request: 'attach' });
    assert.strictEqual(attach.vmArgs, undefined, 'attach is left alone');
    config.capture = false;
    assert.strictEqual(stub.provider.resolveDebugConfigurationWithSubstitutedVariables(null,
        { type: 'java', request: 'launch' }).vmArgs, undefined, 'capture off');
    config.capture = true;
    console.log('ok  launch configuration is patched');

    const agentArg = launch.vmArgs.substring(launch.vmArgs.indexOf('-javaagent:')).replace(/^"|"$/g, '');
    const classpath = fs.readFileSync(process.env.SAMPLE_CP, 'utf8').trim();
    const app = spawn(process.env.JAVA, [agentArg, '-cp', classpath, 'com.demo.App'],
        { env: Object.assign({}, process.env, launch.env), stdio: ['ignore', 'pipe', 'pipe'] });
    let log = '';
    app.stdout.on('data', d => { log += d; });
    app.stderr.on('data', d => { log += d; });
    try {
        await waitFor('the sample application', async () => (await get('http://localhost:8085/orders/1')) === 200, 60000);
        assert.ok(log.includes('[ServiceStream] agent ready (reporting to the IDE on port ' + server.port + ')'), 'agent line');
        await get('http://localhost:8085/orders', { method: 'POST', headers: { 'Content-Type': 'application/json' } },
            '{"customer":"Ada Lovelace","total":120.5}');
        await get('http://localhost:8085/call/jdk');
        await get('http://localhost:8085/missing');
        await waitFor('captured exchanges', () => store.snapshot('in').length >= 5 && store.snapshot('out').length >= 1
            && store.snapshot('in').every(e => e.done), 10000);

        const incoming = store.snapshot('in');
        const post = incoming.find(e => e.method === 'POST' && e.url.endsWith('/orders') && e.remote !== '127.0.0.1')
            || incoming.find(e => e.method === 'POST');
        assert.ok(post, 'incoming POST');
        const shown = extension.detail(post);
        assert.ok(shown.reqBody.includes('"customer"') && shown.reqBody.includes('\n'), 'pretty JSON body: ' + shown.reqBody);
        assert.ok(/^HTTP 201 {2}· {2}\d+ ms/.test(shown.response.line), shown.response.line);
        assert.ok(incoming.some(e => e.status === 404), 'incoming 404');
        const outgoing = store.snapshot('out')[0];
        assert.strictEqual(outgoing.client, 'java.net.http');
        assert.strictEqual(extension.summary(outgoing).via, 'java.net.http');
        console.log('ok  agent reported ' + incoming.length + ' incoming and ' + store.snapshot('out').length + ' outgoing');

        // Send the captured POST again, with an edited body.
        const edited = shown.reqBody.replace('120.5', '99');
        const result = await send(shown.method, shown.url, fmt.parseHeaders(shown.reqHeaders), Buffer.from(edited, 'utf8'));
        assert.strictEqual(result.status, 201, 'replay: ' + (result.error || result.status));
        assert.ok(result.body.toString('utf8').includes('99'), 'edited body arrived');
        const refused = await send('GET', 'http://localhost:1/nothing', [], null);
        assert.ok(refused.error && refused.error.includes('ECONNREFUSED'), 'refused: ' + refused.error);
        console.log('ok  request sent again (201), connection refusal reported');

        // Listening off drops new exchanges.
        const before = store.snapshot('in').length;
        store.listening = false;
        await get('http://localhost:8085/orders/2');
        await sleep(1500);
        assert.strictEqual(store.snapshot('in').length, before, 'stopped');
        store.listening = true;
        await get('http://localhost:8085/orders/3');
        await waitFor('listening again', () => store.snapshot('in').length === before + 1, 5000);
        console.log('ok  stop and start listening');

        // Export two rows, import them into a fresh store.
        const text = Store.exportText(store.snapshot('in').slice(0, 2));
        const other = new Store();
        other.listening = false;
        assert.strictEqual(other.importText(text), 2);
        assert.strictEqual(other.snapshot('in')[0].url, store.snapshot('in')[0].url, 'order kept');
        assert.throws(() => other.importText('{"format":"x"}'));
        console.log('ok  export and import');
    } finally {
        app.kill();
        server.dispose();
    }

    // Formatting.
    const xml = fmt.indentXml('<?xml version="1.0"?><a><b>1</b><c/><d><e>x</e></d></a>');
    assert.strictEqual(xml, '<?xml version="1.0"?>\n<a>\n  <b>1</b>\n  <c/>\n  <d>\n    <e>x</e>\n  </d>\n</a>');
    assert.deepStrictEqual(fmt.parseHeaders('A: 1\n\nbroken\nB:2'), [['A', '1'], ['B', '2']]);
    assert.ok(fmt.curl('POST', 'http://x/y', [['Host', 'x'], ['A', "it's"]], 'b').includes("-H 'A: it'\\''s'"));
    const zlib = require('zlib');
    const packed = zlib.gzipSync(Buffer.from('{"a":1,"b":[true]}'));
    assert.strictEqual(fmt.text(packed, 'application/json', true), '{\n  "a": 1,\n  "b": [\n    true\n  ]\n}');
    assert.ok(fmt.text(packed.subarray(0, packed.length - 6), 'text/plain', false).startsWith('{"a":1'), 'truncated gzip');
    assert.strictEqual(fmt.text(zlib.deflateSync(Buffer.from('<a><b>1</b></a>')), 'text/xml', true), '<a>\n  <b>1</b>\n</a>');
    assert.strictEqual(fmt.text(Buffer.from('plain'), 'text/plain', true), 'plain');
    console.log('ok  formatting');
    console.log('ALL PASSED');
}

main().then(() => process.exit(0), e => {
    console.error('FAILED: ' + (e.stack || e));
    process.exit(1);
});
