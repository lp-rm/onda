(function (global) {
    'use strict';

    function create(options) {
        var video = options.video;
        var object = options.object;
        var onState = options.onState || function () {};
        var onError = options.onError || function () {};
        var avplay = global.webapis && global.webapis.avplay;
        var samsung = avplay && global.OndaSamsung && global.OndaSamsung.player;
        var retries = 0, retryTimer;
        var desktop = global.ondaDesktopNetwork && global.OndaDesktopStreaming;
        var channel = null;
        var generation = 0;
        var state = 'idle';
        var wantedPlaying = false;
        var prepared = false;
        var nativeOpen = false;
        var timeout = 0;
        var htmlListeners = [];
        var htmlSource = null;
        var sourceFailed = null;
        var desktopStream = null;

        if (object) object.hidden = true;
        video.hidden = true;

        function notify(next) {
            if (state !== next) {
                state = next;
                onState(next);
            }
        }

        function clearTimeoutGuard() {
            if (timeout) global.clearTimeout(timeout);
            timeout = 0;
        }

        function armTimeout(token) {
            if (!timeout) {
                timeout = global.setTimeout(function () {
                    timeout = 0;
                    if (token !== generation) return;
                    if (desktopStream && desktopStream.retryStartup()) {
                        armTimeout(token);
                        return;
                    }
                    fail(token, 'The channel took too long to start. Try again or pick another channel.');
                }, 22000);
            }
        }

        function release() {
            clearTimeoutGuard();
            prepared = false;
            global.clearTimeout(retryTimer);
            if (nativeOpen) {
                if (samsung) samsung.clear();
                nativeOpen = false;
                try { avplay.stop(); } catch (_) { /* AVPlay may still be preparing. */ }
                try { avplay.close(); } catch (_) { /* Already closed. */ }
            }
            if (object) object.hidden = true;
            htmlListeners.forEach(function (listener) { video.removeEventListener(listener[0], listener[1]); });
            htmlListeners = [];
            if (desktopStream) {
                desktopStream.stop();
                desktopStream = null;
            }
            if (htmlSource) {
                htmlSource.removeEventListener('error', sourceFailed);
                video.removeChild(htmlSource);
                htmlSource = null;
                sourceFailed = null;
            }
            if (video.hasAttribute('src') || !video.hidden) {
                video.pause();
                video.removeAttribute('src');
                video.load();
            }
            video.hidden = true;
        }

        function fail(token, message) {
            if (token !== generation) return;
            generation++;
            if (samsung && wantedPlaying && !channel.onDemand && state === 'loading' && retries < 3) {
                var attempt = generation;
                release();
                retryTimer = global.setTimeout(function () {
                    if (attempt === generation && wantedPlaying) {
                        armTimeout(attempt);
                        startNative(channel, attempt);
                    }
                }, [1000, 2000, 4000][retries++]);
                return;
            }
            wantedPlaying = false;
            release();
            notify('error');
            onError(message);
        }

        function markPlaying(token) {
            if (token !== generation || !wantedPlaying) return;
            clearTimeoutGuard();
            notify('playing');
        }

        function markBuffering(token) {
            if (token !== generation || !wantedPlaying) return;
            armTimeout(token);
            notify('loading');
        }

        function startNative(stream, token) {
            try {
                nativeOpen = true;
                avplay.open(stream.url);
                if (samsung) samsung.open(stream);
                if (object) object.hidden = false;
                avplay.setDisplayRect(0, 0, 1920, 1080);
                try { avplay.setDisplayMethod('PLAYER_DISPLAY_MODE_LETTER_BOX'); } catch (_) { /* Use the TV default. */ }
                if (stream.headers && typeof stream.headers['User-Agent'] === 'string') {
                    try { avplay.setStreamingProperty('USER_AGENT', stream.headers['User-Agent']); } catch (_) { /* Optional on older models. */ }
                }
                avplay.setListener({
                    onbufferingstart: function () { markBuffering(token); },
                    onbufferingprogress: function () {},
                    onbufferingcomplete: function () { if (prepared) markPlaying(token); },
                    oncurrentplaytime: function (ms) {
                        if (samsung && token === generation) samsung.progress(ms);
                        markPlaying(token);
                    },
                    onstreamcompleted: function () {
                        if (token !== generation) return;
                        if (samsung && stream.onDemand) samsung.ended();
                        else fail(token, 'The live stream ended. Try reopening the channel.');
                    },
                    onevent: function () {},
                    onerror: function () { fail(token, 'The TV could not play this stream. Try another channel or stream format.'); },
                    onsubtitlechange: function (duration, text) { if (samsung && token === generation) samsung.cue(duration, text); },
                    ondrmevent: function () {}
                });
                avplay.prepareAsync(function () {
                    if (token !== generation) return;
                    prepared = true;
                    if (wantedPlaying) playNative(token);
                    if (samsung && token === generation && nativeOpen) samsung.prepared();
                }, function () {
                    fail(token, 'The TV could not open this stream. Check the channel or try again.');
                });
            } catch (_) {
                fail(token, 'The TV could not open this stream. Check the channel or try again.');
            }
        }

        function playNative(token) {
            if (token !== generation) return;
            try {
                avplay.play();
                markPlaying(token);
            } catch (_) {
                fail(token, 'The TV could not resume this channel. Try reopening it.');
            }
        }

        function listen(event, listener) {
            video.addEventListener(event, listener);
            htmlListeners.push([event, listener]);
        }

        function playHtml(token) {
            try {
                var pending = video.play();
                if (pending && typeof pending.catch === 'function') {
                    pending.catch(function (error) {
                        if (token !== generation || !wantedPlaying) return;
                        if (error && error.name === 'NotAllowedError') {
                            wantedPlaying = false;
                            clearTimeoutGuard();
                            notify('paused');
                        } else if (desktopStream) {
                            if (!error || error.name !== 'AbortError') desktopStream.mediaError();
                        } else {
                            fail(token, 'This stream could not play on this TV or browser.');
                        }
                    });
                }
            } catch (_) {
                fail(token, 'This stream could not play on this TV or browser.');
            }
        }

        function startHtml(stream, token) {
            try {
                video.hidden = false;
                listen('playing', function () { markPlaying(token); });
                listen('waiting', function () { markBuffering(token); });
                listen('stalled', function () { if (video.readyState < 3) markBuffering(token); });
                listen('ended', function () {
                    if (desktop && stream.onDemand) {
                        wantedPlaying = false;
                        clearTimeoutGuard();
                        notify('paused');
                    } else fail(token, 'The live stream ended. Try reopening the channel.');
                });
                listen('error', function () {
                    if (desktopStream) {
                        if (token === generation && video.error) desktopStream.mediaError();
                    } else {
                        fail(token, 'This stream could not play on this TV or browser.');
                    }
                });

                if (desktop) {
                    desktopStream = desktop.open(video, stream, {
                        ready: function () { if (token === generation && wantedPlaying) playHtml(token); },
                        retrying: function () {
                            if (token !== generation) return;
                            clearTimeoutGuard();
                            armTimeout(token);
                        },
                        error: function (message) { fail(token, message); }
                    });
                    return;
                }

                var isWebOs = Boolean(global.webOS || /Web0S|webOS/i.test((global.navigator && global.navigator.userAgent) || ''));
                var isHls = /mpegurl/i.test(stream.mimeType || '');
                if (isWebOs && isHls) {
                    htmlSource = global.document.createElement('source');
                    htmlSource.type = 'application/vnd.apple.mpegurl;mediaOption=' + encodeURI(JSON.stringify({ mediaTransportType: 'HLS' }));
                    htmlSource.src = stream.url;
                    sourceFailed = function () { fail(token, 'This stream could not play on this TV. Try another channel or stream format.'); };
                    htmlSource.addEventListener('error', sourceFailed);
                    video.appendChild(htmlSource);
                    video.load();
                } else {
                    video.src = stream.url;
                }
                playHtml(token);
            } catch (_) {
                fail(token, 'The TV could not open this stream. Try another channel or stream format.');
            }
        }

        function play(next) {
            var token = ++generation;
            release();
            channel = next;
            retries = 0;
            var address;
            try { address = new URL(next && next.url); } catch (_) { address = null; }
            if (!address || !/^https?:$/.test(address.protocol) || !address.hostname || address.username || address.password) {
                fail(token, 'This channel does not have a valid HTTP or HTTPS stream.');
                return;
            }
            wantedPlaying = true;
            markBuffering(token);
            if (avplay) startNative(next, token);
            else startHtml(next, token);
        }

        function pause() {
            if (!channel || state === 'idle' || state === 'error' || !wantedPlaying) return;
            wantedPlaying = false;
            clearTimeoutGuard();
            try {
                if (nativeOpen) {
                    if (prepared && avplay.getState() === 'PLAYING') avplay.pause();
                } else {
                    if (desktopStream) desktopStream.pause(true);
                    video.pause();
                }
                notify('paused');
            } catch (_) {
                fail(generation, 'The TV could not pause this channel. Try reopening it.');
            }
        }

        function resume() {
            if (!channel || wantedPlaying || state === 'idle') return;
            if (state === 'error') {
                play(channel);
                return;
            }
            wantedPlaying = true;
            var token = generation;
            markBuffering(token);
            if (nativeOpen) {
                if (prepared) playNative(token);
            } else {
                if (desktopStream) desktopStream.pause(false);
                if (!desktopStream || desktopStream.isReady()) playHtml(token);
            }
        }

        function stop() {
            generation++;
            channel = null;
            wantedPlaying = false;
            release();
            notify('idle');
        }

        return { play: play, pause: pause, resume: resume, stop: stop };
    }

    global.OndaPlayback = { create: create };
})(window);
