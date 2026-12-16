(function (global) {
    'use strict';

    // The helper writes 32-byte headers followed by a planar I420 picture or a small JSON update.
    // Pipe reads can split either one. Keep at most one incomplete packet.
    async function readFrames(body, consume) {
        const header = new Uint32Array(8);
        const bytes = new Uint8Array(header.buffer);
        let packet = bytes;
        let offset = 0;
        for await (const chunk of body) {
            let from = 0;
            while (from < chunk.length) {
                const count = Math.min(chunk.length - from, packet.length - offset);
                packet.set(chunk.subarray(from, from + count), offset);
                offset += count;
                from += count;
                if (offset !== packet.length) continue;
                offset = 0;
                if (packet === bytes) {
                    if (!header[0] || header[0] > 104857600) throw new Error('Invalid video packet');
                    packet = new Uint8Array(header[0]);
                } else {
                    await consume(header, packet);
                    packet = bytes;
                }
            }
        }
    }

    function picture([, width, height, pitch, lines, uvPitch, uvLines], data, state) {
        const u = pitch * lines;
        return new VideoFrame(data, {
            format: 'I420', codedWidth: width, codedHeight: height,
            displayWidth: state.displayWidth || width, displayHeight: state.displayHeight || height,
            layout: [{ offset: 0, stride: pitch }, { offset: u, stride: uvPitch },
                { offset: u + uvPitch * uvLines, stride: uvPitch }],
            timestamp: Math.round(performance.now() * 1000),
            transfer: [data.buffer]
        });
    }

    function open(video, channel, callbacks) {
        const api = global.ondaVlc;
        const controls = global.OndaDesktopPlayer;
        const track = new MediaStreamTrackGenerator({ kind: 'video' });
        const writer = track.writable.getWriter();
        video.srcObject = new MediaStream([track]);
        const decoder = new TextDecoder();
        let session;
        let ready = false;
        let stopped = false;
        let paused = false;
        let ended = false;
        const last = {};
        let timer;

        function disconnect() {
            clearTimeout(timer);
            if (session?.id) api.control(session.id, 'stop');
            session?.controller.abort();
            session = null;
        }

        function stop() {
            stopped = true;
            disconnect();
            track.stop();
            writer.abort().catch(() => {});
            if (video.srcObject?.getVideoTracks()[0] === track) video.srcObject = null;
        }

        function send(action, value) {
            if (stopped) return;
            if (action === 'background') {
                // VLC 3 reads text styling when it opens a video output.
                start({ ...last });
            } else if (session?.id) api.control(session.id, action, value);
        }

        function fail() {
            if (!stopped) callbacks.error('The player could not open this stream. Try again or switch channels.', 0);
        }

        function watch() {
            clearTimeout(timer);
            if (!paused && !ended) timer = setTimeout(fail, 22000);
        }

        async function start(restore) {
            disconnect();
            const link = { controller: new AbortController() };
            session = link;
            ended = false;
            try {
                const id = await api.start(channel, controls.nativeSettings());
                if (session !== link) return api.control(id, 'stop');
                link.id = id;
                watch();
                const response = await fetch('/frames/' + id, { signal: link.controller.signal, cache: 'no-store' });
                if (!response.ok) return fail();
                await readFrames(response.body, async (header, data) => {
                    if (session !== link) return;
                    if (!header[1]) {
                        const state = JSON.parse(decoder.decode(data));
                        if (state.error || (state.ended && !channel.onDemand)) return fail();
                        if (state.ended) {
                            controls.ended?.();
                            ended = true;
                            ready = false;
                            video.pause();
                            disconnect();
                            video.dispatchEvent(new Event('ended'));
                            return;
                        }
                        if (restore) {
                            if (channel.onDemand && state.seekable && state.duration > 0 && restore.time > 0) {
                                send('seek', restore.time);
                                restore.time = 0;
                            }
                            if (state.audio?.some(t => t.id === restore.audioId)) {
                                send('audio', restore.audioId);
                                delete restore.audioId;
                            }
                            if (state.subtitles?.length && restore.subtitleId) {
                                send('subtitle', restore.subtitleId);
                                delete restore.subtitleId;
                            }
                            if (paused && state.time > 0 && state.seekable) {
                                send('pause', true);
                                restore = null;
                            }
                        }
                        Object.assign(last, state);
                        controls.updateNative(state);
                        return;
                    }
                    const frame = picture(header, data, last);
                    try { await writer.write(frame); } finally { frame.close(); }
                    if (session !== link) return;
                    watch();
                    if (!ready) {
                        ready = true;
                        controls.ready?.();
                        if (paused) send('pause', true);
                        callbacks.ready();
                    }
                });
                if (session === link) fail();
            } catch {
                if (session === link) fail();
            }
        }

        start();
        return {
            stop, send, isReady: () => ready, mediaError: fail,
            pause(value) {
                controls.paused?.(value);
                paused = value;
                if (!value && ended) start({ ...last, time: 0 });
                else send('pause', value);
                watch();
            }
        };
    }

    global.OndaVlc = { open };
})(window);
