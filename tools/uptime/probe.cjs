'use strict';

const SAMPLE_BYTES = 2048;
const MANIFEST_BYTES = 512 * 1024;
const REDIRECTS = new Set([301, 302, 303, 307, 308]);
const ALLOWED_SCHEMES = new Set(['http:', 'https:']);
const HLS_HEADER = /^#EXTM3U[ \t]*(?:\r\n?|\n|$)/;
const INVALID_MIME = /^(text\/html|application\/(xhtml\+xml|json|problem\+json))\b/i;

class ProbeFailure extends Error {
    constructor(reason, httpStatus = null, bytes = 0) {
        super(reason);
        this.result = outcome('down', reason, httpStatus, bytes);
    }
}

function outcome(status, reason, httpStatus = null, bytes = 0) {
    return { status, reason, httpStatus, bytes };
}

function webAddress(value, base) {
    if (typeof value !== 'string' || !value.trim() || value.length > 16_384) return null;
    try {
        const address = new URL(value, base);
        if (!ALLOWED_SCHEMES.has(address.protocol) || !address.hostname || address.username || address.password) return null;
        address.hash = '';
        return address;
    } catch {
        return null;
    }
}

function channelHeaders(supplied) {
    const headers = { Accept: '*/*', 'Accept-Encoding': 'identity', 'User-Agent': 'Onda Live Uptime/1.0' };
    for (const [key, value] of Object.entries(supplied || {})) {
        if (typeof value !== 'string' || !/^[\x20-\x7e]{1,2048}$/.test(value)) continue;
        const name = key.toLowerCase();
        if (name === 'user-agent' && value.length <= 512) headers['User-Agent'] = value;
        if (name === 'referer' || name === 'origin') {
            const address = webAddress(value);
            if (address) headers[name === 'referer' ? 'Referer' : 'Origin'] = name === 'referer' ? address.href : address.origin;
        }
    }
    return headers;
}

function cancel(body) {
    if (body) body.cancel().catch(() => {});
}

async function openResource(address, context, range) {
    const headers = { ...context.headers };
    if (range) headers.Range = range;
    if (address.origin !== context.origin) {
        delete headers.Referer;
        delete headers.Origin;
    }
    for (let hop = 0; hop <= 5; hop += 1) {
        const response = await fetch(address, { headers, signal: context.signal, redirect: 'manual' });
        if (!REDIRECTS.has(response.status)) return { response, address };
        cancel(response.body);
        const next = webAddress(response.headers.get('location'), address);
        if (!next) throw new ProbeFailure('invalid_redirect', response.status);
        if (hop === 5) throw new ProbeFailure('redirect_limit', response.status);
        if (next.origin !== address.origin) {
            delete headers.Referer;
            delete headers.Origin;
        }
        address = next;
    }
}

function rejectStatus(response) {
    if (response.ok) return;
    cancel(response.body);
    const reason = response.status === 401 || response.status === 403 ? 'authorization_required' : 'http_error';
    throw new ProbeFailure(reason, response.status);
}

function detectMedia(prefix, fragmented) {
    for (const size of [188, 192, 204]) {
        for (let start = 0; start < size && start + 2 * size + 3 < prefix.length; start += 1) {
            const packets = [start, start + size, start + 2 * size];
            if (packets.every(position => prefix[position] === 0x47 && (prefix[position + 3] & 0x30) !== 0)
                && packets.some(position => (prefix[position + 1] & 0x1f) !== 0x1f || prefix[position + 2] !== 0xff)) return 'mpeg_ts';
        }
    }
    if (prefix.length < 128) return null;
    if (prefix[0] === 0x1a && prefix[1] === 0x45 && prefix[2] === 0xdf && prefix[3] === 0xa3) return 'webm';
    for (let offset = 0; offset + 8 <= prefix.length;) {
        const size = prefix.readUInt32BE(offset);
        const type = prefix.toString('latin1', offset + 4, offset + 8);
        if (type === 'ftyp' && size >= 16 && offset + 16 <= prefix.length) return 'mp4';
        if (fragmented && ['styp', 'moof', 'mdat'].includes(type) && (size >= 8 || (type === 'mdat' && size === 0))) return 'mp4';
        if (size < 8 || size > prefix.length - offset) break;
        offset += size;
    }
    return null;
}

