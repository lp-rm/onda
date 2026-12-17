(function (tv) {
    'use strict';
    var av = window.webapis && window.webapis.avplay;
    var scan, canAnalyze, goLive;
    var queuedCues = new Set();

    function clearCues() {
        queuedCues.forEach(function (timer) { clearTimeout(timer); });
        queuedCues.clear();
        clearTimeout(hideTimer);
        caption.hidden = true;
    }
    var ui, stream, timeline, position, duration, tracks, restart, rewind, forward, caption;
    var time = 0, length = 0, savedAt = 0, target, seekTimer, hideTimer, delays, currentText, original;
    var background = localStorage.getItem('onda-caption-background') !== 'off';

    function clock(ms) {
        var seconds = Math.max(0, Math.floor(ms / 1000));
        return Math.floor(seconds / 3600) + ':' + ('0' + Math.floor(seconds / 60) % 60).slice(-2) + ':' + ('0' + seconds % 60).slice(-2);
    }
    function save(done) {
        if (!stream || !stream.watch || !length) return;
        window.OndaWatch.save(stream, time / 1000, length / 1000, done, delays);
        savedAt = time;
    }
    function render() {
        var value = target == null ? time : target;
        position.textContent = clock(value);
        duration.textContent = clock(length);
        timeline.style.setProperty('--played', (length ? Math.min(100, value * 100 / length) : 0) + '%');
        timeline.setAttribute('aria-valuenow', String(value));
        timeline.setAttribute('aria-valuemax', String(length));
        timeline.setAttribute('aria-valuetext', clock(value));
    }
    function seek(ms) {
        if (!stream || !length) return;
        clearTimeout(seekTimer);
        target = null;
        var item = stream;
        var next = Math.max(0, Math.min(ms, length));
        function failed() { if (item === stream) ui.notify('This stream does not support seeking.'); }
        try {
            av.seekTo(next, function () {
                if (stream !== item) return;
                time = next;
                clearCues();
                save(false);
                render();
            }, failed);
        } catch (_) { failed(); }
    }
    function step(delta) {
        target = Math.max(0, Math.min(length, (target == null ? time : target) + delta));
        render();
        ui.reveal();
        clearTimeout(seekTimer);
        seekTimer = setTimeout(function () { seek(target); }, 240);
    }
    function option(host, label, key, action, selected) {
        var b = ui.button((selected ? '✓  ' : '') + label, 'button quality-option', key, action);
        b.setAttribute('aria-pressed', String(!!selected));
        host.appendChild(b);
    }
    function stopScan() {
        if (scan) clearInterval(scan.timer);
        scan = null;
    }
    function spectrum(bands) {
        if (!scan || !bands || bands.length < 19) return;
        var level = 0;
        for (var i = 14; i <= 18; i++) level += Math.abs(bands[i]);
        scan.samples.push([performance.now() - scan.start, 0, level * 100]);
    }
    function timing() {
        var host = ui.drawDialog('Subtitle timing', false);
        document.getElementById('overlay').classList.add('sync-open');
        ui.hide();
        var text = ui.node('h2', 'timing');
        var key = String(currentText);
        var delay = delays[key] || 0;
        original = delay;
        var feedback = ui.node('p', 'dialog-subtitle');
        function update(next) {
            stopScan();
            if (auto) auto.textContent = 'Auto-sync';
            feedback.textContent = '';
            var value = Math.max(-30000, Math.min(30000, next));
            // Delay app-drawn cues locally. Only the decoder can supply a cue early.
            if (value < 0 || delay < 0) {
                try { av.setSubtitlePosition(Math.min(0, value)); }
                catch (_) { ui.notify('The TV cannot advance this subtitle track.'); return; }
            }
            clearCues();
            delay = value;
            delays[key] = value;
            save(false);
            renderDelay();
        }
        function renderDelay() { text.textContent = (delay > 0 ? '+' : '') + (delay / 1000).toFixed(1) + ' s'; }
        host.appendChild(text);
        renderDelay();
        option(host, 'Earlier  −0.1 s', 'earlier', function () { update(delay - 100); });
        option(host, 'Later  +0.1 s', 'later', function () { update(delay + 100); });
        if (canAnalyze) {
            var auto = ui.button('Auto-sync', 'button quality-option', 'auto-sync', function () {
                if (scan) { stopScan(); auto.textContent = 'Auto-sync'; feedback.textContent = ''; return; }
                if (av.getState() !== 'PLAYING') { feedback.textContent = 'Resume playback to match dialogue.'; return; }
                auto.textContent = 'Cancel';
                feedback.textContent = 'Matching 30 seconds of dialogue…';
                scan = { start: performance.now(), time: time, samples: [] };
                scan.timer = setInterval(function () {
                    if (!ui.modal() || !host.isConnected) { stopScan(); return; }
                    var elapsed = performance.now() - scan.start;
                    if (Math.abs(time - scan.time - elapsed) > 2000 || elapsed >= 30500) {
                        var diff = elapsed >= 30500 && Math.abs(time - scan.time - elapsed) <= 2000 ?
                            window.OndaWatch.matchDelay(scan.samples) : null;
                        stopScan();
                        auto.textContent = 'Auto-sync';
                        if (diff == null || Math.abs(delay + diff) > 30000) feedback.textContent = 'No clear match. Try a scene with more dialogue.';
                        else if (!diff) feedback.textContent = 'Already in sync.';
                        else { original = delay; update(delay + diff); }
                    } else feedback.textContent = 'Matching dialogue… ' + Math.ceil((30500 - elapsed) / 1000) + ' s left';
                }, 500);
            });
            host.appendChild(auto);
        }
        option(host, 'Undo', 'undo-delay', function () { update(original); });
        option(host, 'Reset', 'reset-delay', function () { update(0); });
        host.appendChild(feedback);
        host.appendChild(ui.node('p', 'dialog-subtitle', 'Timing support depends on the TV and subtitle format.'));
        ui.focus('earlier');
    }
    function showTracks() {
        var available, active;
        try { available = av.getTotalTrackInfo(); active = av.getCurrentStreamInfo(); }
        catch (_) { ui.notify('Tracks are available once playback starts.'); return; }
        ui.setModal('tracks');
        var host = ui.drawDialog('Audio & subtitles', false);
        if (currentText != null && stream.onDemand) option(host, 'Subtitle timing', 'timing', timing);
        ['AUDIO', 'TEXT'].forEach(function (type) {
            var items = available.filter(function (t) { return t.type === type; });
            if (!items.length) return;
            var audio = type === 'AUDIO';
            host.appendChild(ui.node('h3', '', audio ? 'Audio' : 'Subtitles'));
            if (!audio) option(host, 'Off', 'sub-off', function () {
                currentText = null;
                clearCues();
                ui.closeModal();
            }, currentText == null);
            items.forEach(function (track) {
                var info = {};
                try { info = JSON.parse(track.extra_info || '{}'); } catch (_) { /* Language unavailable. */ }
                var name = info.track_lang || info.language || info.lang || 'Track';
                var selected = audio ? active.some(function (a) { return a.type === type && a.index === track.index; }) :
                    currentText === track.index;
                option(host, name + ' · ' + (track.index + 1), type + track.index, function () {
                    try {
                        av.setSelectTrack(type, track.index);
                        if (!audio) {
                            currentText = track.index;
                            clearCues();
                            try { av.setSubtitlePosition(Math.min(0, delays[currentText] || 0)); }
                            catch (_) { if (delays[currentText] < 0) ui.notify('The TV cannot advance this subtitle track.'); }
                        }
                        ui.closeModal();
                    } catch (_) { ui.notify('The TV cannot select that track. Try again during playback.'); }
                }, selected);
            });
            if (!audio) option(host, 'Subtitle background ' + (background ? 'on' : 'off'), 'sub-bg', function () {
                background = !background;
                caption.classList.toggle('boxed', background);
                localStorage.setItem('onda-caption-background', background ? 'on' : 'off');
                ui.closeModal();
            });
        });
        var button = host.querySelector('button');
        if (button) button.focus();
        else ui.focus('dialog-close');
    }
    function setupTimeline() {
        try { length = Math.max(0, av.getDuration()) || 0; } catch (_) { length = 0; }
        if (!length) return;
        timeline.hidden = restart.hidden = rewind.hidden = forward.hidden = false;
        var record = window.OndaWatch.find(stream.id);
        if (record && !record.done && record.time > 0) seek(record.time * 1000);
        render();
    }
    function setup(helpers) {
        ui = helpers;
        var controls = document.querySelector('.player-controls');
        var row = controls.lastElementChild;
        timeline = ui.button('', 'tv-timeline', 'timeline', function () { ui.focus('pause'); });
        timeline.setAttribute('role', 'slider');
        timeline.setAttribute('aria-label', 'Playback position');
        timeline.setAttribute('aria-valuemin', '0');
        position = ui.node('span');
        duration = ui.node('span');
        timeline.append(position, ui.node('span', 'tv-line'), duration);
        controls.prepend(timeline);
        tracks = ui.button('Audio & CC', 'control', 'tracks', showTracks);
        restart = ui.button('Start over', 'control', 'restart', function () { seek(0); });
        rewind = ui.button('−5s', 'control', 'minus-five', function () { step(-5000); });
        forward = ui.button('+5s', 'control', 'plus-five', function () { step(5000); });
        goLive = ui.button('Go live', 'control', 'go-live', ui.live);
        row.append(rewind, forward, restart, tracks, goLive);
        caption = ui.node('div', 'tv-caption');
        caption.classList.toggle('boxed', background);
        document.getElementById('player').appendChild(caption);
        clear();
    }
    function clear() {
        stopScan();
        if (canAnalyze) try { av.unsetSoundAnalysisListener(); } catch (_) { /* Already released. */ }
        canAnalyze = false;
        clearTimeout(seekTimer);
        clearCues();
        if (time > 0) save(false);
        stream = null;
        time = length = savedAt = 0;
        target = currentText = null;
        timeline.hidden = restart.hidden = rewind.hidden = forward.hidden = tracks.hidden = goLive.hidden = true;
        document.querySelector('.player-on-air').textContent = 'Live TV';
    }
    tv.player = {
        setup: setup, clear: clear,
        timeShift: function () {
            goLive.hidden = false;
            document.querySelector('.player-on-air').textContent = 'Time shift';
        },
        open: function (item) {
            stream = item;
            if (item.onDemand && av.setSoundAnalysisListener) {
                try { av.setSoundAnalysisListener(spectrum); canAnalyze = true; } catch (_) { /* Unsupported model. */ }
            }
            var record = item.watch && window.OndaWatch.find(item.id);
            delays = Object.assign({}, record && record.delays);
            try { av.setSilentSubtitle(true); } catch (_) { /* Legacy TV. */ }
        },
        prepared: function () {
            if (!stream) return;
            if (stream.onDemand) setupTimeline();
            try {
                var all = av.getTotalTrackInfo();
                tracks.hidden = !all.some(function (t) { return t.type === 'TEXT' || t.type === 'AUDIO'; });
            } catch (_) { tracks.hidden = false; }
        },
        progress: function (ms) {
            if (!stream || !stream.onDemand) return;
            time = Number(ms);
            if (!length) { setupTimeline(); return; }
            if (Math.abs(time - savedAt) >= 15000) save(false);
            render();
        },
        ended: function () {
            time = length;
            save(true);
            stream = null;
            if (ui.modal()) ui.closeModal(false);
            document.getElementById('player-back').click();
        },
        cue: function (ms, text) {
            if (currentText == null) return;
            function show() {
                clearTimeout(hideTimer);
                caption.hidden = !text;
                if (!text) return;
                if (scan && Number(ms) > 0) {
                    var start = performance.now() - scan.start;
                    scan.samples.push([start, start + Number(ms), -1]);
                }
                caption.textContent = String(text).replace(/<br\s*\/?>/gi, '\n').replace(/<[^>]*>/g, '');
                hideTimer = setTimeout(function () { caption.hidden = true; }, Number(ms) || 3000);
            }
            var delay = delays[currentText];
            if (delay > 0) {
                var timer = setTimeout(function () { queuedCues.delete(timer); show(); }, delay);
                queuedCues.add(timer);
            } else show();
        },
        key: function (event, key) {
            if (timeline.hidden) return false;
            var onBar = event.target === timeline;
            if (event.keyCode === 412 || event.keyCode === 417) step(event.keyCode === 417 ? 5000 : -5000);
            else if (key === 'ArrowUp') {
                if (onBar) { if (!event.repeat) ui.hide(); }
                else if (event.target.parentElement === timeline.nextElementSibling) { ui.focus('timeline'); ui.reveal(); }
                else return false;
            } else if (onBar && key === 'ArrowDown') ui.focus('pause');
            else if (onBar && (key === 'ArrowLeft' || key === 'ArrowRight')) step(key === 'ArrowRight' ? 5000 : -5000);
            else return false;
            event.preventDefault();
            return true;
        }
    };
})(window.OndaSamsung);
