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
        if (/\.(mp4|webm|m4v|m4a|ogv|oga|ogg|mp3|aac|wav|flac)$/.test(path)) return 'native';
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

        function fail(message) {
            if (!closed) callbacks.error(message);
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
            player = new Hls({ debug: false, backBufferLength: 30, maxBufferLength: 30 });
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
                    fail('The provider denied access to this channel. Check your subscription or sign in again.');
                } else if (issue.type === Hls.ErrorTypes.NETWORK_ERROR) {
                    fail('The HLS stream is unreachable. Check your connection or try another channel.');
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
            player = ts.createPlayer({ type: format === 'm2ts' ? 'm2ts' : 'mpegts', isLive: true, url: src }, {
                autoCleanupSourceBuffer: true,
                autoCleanupMaxBackwardDuration: 45,
                autoCleanupMinBackwardDuration: 15
            });
            player.on(ts.Events.ERROR, (type, _detail, issue) => {
                if (issue && (issue.code === 401 || issue.code === 403)) {
                    fail('The provider denied access to this channel. Check your subscription or sign in again.');
                } else if (type === ts.ErrorTypes.NETWORK_ERROR) {
                    fail('The MPEG-TS stream disconnected. Check your connection or try again.');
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
            fail(error && error.code === 2
                ? 'The stream disconnected. Check your connection or try again.'
                : 'Windows could not play this stream. Try an HLS or MPEG-TS channel.');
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
        }).catch(() => fail('The Windows media connection could not be opened. Check your connection and try again.'));

        return { stop, mediaError, isReady: () => prepared };
    }

    global.OndaDesktopStreaming = { open };
})(window);