async function inspect(response, { mayBeManifest, expectedHls = false, sampleLimit = SAMPLE_BYTES }) {
    const code = response.status;
    if (!response.body) throw new ProbeFailure('empty_response', code);
    if (INVALID_MIME.test(response.headers.get('content-type') || '')) {
        cancel(response.body);
        throw new ProbeFailure('not_media', code);
    }
    const reader = response.body.getReader();
    const chunks = [];
    let total = 0;
    let manifest = false;
    try {
        while (true) {
            const { done, value } = await reader.read();
            if (done) break;
            chunks.push(value);
            total += value.length;
            if (!manifest) {
                const prefix = Buffer.concat(chunks, Math.min(total, sampleLimit));
                const textPrefix = prefix.toString('utf8', 0, 80).trimStart();
                manifest = mayBeManifest && HLS_HEADER.test(textPrefix) && (total > 7 || prefix.includes(0x0a));
                if (!manifest) {
                    const media = detectMedia(prefix, !mayBeManifest);
                    if (media) return { media, bytes: prefix.length };
                    if (prefix.length >= sampleLimit || /^(?:<!doctype|<html|<\?xml|access denied\b|unauthorized\b)/i.test(textPrefix)) break;
                }
            }
            if (manifest && total > MANIFEST_BYTES) throw new ProbeFailure('manifest_too_large', code, MANIFEST_BYTES);
        }
        if (manifest) return { text: Buffer.concat(chunks, total).toString('utf8'), bytes: total };
        if (!total) throw new ProbeFailure('empty_response', code);
        throw new ProbeFailure(expectedHls ? 'invalid_manifest' : 'not_media', code, Math.min(total, sampleLimit));
    } finally {
        reader.cancel().catch(() => {});
    }
}

function parseManifest(text, address, httpStatus) {
    const lines = text.trimStart().split(/\r\n?|\n/);
    if (lines[0]?.trim() !== '#EXTM3U' || !lines.some(line => line.trimStart().startsWith('#EXT-X-'))) {
        throw new ProbeFailure('invalid_manifest', httpStatus);
    }
    const variants = [];
    const segments = [];
    let bitrate = null;
    let segment = false;
    let gap = false;
    let byteRange = null;
    let previousRange = null;
    let encrypted = false;
    for (const rawLine of lines) {
        const line = rawLine.trim();
        if (line.startsWith('#EXT-X-STREAM-INF:')) {
            const match = /(?:[:,])BANDWIDTH=(\d+)(?:,|$)/.exec(line);
            bitrate = match ? Number(match[1]) : Infinity;
        } else if (line.startsWith('#EXT-X-KEY:')) {
            encrypted = !/(?:[:,])METHOD=NONE(?:,|$)/.test(line);
        } else if (line.startsWith('#EXTINF:')) {
            segment = Number.parseFloat(line.slice(8)) > 0;
        } else if (line === '#EXT-X-GAP') {
            gap = true;
        } else if (line.startsWith('#EXT-X-BYTERANGE:')) {
            byteRange = /^(\d+)(?:@(\d+))?$/.exec(line.slice(17)) || [];
        } else if (line && !line.startsWith('#')) {
            const resource = webAddress(line, address);
            if (bitrate !== null && resource) variants.push({ resource, bitrate });
            let candidate = null;
            if (segment && resource) {
                let range = null;
                if (byteRange) {
                    const length = Number(byteRange[1]);
                    const start = byteRange[2] !== undefined ? Number(byteRange[2])
                        : (previousRange?.resource.href === resource.href ? previousRange.start + previousRange.length : NaN);
                    if (Number.isSafeInteger(start) && Number.isSafeInteger(length) && length > 0 && Number.isSafeInteger(start + length)) {
                        range = { resource, start, length };
                    }
                }
                previousRange = range;
                if (!gap && (!byteRange || range)) candidate = { resource, range, encrypted };
            } else {
                previousRange = null;
            }
            if (segment) {
                segments.push(candidate);
                if (segments.length > 4) segments.shift();
            }
            bitrate = null;
            segment = false;
            gap = false;
            byteRange = null;
        }
    }
    return {
        variants: variants.sort((a, b) => a.bitrate - b.bitrate).slice(0, 2),
        segments: segments.filter(Boolean).slice(-2).reverse()
    };
}

