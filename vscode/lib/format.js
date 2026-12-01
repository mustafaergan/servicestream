'use strict';
const zlib = require('zlib');
// Display helpers shared by the extension host: decoding, pretty printing, header text, cURL.

function header(headers, name) {
    for (const h of headers || []) {
        if (h.length === 2 && String(h[0]).toLowerCase() === name.toLowerCase()) return h[1];
    }
    return null;
}

/** Node encoding name for a Content-Type; UTF-8 when unknown. */
function charset(contentType) {
    const match = /charset=("?)([^";]+)\1/i.exec(contentType || '');
    const name = match ? match[2].trim().toLowerCase() : 'utf-8';
    if (name === 'iso-8859-1' || name === 'latin1' || name === 'windows-1252') return 'latin1';
    if (name === 'utf-16le' || name === 'utf-16') return 'utf16le';
    if (name === 'us-ascii') return 'ascii';
    return 'utf8';
}

/**
 * The body as the application meant it: gzip and zlib (deflate) streams are decompressed, anything else is returned
 * as it is. A stream cut off at the capture limit gives the part that could be read.
 */
function decoded(body) {
    if (!body || body.length < 3) return body;
    const gzip = body[0] === 0x1f && body[1] === 0x8b;
    const deflate = (body[0] & 0x0f) === 8 && ((body[0] << 8) | body[1]) % 31 === 0;
    if (!gzip && !deflate) return body;
    try {
        const options = { finishFlush: zlib.constants.Z_SYNC_FLUSH };
        const out = gzip ? zlib.gunzipSync(body, options) : zlib.inflateSync(body, options);
        return out.length > 0 ? out : body;
    } catch (e) {
        return body; // not really compressed
    }
}

function isBinary(body, contentType) {
    const type = (contentType || '').toLowerCase();
    if (type.startsWith('text/') || type.includes('json') || type.includes('xml') || type.includes('x-www-form-urlencoded')) {
        return false;
    }
    const limit = Math.min(body.length, 2048);
    for (let i = 0; i < limit; i++) {
        const b = body[i];
        if (b === 0 || (b > 0 && b < 9)) return true;
    }
    return false;
}

function indentXml(xml) {
    if (xml.includes('<![CDATA[') || xml.includes('<!--')) return xml; // keep what a simple tokenizer could damage
    const tokens = xml.replace(/>\s+</g, '><').split(/(<[^>]+>)/).filter(s => s !== '');
    const out = [];
    let depth = 0;
    const pad = () => '  '.repeat(depth);
    for (let i = 0; i < tokens.length; i++) {
        const t = tokens[i];
        if (t.startsWith('<?') || t.startsWith('<!')) {
            out.push(pad() + t);
        } else if (t.startsWith('</')) {
            depth = Math.max(0, depth - 1);
            out.push(pad() + t);
        } else if (t.startsWith('<') && t.endsWith('/>')) {
            out.push(pad() + t);
        } else if (t.startsWith('<')) {
            const next = tokens[i + 1];
            const after = tokens[i + 2];
            if (next !== undefined && !next.startsWith('<') && after !== undefined && after.startsWith('</')) {
                out.push(pad() + t + next + after);
                i += 2;
            } else if (next !== undefined && next.startsWith('</')) {
                out.push(pad() + t + next);
                i += 1;
            } else {
                out.push(pad() + t);
                depth++;
            }
        } else if (t.trim() !== '') {
            out.push(pad() + t.trim());
        }
    }
    return out.join('\n');
}

/** Text of a body for display; JSON and XML (SOAP) are indented when pretty. */
function text(body, contentType, pretty) {
    if (!body || body.length === 0) return '';
    body = decoded(body); // compressed responses are shown as text, not as the bytes on the wire
    if (isBinary(body, contentType)) return '(binary content, ' + body.length + ' bytes)';
    const value = body.toString(charset(contentType));
    if (!pretty) return value;
    const trimmed = value.trim();
    const type = (contentType || '').toLowerCase();
    try {
        if (type.includes('json') || trimmed.startsWith('{') || trimmed.startsWith('[')) {
            const json = JSON.parse(trimmed);
            if (json !== null && typeof json === 'object') return JSON.stringify(json, null, 2);
        } else if (type.includes('xml') || trimmed.startsWith('<?xml') || trimmed.startsWith('<soap')
            || trimmed.startsWith('<S:') || trimmed.startsWith('<env:')) {
            return indentXml(trimmed);
        }
    } catch (e) {
        // Not well-formed: show it as it is.
    }
    return value;
}

function headersText(headers) {
    return (headers || []).filter(h => h.length === 2).map(h => h[0] + ': ' + h[1]).join('\n');
}

/** Parses "Name: value" lines; blank lines and lines without a colon are ignored. */
function parseHeaders(value) {
    const headers = [];
    for (const line of String(value || '').split(/\r?\n/)) {
        const colon = line.indexOf(':', 1);
        if (colon < 1) continue;
        const name = line.substring(0, colon).trim();
        if (name) headers.push([name, line.substring(colon + 1).trim()]);
    }
    return headers;
}

function size(bytes) {
    if (bytes < 1024) return bytes + ' B';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
    return (bytes / (1024 * 1024)).toFixed(1) + ' MB';
}

function shellQuote(value) {
    return "'" + String(value).replace(/'/g, "'\\''") + "'";
}

/** A cURL command for the request, quoted for a POSIX shell. */
function curl(method, url, headers, body) {
    let out = 'curl -X ' + method + ' ' + shellQuote(url);
    for (const h of headers) {
        const name = h[0].toLowerCase();
        if (name === 'content-length' || name === 'host' || name === 'connection') continue;
        out += ' \\\n  -H ' + shellQuote(h[0] + ': ' + h[1]);
    }
    if (body) out += ' \\\n  --data-raw ' + shellQuote(body);
    return out;
}

module.exports = { header, charset, decoded, isBinary, indentXml, text, headersText, parseHeaders, size, curl };
