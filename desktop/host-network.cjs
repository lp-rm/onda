'use strict';

const { randomUUID } = require('node:crypto');
const http = require('node:http');
const https = require('node:https');
const { Readable } = require('node:stream');
const { createBrotliDecompress, createGunzip, createInflate } = require('node:zlib');
const { livePlaylist, PlaylistFailure } = require('./feed.js');

const MIB = 1024 * 1024;
const NETWORK_IDLE = 18_000;
const MAX_URL_LENGTH = 16_384;
const MEDIA_PREFIX = '/media/';
const MANIFEST_MIME = 'application/vnd.apple.mpegurl';
const MANIFEST_LIMIT = 4 * MIB;
const MEDIA_RESOURCES_LIMIT = 8192;
const REDIRECTS = new Set([301, 302, 303, 307, 308]);
const NO_BODY = new Set([204, 205, 304]);
const NETWORK_MESSAGE = 'Could not reach the provider. Check your connection and provider settings.';
const BROWSER_AGENT = 'Onda Live Desktop/' + require('./package.json').version;

class NetworkFailure extends Error {}

function webAddress(value, base) {
    if (typeof value !== 'string' || value.length > MAX_URL_LENGTH || !value.trim()) {
        throw new NetworkFailure('Enter a valid HTTP or HTTPS address.');
    }
    let address;
    try {
        address = new URL(value, base);
    } catch {
        throw new NetworkFailure('Enter a valid HTTP or HTTPS address.');
    }
    if (!['http:', 'https:'].includes(address.protocol) || !address.hostname || address.username || address.password) {
        throw new NetworkFailure('Enter an HTTP or HTTPS address without embedded credentials.');
    }
    address.hash = '';
    return address;
}

function requestOnce(address, headers, method, signal, idle = NETWORK_IDLE) {
    return new Promise((resolve, reject) => {
        const transport = address.protocol === 'https:' ? https : http;
        const request = transport.request(address, { method, headers, signal }, (response) => {
            clearTimeout(timer);
            resolve(response);
        });
        const timer = setTimeout(() => request.destroy(new Error('Time limit')), idle);
        request.once('error', (error) => {
            clearTimeout(timer);
            reject(error);
        });
        request.setTimeout(idle, () => request.destroy(new Error('Idle limit')));
        request.end();
    });
}

async function requestWeb(address, headers, method, signal, idle) {
    let requestHeaders = headers;
    for (let hop = 0; hop <= 5; hop += 1) {
        const response = await requestOnce(address, requestHeaders, method, signal, idle);
        const redirect = REDIRECTS.has(response.statusCode) && response.headers.location;
        if (!redirect) return { response, address };
        response.destroy();
        if (hop === 5) break;
        const next = webAddress(redirect, address);
        if (address.origin !== next.origin) {
            requestHeaders = { ...requestHeaders };
            delete requestHeaders.Referer;
            delete requestHeaders.Origin;
        }
        address = next;
    }
    throw new NetworkFailure('The provider redirected too many times.');
}

function decodeResponse(response) {
    const encoding = String(response.headers['content-encoding'] || '').trim().toLowerCase();
    if (!encoding || encoding === 'identity') return response;
    const decoder = encoding === 'gzip' || encoding === 'x-gzip' ? createGunzip()
        : encoding === 'deflate' ? createInflate()
            : encoding === 'br' ? createBrotliDecompress() : null;
    if (!decoder) {
        response.destroy();
        throw new NetworkFailure('The provider returned an unsupported response encoding.');
    }
    response.once('error', (error) => decoder.destroy(error));
    decoder.once('close', () => { if (!response.complete) response.destroy(); });
    return response.pipe(decoder);
}

async function collect(stream, limit, message = 'The provider response is too large.') {
    const chunks = [];
    let total = 0;
    for await (const chunk of stream) {
        total += chunk.byteLength;
        if (total > limit) throw new NetworkFailure(message);
        chunks.push(chunk);
    }
    return Buffer.concat(chunks, total);
}