async function probeSegment({ resource, range, encrypted }, context) {
    if (encrypted) return outcome('skipped', 'encrypted_hls');
    const length = range ? Math.min(range.length, SAMPLE_BYTES) : SAMPLE_BYTES;
    const rangeHeader = range ? `bytes=${range.start}-${range.start + length - 1}` : undefined;
    const { response } = await openResource(resource, context, rangeHeader);
    rejectStatus(response);
    if (range && (response.status !== 206 || !response.headers.get('content-range')?.startsWith(`bytes ${range.start}-`))) {
        cancel(response.body);
        throw new ProbeFailure('range_not_honored', response.status);
    }
    const sample = await inspect(response, { mayBeManifest: false, sampleLimit: length });
    return outcome('up', 'hls_segment', response.status, sample.bytes);
}

function safeFailure(error, signal) {
    if (signal.aborted) return signal.reason?.name === 'TimeoutError'
        ? outcome('down', 'timeout') : outcome('skipped', 'cancelled');
    if (error instanceof ProbeFailure) return error.result;
    return outcome('down', 'network_error');
}

async function check(address, context, requireManifest = false, hlsHint = false) {
    if (context.manifests >= 6 || context.seen.has(address.href)) return outcome('down', 'hls_variant_limit');
    const { response, address: finalAddress } = await openResource(address, context);
    rejectStatus(response);
    const hinted = requireManifest || hlsHint || /(?:mpegurl|x-hls)/i.test(response.headers.get('content-type') || '')
        || /\.m3u8?$/i.test(finalAddress.pathname);
    const sample = await inspect(response, { mayBeManifest: true, expectedHls: hinted });
    if (sample.media) return requireManifest ? outcome('down', 'invalid_manifest', response.status, sample.bytes)
        : outcome('up', sample.media, response.status, sample.bytes);
    context.manifests += 1;
    context.seen.add(address.href);
    context.seen.add(finalAddress.href);
    const manifest = parseManifest(sample.text, finalAddress, response.status);
    let fallback;
    for (const { resource } of manifest.variants) {
        const result = await check(resource, context, true).catch(error => safeFailure(error, context.signal));
        if (result.status === 'up' || context.signal.aborted) return result;
        if (!fallback || fallback.status === 'skipped') fallback = result;
    }
    for (const segment of manifest.segments) {
        const result = await probeSegment(segment, context).catch(error => safeFailure(error, context.signal));
        if (result.status === 'up' || context.signal.aborted) return result;
        if (!fallback || fallback.status === 'skipped') fallback = result;
    }
    return fallback || outcome('down', 'hls_no_segment', response.status);
}

async function probeChannel(channel, signal = AbortSignal.timeout(15_000)) {
    if (signal.aborted) return safeFailure(null, signal);
    let url;
    try { url = new URL(channel?.url); } catch { return outcome('skipped', 'invalid_url'); }
    if (!ALLOWED_SCHEMES.has(url.protocol)) return outcome('skipped', 'unsupported_protocol');
    const address = webAddress(channel.url);
    if (!address) return outcome('skipped', 'invalid_url');
    const context = { signal, origin: address.origin, headers: channelHeaders(channel.headers), manifests: 0, seen: new Set() };
    const expectHls = /(?:mpegurl|x-hls)/i.test(channel.mimeType || '');
    try {
        const result = await check(address, context, false, expectHls);
        return signal.aborted ? safeFailure(null, signal) : result;
    } catch (error) {
        return safeFailure(error, signal);
    }
}

module.exports = { probeChannel };
