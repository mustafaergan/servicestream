'use strict';
// Loopback listener the capture agent reports to: one JSON object per line, the first one a hello with the token.

const net = require('net');

class CaptureServer {
    constructor(store, token, log) {
        this.store = store;
        this.token = token;
        this.log = log || (() => {});
        this.port = 0;
        this.server = null;
        this.sockets = new Set();
    }

    start() {
        return new Promise((resolve, reject) => {
            this.server = net.createServer(socket => this.accept(socket));
            this.server.on('error', reject);
            this.server.listen(0, '127.0.0.1', () => {
                this.port = this.server.address().port;
                resolve(this.port);
            });
        });
    }

    accept(socket) {
        this.sockets.add(socket);
        let buffer = '';
        let greeted = false;
        socket.setEncoding('utf8');
        socket.on('data', chunk => {
            buffer += chunk;
            let newline;
            while ((newline = buffer.indexOf('\n')) >= 0) {
                const line = buffer.substring(0, newline).trim();
                buffer = buffer.substring(newline + 1);
                if (!line) continue; // keep-alive
                let message;
                try {
                    message = JSON.parse(line);
                } catch (e) {
                    continue;
                }
                if (!greeted) {
                    if (!message || message.hello !== 1 || message.token !== this.token) {
                        socket.destroy();
                        return;
                    }
                    greeted = true;
                    this.log('agent connected: ' + (message.name || ''));
                } else {
                    this.store.upsert(message);
                }
            }
        });
        socket.on('error', () => {});
        socket.on('close', () => this.sockets.delete(socket));
    }

    dispose() {
        for (const socket of this.sockets) socket.destroy();
        if (this.server) this.server.close();
    }
}

module.exports = { CaptureServer };