function requestAccept(value, binary) {
    if (typeof value === 'string' && value.length <= 120 && /^[a-z\d/.*,+;= _-]+$/i.test(value)) return value;
    return binary ? 'application/xml, text/xml, application/gzip, */*' : 'text/plain, application/vnd.apple.mpegurl, */*';
}

async function download(value, accept, binary, mode) {
    try {
        const source = webAddress(value);
        const filtered = mode === 'live' || mode === 'xtream';
        const playlist = filtered || mode === 'playlist';
        const schedule = mode === 'schedule';
        const catalog = accept === 'application/json' && !schedule;
        const timeout = playlist ? 300_000 : schedule ? 10_000 : catalog ? 90_000 : binary ? 60_000 : 30_000;
        const result = await requestWeb(source, {
            'Accept': requestAccept(accept, binary),
            'Accept-Encoding': 'gzip, deflate, br',
            'User-Agent': BROWSER_AGENT,
        }, 'GET', AbortSignal.timeout(timeout), playlist || catalog ? 90_000 : NETWORK_IDLE);
        const { response, address } = result;
        const status = response.statusCode;
        if (status < 200 || status >= 300) {
            response.destroy();
            return { status, url: address.href };
        }
        const stream = decodeResponse(response);
        if (filtered) {
            const text = await livePlaylist(stream, source, address, mode === 'xtream');
            return { status, url: address.href, text };
        }
        const limit = schedule ? 512 * 1024 : catalog ? 128 * MIB : playlist ? 64 * MIB : 32 * MIB;
        const body = await collect(stream, limit, playlist ? 'The playlist exceeds 64 MB. Choose Live TV only to import a larger playlist.' : undefined);
        if (binary) {
            return { status, url: address.href, bytes: Uint8Array.from(body).buffer };
        }
        const unicode = body[0] === 0xff && body[1] === 0xfe ? 'utf-16le'
            : body[0] === 0xfe && body[1] === 0xff ? 'utf-16be' : 'utf-8';
        return { status, url: address.href, text: new TextDecoder(unicode).decode(body) };
    } catch (error) {
        if (error instanceof PlaylistFailure) throw new NetworkFailure(error.message);
        if (error instanceof NetworkFailure) throw error;
        throw new NetworkFailure(NETWORK_MESSAGE);
    }
}

function channelHeaders(channel, address) {
    const supplied = channel.headers || {};
    const headers = {
        'Accept': '*/*',
        'Accept-Encoding': 'identity',
        'User-Agent': BROWSER_AGENT,
    };
    if (typeof supplied['User-Agent'] === 'string' &&
        /^[\x20-\x7e]{1,512}$/.test(supplied['User-Agent'])) {
        headers['User-Agent'] = supplied['User-Agent'];
    }
    for (const header of ['Referer', 'Origin']) {
        if (!supplied[header]) continue;
        try {
            const value = webAddress(supplied[header], address);
            headers[header] = header === 'Origin' ? value.origin : value.href;
        } catch {
            // Malformed metadata is ignored rather than copied into an HTTP header.
        }
    }
    return headers;
}

function nameFor(address, hint) {
    if (/mpegurl/i.test(hint) || /\.m3u8$/i.test(address.pathname)) return 'stream.m3u8';
    if (/mp2t/i.test(hint) || /\.(ts|m2ts)$/i.test(address.pathname)) return 'stream.ts';
    const suffix = /\.(mp4|m4v|m4s|aac|mp3|vtt)$/i.exec(address.pathname);
    if (suffix) return 'stream.' + suffix[1].toLowerCase();
    if (/mp4/i.test(hint)) return 'stream.mp4';
    return 'stream.bin';
}

function mediaContentType(value, name) {
    const mime = String(value || '').split(';', 1)[0].trim().toLowerCase();
    if (/mpegurl/.test(mime)) return MANIFEST_MIME;
    if (/^(audio|video)\/[a-z0-9.+-]+$/.test(mime)) return mime;
    if (mime === 'text/vtt' || mime === 'application/dash+xml') return mime;
    if (name.endsWith('.ts')) return 'video/mp2t';
    if (name.endsWith('.mp4') || name.endsWith('.m4v') || name.endsWith('.m4s')) return 'video/mp4';
    return 'application/octet-stream';
}

