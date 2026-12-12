'use strict';

const { createReadStream, readFileSync } = require('node:fs');
const path = require('node:path');
const { Script } = require('node:vm');

const PLAYLIST_LIMIT = 32 * 1024 * 1024;
const INPUT_LIMIT = 64 * 1024;
const REDIRECTS = new Set([301, 302, 303, 307, 308]);
const dataScript = new Script(readFileSync(path.join(__dirname, '../../tv/src/data.js'), 'utf8'));

const messages = {
    source_options: 'Choose exactly one playlist source.',
    source_file: 'Could not read the source file.',
    source_invalid: 'The source file does not contain a valid playlist address or login.',
    source_too_large: 'The source exceeds the file size limit.',
    source_aborted: 'Playlist loading was cancelled.',
    source_timeout: 'Playlist loading timed out.',
    source_network: 'Could not reach the playlist server.',
    source_http: 'The playlist server returned an HTTP error.',
    source_empty: 'The playlist server returned an empty response.',
    source_no_channels: 'The playlist did not contain playable channels.'
};

class SourceFailure extends Error {
    constructor(reason, httpStatus = null) {
        super(messages[reason]);
        this.name = 'SourceFailure';
        this.reason = reason;
        this.httpStatus = httpStatus;
    }
}

function webAddress(value, base) {
    try {
        const url = new URL(value, base);
        if ((url.protocol === 'https:' || url.protocol === 'http:') && !url.username && !url.password) return url;
    } catch (_) {
        // A malformed address comes from input or a provider redirect.
    }
    return null;
}

async function collect(stream, limit) {
    let size = 0;
    const chunks = [];
    if (stream) {
        for await (const part of stream) {
            size += part.byteLength;
            if (size > limit) throw new SourceFailure('source_too_large');
            chunks.push(part);
        }
    }
    return Buffer.concat(chunks, size);
}

async function readInput(file, limit, signal) {
    try {
        return await collect(createReadStream(file, { signal }), limit);
    } catch (failure) {
        if (failure instanceof SourceFailure) throw failure;
        throw new SourceFailure('source_file');
    }
}

function sourceText(bytes, fatal) {
    let encoding = 'utf-8';
    if (bytes[0] === 0xff && bytes[1] === 0xfe) encoding = 'utf-16le';
    if (bytes[0] === 0xfe && bytes[1] === 0xff) encoding = 'utf-16be';
    try {
        return new TextDecoder(encoding, { fatal }).decode(bytes);
    } catch (_) {
        throw new SourceFailure('source_invalid');
    }
}

function credentialsFrom(text) {
    const [server, username, password, ...rest] = text.split(/\r\n?|\n/);
    if (!server?.trim() || !username?.trim() || !password || rest.some((line) => line.trim())) {
        throw new SourceFailure('source_invalid');
    }
    return [server, username, password];
}

function absoluteFileEntries(text) {
    return text.split(/\r\n?|\n/).map((line) => {
        const trimmed = line.trim();
        // An invalid entry still consumes the preceding channel metadata.
        if (trimmed && !trimmed.startsWith('#') && !/^https?:\/\//i.test(trimmed)) return '.';
        return line;
    }).join('\n');
}

class PlaylistFileReader {
    readAsText(file) {
        this.result = file.text;
        this.onload();
    }
}

async function requestPlaylist(value, accept, signal) {
    let address = webAddress(value);
    for (let count = 0; address && count <= 5; count += 1) {
        const response = await fetch(address, { headers: { Accept: accept }, redirect: 'manual', signal });
        const redirect = REDIRECTS.has(response.status) && response.headers.get('location');
        if (redirect) {
            await response.body?.cancel().catch(() => {});
            address = webAddress(redirect, address);
            continue;
        }
        if (!response.ok) {
            await response.body?.cancel().catch(() => {});
            return { status: response.status };
        }
        const bytes = await collect(response.body, PLAYLIST_LIMIT);
        return { status: response.status, url: address.href, text: bytes.toString('utf8') };
    }
    throw new SourceFailure('source_network');
}

async function loadSource(options = {}) {
    const choices = ['credentialsFile', 'playlistFile', 'urlFile'].filter((key) => options[key]);
    if (choices.length !== 1) throw new SourceFailure('source_options');
    const [kind] = choices;
    const file = options[kind];
    const timeoutMs = options.timeoutMs ?? 30_000;

    return { async load(signal) {
        const timeout = AbortSignal.timeout(timeoutMs);
        const loadSignal = signal ? AbortSignal.any([signal, timeout]) : timeout;
        const local = kind === 'playlistFile';
        let attemptedDownload = false;
        let downloadFailure = null;
        let passwordLabel = '';

        async function get(url, accept) {
            attemptedDownload = true;
            downloadFailure = null;
            try {
                const response = await requestPlaylist(url, accept, loadSignal);
                if (response.status < 200 || response.status >= 300) {
                    downloadFailure = new SourceFailure('source_http', response.status);
                } else if (!response.text) {
                    downloadFailure = new SourceFailure('source_empty');
                }
                return response;
            } catch (failure) {
                downloadFailure = failure instanceof SourceFailure ? failure : new SourceFailure('source_network');
                throw downloadFailure;
            }
        }

        try {
            const bytes = await readInput(file, local ? PLAYLIST_LIMIT : INPUT_LIMIT, loadSignal);
            const text = sourceText(bytes, !local);
            const window = { ondaDesktopNetwork: { get } };
            dataScript.runInNewContext({ window, URL, FileReader: PlaylistFileReader });
            let playlist;
            if (local) {
                playlist = await window.OndaData.importFile({ name: path.basename(file), size: bytes.length, text: absoluteFileEntries(text) });
            } else if (kind === 'credentialsFile') {
                const [server, username, password] = credentialsFrom(text);
                passwordLabel = password.trim();
                playlist = await window.OndaData.importXtream(server, username, password);
            } else {
                const input = text.trim();
                const address = !/[\r\n]/.test(input) && webAddress(input);
                if (!address) throw new SourceFailure('source_invalid');
                passwordLabel = address.searchParams.get('password')?.trim();
                playlist = await window.OndaData.importM3u(address.href);
            }
            loadSignal.throwIfAborted();
            if (passwordLabel) {
                const encoded = encodeURIComponent(passwordLabel);
                for (const channel of playlist.channels) {
                    if (channel.name.includes(passwordLabel) || channel.name.includes(encoded)) channel.name = '[redacted]';
                    if (channel.group.includes(passwordLabel) || channel.group.includes(encoded)) channel.group = '[redacted]';
                }
            }
            return { channels: playlist.channels };
        } catch (failure) {
            if (loadSignal.aborted) {
                throw new SourceFailure(loadSignal.reason?.name === 'TimeoutError' ? 'source_timeout' : 'source_aborted');
            }
            if (failure instanceof SourceFailure) throw failure;
            if (downloadFailure) throw downloadFailure;
            throw new SourceFailure(local || attemptedDownload ? 'source_no_channels' : 'source_invalid');
        }
    } };
}

module.exports = { loadSource, SourceFailure };
