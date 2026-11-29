'use strict';
// The captured exchanges of this window, newest first. Kept in memory only.

const IN = 'in';
const OUT = 'out';
const MAX_PER_DIRECTION = 1000;
const FORMAT = 'servicestream'; // export files are interchangeable with the IntelliJ and Eclipse plugins

function isValid(exchange) {
    return !!exchange && typeof exchange.id === 'string' && (exchange.dir === IN || exchange.dir === OUT);
}

class Store {
    constructor() {
        this.lists = { [IN]: [], [OUT]: [] };
        this.listening = true;
        this.listeners = [];
        this.sequence = 0;
    }

    onChange(listener) {
        this.listeners.push(listener);
    }

    fire(direction, exchange) {
        for (const l of this.listeners) l(direction, exchange);
    }

    /**
     * Adds a new exchange, or replaces the one with the same id (a pending exchange that completed). While
     * listening is stopped new exchanges are dropped; rows already listed still get their completion.
     */
    upsert(exchange) {
        if (!isValid(exchange)) return false;
        const list = this.lists[exchange.dir];
        const at = list.findIndex(e => e.id === exchange.id);
        if (at >= 0) {
            list[at] = exchange;
        } else if (!this.listening) {
            return false;
        } else {
            list.unshift(exchange);
            if (list.length > MAX_PER_DIRECTION) list.pop();
        }
        this.fire(exchange.dir, exchange);
        return true;
    }

    get(direction, id) {
        return this.lists[direction].find(e => e.id === id) || null;
    }

    snapshot(direction) {
        return this.lists[direction].slice();
    }

    clear(direction) {
        this.lists[direction] = [];
        this.fire(direction, null);
    }

    /** The content of an export file for the given exchanges. */
    static exportText(exchanges) {
        return JSON.stringify({ format: FORMAT, version: 1, exported: new Date().toISOString(), exchanges }, null, 2);
    }

    /** Adds the exchanges of an export file, whether listening is on or not; returns how many were added. */
    importText(text) {
        let content;
        try {
            content = JSON.parse(text);
        } catch (e) {
            throw new Error('Not a Service Stream export file');
        }
        if (!content || content.format !== FORMAT || !Array.isArray(content.exchanges)) {
            throw new Error('Not a Service Stream export file');
        }
        const valid = content.exchanges.filter(e => e && (e.dir === IN || e.dir === OUT));
        for (let i = valid.length - 1; i >= 0; i--) { // the file is newest first, like the list
            const exchange = valid[i];
            exchange.id = 'imported-' + Date.now().toString(36) + '-' + (this.sequence++);
            exchange.done = true;
            const list = this.lists[exchange.dir];
            list.unshift(exchange);
            if (list.length > MAX_PER_DIRECTION) list.pop();
        }
        if (valid.length > 0) {
            this.fire(IN, null);
            this.fire(OUT, null);
        }
        return valid.length;
    }
}

module.exports = { Store, IN, OUT };
