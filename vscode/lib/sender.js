'use strict';
// Sends a request from the editor, the way an API client would. Redirects are not followed.

const http = require('http');
const https = require('https');

/** Headers the HTTP client sets itself, or that would change how the response has to be decoded. */
const SKIPPED = new Set(['connection', 'content-length', 'expect', 'host', 'upgrade', 'transfer-encoding',
    'accept-encoding', 'keep-alive', 'http2-settings']);

function send(method, url, headers, body) {
    return new Promise(resolve => {
        const result = { status: 0, headers: [], body: Buffer.alloc(0), millis: 0, error: null, skippedHeaders: [] };
        const start = process.hrtime.bigint();
        const finish = () => {
            result.millis = Number((process.hrtime.bigint() - start) / 1000000n);
            resolve(result);
        };
        let target;
        try {
            target = new URL(url.trim());
        } catch (e) {
            result.error = 'Invalid URL: ' + url;
            return finish();
        }
        if (target.protocol !== 'http:' && target.protocol !== 'https:') {
            result.error = 'Unsupported protocol: ' + target.protocol;
            return finish();
        }
        const outgoing = {};
        for (const h of headers) {
            const name = h[0];
            if (name.startsWith(':') || SKIPPED.has(name.toLowerCase())) continue;
            try {
                http.validateHeaderName(name);
                http.validateHeaderValue(name, h[1]);
            } catch (e) {
                result.skippedHeaders.push(name);
                continue;
            }
            if (outgoing[name] === undefined) outgoing[name] = h[1];
            else outgoing[name] = [].concat(outgoing[name], h[1]);
        }
        const payload = body && body.length > 0 ? body : null;
        if (payload) outgoing['Content-Length'] = String(payload.length);
        let request;
        try {
            request = (target.protocol === 'https:' ? https : http).request(target, {
                method: method.trim().toUpperCase(), headers: outgoing, timeout: 120000,
            }, response => {
                result.status = response.statusCode || 0;
                for (let i = 0; i + 1 < response.rawHeaders.length; i += 2) {
                    result.headers.push([response.rawHeaders[i], response.rawHeaders[i + 1]]);
                }
                const chunks = [];
                response.on('data', chunk => chunks.push(chunk));
                response.on('end', () => {
                    result.body = Buffer.concat(chunks);
                    finish();
                });
                response.on('error', e => {
                    result.error = e.message;
                    finish();
                });
            });
        } catch (e) {
            result.error = e.message;
            return finish();
        }
        request.on('timeout', () => request.destroy(new Error('Timed out')));
        request.on('error', e => {
            if (result.error) return;
            result.error = (e.code ? e.code + ': ' : '') + e.message;
            finish();
        });
        request.end(payload || undefined);
    });
}

module.exports = { send };