function makeResource(tune, address, hint, segment) {
    const name = nameFor(address, hint);
    // Providers can rotate signed directories for a segment that is still in the live window.
    // Keep its local URI stable for hls.js while fetching from the latest upstream URL.
    const key = name + '\n' + (segment ? segment + '/' + address.pathname.split('/').pop() : address.href);
    const existing = tune.byUrl.get(key);
    if (existing) {
        existing.address = address;
        return existing.local;
    }
    const id = String(tune.next++);
    const local = tune.origin + MEDIA_PREFIX + tune.token + '/' + id + '/' + name;
    const resource = { id, local, address, name, key };
    tune.resources.set(id, resource);
    tune.byUrl.set(key, resource);
    if (tune.resources.size > MEDIA_RESOURCES_LIMIT) {
        const oldest = tune.resources.values();
        oldest.next(); // Keep the root playlist or stream registered for the current tune.
        const old = oldest.next().value;
        tune.resources.delete(old.id);
        tune.byUrl.delete(old.key);
    }
    return local;
}

function rewriteManifest(text, address, tune, playlistId) {
    let variant = false;
    let sequence;
    function reference(value, manifest, segment) {
        try {
            return makeResource(tune, webAddress(value, address), manifest ? MANIFEST_MIME : '', segment);
        } catch {
            return value;
        }
    }
    return text.split(/\r?\n/).map((line) => {
        const trimmed = line.trim();
        if (!trimmed) return line;
        if (trimmed[0] !== '#') {
            const segment = !variant && sequence !== undefined ? playlistId + '/' + sequence++ : null;
            const resource = reference(trimmed, variant, segment);
            variant = false;
            return resource;
        }
        if (/^#EXT-X-STREAM-INF:/i.test(trimmed)) variant = true;
        if (!/^#EXT-X-/i.test(trimmed)) return line;
        const start = /^#EXT-X-MEDIA-SEQUENCE:\s*(\d{1,20})$/i.exec(trimmed);
        if (start) sequence = BigInt(start[1]);
        const skipped = /^#EXT-X-SKIP:.*\bSKIPPED-SEGMENTS=(\d{1,20})\b/i.exec(trimmed);
        if (skipped && sequence !== undefined) sequence += BigInt(skipped[1]);
        const playlistLink = /^#EXT-X-(?:MEDIA|I-FRAME-STREAM-INF|RENDITION-REPORT|IMAGE-STREAM-INF):/i.test(trimmed);
        return line.replace(/([,:])((?:[A-Z\d-]+-)?URI)=(?:"([^"]+)"|([^,\s]+))/gi,
            (match, delimiter, attribute, quoted, bare) =>
                delimiter + attribute + '="' + reference(quoted || bare, playlistLink) + '"');
    }).join('\n');
}

function requestAddress(upstream, local) {
    const directives = [];
    for (const key of ['_HLS_msn', '_HLS_part', '_HLS_skip']) {
        const value = local.searchParams.get(key);
        if (!value || (key === '_HLS_skip' ? !/^(YES|v2)$/.test(value) : !/^\d{1,16}$/.test(value))) continue;
        if (!upstream.searchParams.has(key)) directives.push(key + '=' + value);
    }
    if (!directives.length) return upstream;
    return new URL(upstream.href + (upstream.search ? '&' : '?') + directives.join('&'));
}

function safeMediaHeaders(type) {
    return new Headers({
        'Cache-Control': 'no-store',
        'Content-Type': type,
        'Content-Security-Policy': "default-src 'none'; sandbox",
        'X-Content-Type-Options': 'nosniff',
    });
}

function mediaError(status) {
    return new Response(null, { status, headers: safeMediaHeaders('application/octet-stream') });
}

function rangeFor(request) {
    const range = request.headers.get('range');
    return range && /^bytes=(?:\d{1,16}-\d{0,16}|-\d{1,16})$/.test(range) ? range : null;
}

async function serveMedia(request, local, tune, resource) {
    const address = requestAddress(resource.address, local);
    const headers = { ...tune.headers };
    if (address.origin !== tune.channel.origin) {
        delete headers.Referer;
        delete headers.Origin;
    }
    const range = rangeFor(request);
    if (range && !resource.name.endsWith('.m3u8')) headers.Range = range;
    const signal = AbortSignal.any([request.signal, tune.controller.signal]);
    let incoming = await requestWeb(address, headers, request.method, signal);
    let { response } = incoming;
    try {
        let type = mediaContentType(response.headers['content-type'], resource.name);
        let manifest = type === MANIFEST_MIME ||
            (resource.name.endsWith('.m3u8') && !/^(audio|video)\//.test(type));
        if (manifest && response.statusCode === 206 && request.method !== 'HEAD') {
            response.destroy();
            delete headers.Range;
            incoming = await requestWeb(address, headers, request.method, signal);
            response = incoming.response;
            type = mediaContentType(response.headers['content-type'], resource.name);
            manifest = type === MANIFEST_MIME ||
                (resource.name.endsWith('.m3u8') && !/^(audio|video)\//.test(type));
        }
        const status = response.statusCode;
        if (status < 200 || status >= 300) {
            const problem = safeMediaHeaders('application/octet-stream');
            if (status === 416 && response.headers['content-range']) problem.set('Content-Range', response.headers['content-range']);
            response.destroy();
            return new Response(null, { status, headers: problem });
        }
        const outgoing = safeMediaHeaders(manifest ? MANIFEST_MIME : type);
        if (!manifest) {
            for (const key of ['accept-ranges', 'content-range']) {
                if (response.headers[key]) outgoing.set(key, response.headers[key]);
            }
            if (!response.headers['content-encoding'] || response.headers['content-encoding'] === 'identity') {
                if (response.headers['content-length']) outgoing.set('Content-Length', response.headers['content-length']);
            }
        }
        if (request.method === 'HEAD' || NO_BODY.has(status)) {
            response.destroy();
            return new Response(null, { status, headers: outgoing });
        }
        if (manifest) {
            const body = await collect(decodeResponse(response), MANIFEST_LIMIT);
            return new Response(rewriteManifest(new TextDecoder().decode(body), incoming.address, tune, resource.id), {
                status: 200, headers: outgoing,
            });
        }
        const stream = Readable.toWeb(decodeResponse(response), {
            strategy: { highWaterMark: 128 * 1024, size: (chunk) => chunk.byteLength },
        });
        return new Response(stream, { status, headers: outgoing });
    } catch (error) {
        response.destroy();
        throw error;
    }
}

function createMediaProxy(origin) {
    let active = null;
    function stop() {
        if (active) active.controller.abort();
        active = null;
    }
    return {
        open(channel) {
            const address = webAddress(channel && channel.url);
            const hint = typeof channel.mimeType === 'string' ? channel.mimeType.slice(0, 80) : '';
            stop();
            active = {
                origin,
                token: randomUUID(),
                controller: new AbortController(),
                headers: channelHeaders(channel, address),
                channel: address,
                resources: new Map(),
                byUrl: new Map(),
                next: 0,
            };
            return makeResource(active, address, hint);
        },
        release(value) {
            if (!active || typeof value !== 'string') return;
            const root = active.resources.get('0');
            if (root && root.local === value) stop();
        },
        stop,
        async handle(request, local) {
            const tune = active;
            const match = /^\/media\/([a-f0-9-]+)\/(\d+)\/(stream\.[a-z0-9]+)$/.exec(local.pathname);
            if (!match || !tune || tune.token !== match[1]) return mediaError(404);
            const resource = tune.resources.get(match[2]);
            if (!resource || resource.name !== match[3]) return mediaError(404);
            try {
                return await serveMedia(request, local, tune, resource);
            } catch {
                return mediaError(tune.controller.signal.aborted ? 410 : 502);
            }
        },
    };
}

module.exports = { download, createMediaProxy, NetworkFailure, channelHeaders, webAddress };
