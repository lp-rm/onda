(function (global) {
    'use strict';

    function mimeFormat(value) {
        const mime = (value || '').split(';')[0].trim().toLowerCase();
        if (/mpegurl|^application\/x-hls$/.test(mime)) return 'hls';
        if (/^(video|application)\/(x-)?(mp2t|mpeg-?ts)$/.test(mime)) return 'ts';
        if (/^(video|audio)\/(mp4|webm|ogg|aac|mpeg|x-m4v|wav|flac)$/.test(mime)) return 'native';
        return '';
    }

    function addressFormat(address) {
        const url = new URL(address);
        const path = url.pathname.toLowerCase();
        if (/\.m3u8?$/.test(path)) return 'hls';
        if (/\.ts$/.test(path)) return 'ts';
        if (/\.m2ts$/.test(path)) return 'm2ts';
        if (/\.(mp4|mkv|webm|m4v|m4a|ogv|oga|ogg|mp3|aac|wav|flac)$/.test(path)) return 'native';
        const output = (url.searchParams.get('output') || url.searchParams.get('format') || '').toLowerCase();
        if (output === 'hls' || output === 'm3u8') return 'hls';
        if (output === 'ts' || output === 'mpegts') return 'ts';
        return '';
    }

    function leadingFormat(bytes) {
        const text = new TextDecoder().decode(bytes.subarray(0, 96)).trimStart();
        if (text.startsWith('#EXTM3U')) return 'hls';
        for (const spacing of [188, 192, 204]) {
            for (let i = 0; i < spacing && i + spacing * 2 < bytes.length; i++) {
                if (bytes[i] === 0x47 && bytes[i + spacing] === 0x47 && bytes[i + spacing * 2] === 0x47) {
                    return spacing === 192 ? 'm2ts' : 'ts';
                }
            }
        }
        return '';
    }

    async function probeFormat(src, controller) {
        const timeout = global.setTimeout(() => controller.abort(), 3500);
        let reader;
        try {
            const response = await global.fetch(src, {
                headers: { Range: 'bytes=0-1023' }, signal: controller.signal, cache: 'no-store'
            });
            if (!response.ok) return '';
            const format = mimeFormat(response.headers.get('Content-Type'));
            if (format || !response.body) return format;

            reader = response.body.getReader();
            const prefix = new Uint8Array(704);
            let length = 0;
            while (length < prefix.length) {
                const { done, value } = await reader.read();
                if (done) break;
                const part = value.subarray(0, prefix.length - length);
                prefix.set(part, length);
                length += part.length;
                const detected = leadingFormat(prefix.subarray(0, length));
                if (detected) return detected;
            }
            return '';
        } catch (_) {
            return '';
        } finally {
            global.clearTimeout(timeout);
            if (reader) reader.cancel().catch(() => {});
            controller.abort();
        }
    }

    function open(video, channel, callbacks) {
        const controls = global.OndaDesktopPlayer;
        const native = global.ondaVlc && global.OndaVlc;
        const delays = [1000, 2000, 4000];
        let retries = 0;
        let timer = null;
        let started = false;
        let paused = false;
        let current;

        function playing() { started = true; }

        function connect() {
            timer = null;
            const attempt = native ? native.open : openAttempt;
            current = attempt(video, channel, {
                ready: callbacks.ready,
                error(message, code) {
                    if (code == null || !retryStartup(code)) callbacks.error(message);
                }
            });
            if (paused) current.pause?.(true);
        }

        function retryStartup(code = 0) {
            if (started || retries >= delays.length) return false;
            if (timer !== null) return true;
            const forbidden = code === 403 && retries === 0;
            // MPEG-TS reports connection failures before any HTTP response as -1.
            if (code > 0 && !forbidden && code !== 408 && code !== 429 && !(code >= 500 && code <= 599)) return false;
            current.stop();
            current = null;
            video.removeAttribute('src');
            video.load();
            timer = global.setTimeout(connect, forbidden ? 2500 : delays[retries]);
            retries++;
            callbacks.retrying?.();
            controls?.retrying(retries, delays.length);
            return true;
        }

        video.addEventListener('playing', playing);
        controls?.open(channel, native ? (action, value) => current?.send(action, value) : null);
        connect();
        return {
            stop() {
                global.clearTimeout(timer);
                video.removeEventListener('playing', playing);
                current?.stop();
                controls?.close();
            },
            mediaError() { current?.mediaError(); },
            pause(value) {
                paused = value;
                current?.pause?.(value);
            },
            isReady: () => Boolean(current?.isReady()),
            retryStartup
        };
    }

    function openAttempt(video, channel, callbacks) {
        const network = global.ondaDesktopNetwork;
        let src = '';
        let player = null;
        let format = '';
        let controller = null;
        let closed = false;
        let prepared = false;
        let recovered = false;

        function releaseSource(address) {
            if (address && typeof network.releaseMedia === 'function') {
                Promise.resolve().then(() => network.releaseMedia(address)).catch(() => {});
            }
        }

        function stop() {
            if (closed) return;
            closed = true;
            if (controller) controller.abort();
            try { if (player) player.destroy(); } catch (_) { /* The stream is already closed. */ }
            releaseSource(src);
        }

        function fail(message, code) {
            if (!closed) callbacks.error(message, code);
        }

        function ready() {
            if (closed || prepared) return;
            prepared = true;
            callbacks.ready();
        }

        function playHls() {
            const Hls = global.Hls;
            if (!Hls || !Hls.isSupported()) {
                if (video.canPlayType('application/vnd.apple.mpegurl')) return playNative();
                fail('This Windows installation cannot play HLS video.');
                return;
            }
            player = new Hls({
                debug: false, backBufferLength: 30, maxBufferLength: 30,
                // Retry the initial manifest through the same bounded policy as MPEG-TS.
                manifestLoadPolicy: { default: {
                    maxTimeToFirstByteMs: 12000, maxLoadTimeMs: 20000,
                    timeoutRetry: null, errorRetry: null
                } }
            });
            global.OndaDesktopPlayer?.attachHls(player);
            let attached = false;
            player.on(Hls.Events.MEDIA_ATTACHED, () => {
                if (closed) return;
                if (!attached) {
                    attached = true;
                    player.loadSource(src);
                } else if (recovered && prepared) {
                    callbacks.ready();
                }
            });
            player.on(Hls.Events.MANIFEST_PARSED, ready);
            player.on(Hls.Events.ERROR, (_, issue) => {
                if (closed || !issue.fatal) return;
                if (issue.type === Hls.ErrorTypes.MEDIA_ERROR && video.error && recoverVideo()) return;
                if (issue.response && (issue.response.code === 401 || issue.response.code === 403)) {
                    fail('The provider denied access. Check your subscription or sign in again.', issue.response.code);
                } else if (issue.details === 'levelParsingError' || issue.details === 'manifestParsingError') {
                    fail('The player could not read the updated video playlist. Try again.', 0);
                } else if (issue.type === Hls.ErrorTypes.NETWORK_ERROR) {
                    fail('The HLS stream is unreachable. Check your connection or try again.', issue.response?.code || 0);
                } else {
                    fail('Windows could not decode this HLS stream. Try another channel.');
                }
            });
            player.attachMedia(video);
        }

        function playTransportStream() {
            const ts = global.mpegts;
            if (!ts || !ts.getFeatureList().mseLivePlayback) {
                fail('This Windows installation cannot play MPEG-TS video. Try an HLS playlist.');
                return;
            }
            if (ts.LoggingControl) ts.LoggingControl.enableAll = false;
            player = ts.createPlayer({ type: format === 'm2ts' ? 'm2ts' : 'mpegts', isLive: !channel.onDemand, url: src }, {
                autoCleanupSourceBuffer: true,
                autoCleanupMaxBackwardDuration: 45,
                autoCleanupMinBackwardDuration: 15
            });
            player.on(ts.Events.ERROR, (type, _detail, issue) => {
                if (issue && (issue.code === 401 || issue.code === 403)) {
                    fail('The provider denied access. Check your subscription or sign in again.', issue.code);
                } else if (type === ts.ErrorTypes.NETWORK_ERROR) {
                    fail('The MPEG-TS stream disconnected. Check your connection or try again.', issue?.code || 0);
                } else {
                    fail('Windows could not decode this MPEG-TS stream. Try an HLS playlist or another channel.');
                }
            });
            player.attachMediaElement(video);
            player.load();
            ready();
        }

        function playNative() {
            video.src = src;
            ready();
        }

        function recoverVideo() {
            if (format !== 'hls' || !player || recovered) return false;
            recovered = true;
            try {
                player.recoverMediaError();
                return true;
            } catch (_) {
                return false;
            }
        }

        function mediaError() {
            if (closed) return;
            const error = video.error;
            if (error && error.code === 3 && recoverVideo()) return;
            if (error?.code === 2) fail('The stream disconnected. Check your connection or try again.', 0);
            else fail('Windows could not play this stream. Check the video format and available codecs.');
        }

        Promise.resolve().then(() => network.media(channel)).then(async address => {
            if (closed) {
                releaseSource(address);
                return;
            }
            if (typeof address !== 'string' || !address) return fail('The Windows media connection could not be opened.');
            const local = new URL(address, global.location.href);
            if (local.protocol !== global.location.protocol || local.host !== global.location.host || local.username || local.password) {
                return fail('The Windows media connection could not be opened.');
            }
            src = local.href;
            format = addressFormat(channel.url);
            if (!format) {
                controller = new AbortController();
                const detected = await probeFormat(src, controller);
                controller = null;
                format = detected || mimeFormat(channel.mimeType) || 'native';
            }
            if (closed) return;
            if (format === 'hls') playHls();
            else if (format === 'ts' || format === 'm2ts') playTransportStream();
            else playNative();
        }).catch(() => fail('The Windows media connection could not be opened. Check your connection and try again.', 0));

        return { stop, mediaError, isReady: () => prepared };
    }

    global.OndaDesktopStreaming = { open };
})(window);
