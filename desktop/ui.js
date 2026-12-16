(function () {
    "use strict";

    document.documentElement.classList.add("desktop");

    var player = document.getElementById("player");
    var video = document.getElementById("video");
    var overlay = document.getElementById("overlay");
    var controls = player.querySelector(".player-controls");
    var media = document.createElement("div");
    media.className = "desktop-media-controls";

    function control(id, label, shortcut, action) {
        var button = document.createElement("button");
        button.id = id;
        button.type = "button";
        button.className = "control";
        button.dataset.focus = id;
        button.textContent = label;
        if (shortcut) button.setAttribute("aria-keyshortcuts", shortcut);
        button.addEventListener("click", action);
        media.appendChild(button);
        return button;
    }

    function toggleMute() {
        if (video.muted || video.volume === 0) {
            if (video.volume === 0) video.volume = lastVolume;
            video.muted = false;
        } else {
            video.muted = true;
        }
        updateVolume();
    }

    function toggleFullscreen() {
        var request = document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen();
        request.catch(function () { /* Fullscreen can be unavailable in a browser preview. */ });
    }

    var lastVolume = .7;
    var mute = control("desktop-mute", "Mute", "M", toggleMute);
    var range = document.createElement("input");
    range.type = "range";
    range.min = "0";
    range.max = "100";
    range.step = "1";
    range.className = "desktop-volume";
    range.dataset.focus = "desktop-volume";
    range.setAttribute("aria-label", "Volume");
    range.addEventListener("input", function () {
        video.volume = Number(range.value) / 100;
        video.muted = video.volume === 0;
        updateVolume();
    });
    media.appendChild(range);
    var fullscreen = control("desktop-fullscreen", "Fullscreen", "F", toggleFullscreen);
    controls.appendChild(media);
    var playPause = document.getElementById("pause");
    playPause.setAttribute("aria-keyshortcuts", "K");
    playPause.title = "Play or pause (K)";

    var native = null;
    var onDemand = false;
    var scrubbing = false;
    var timeline = document.createElement("div");
    timeline.className = "desktop-timeline";
    timeline.hidden = true;
    timeline.innerHTML = '<span>0:00</span><input type="range" min="0" step="1" value="0" ' +
        'data-focus="desktop-seek" aria-label="Playback position"><span>0:00</span>';
    controls.prepend(timeline);
    var seek = timeline.querySelector("input");
    var skipBack = control("desktop-rewind", "−15s", "J ArrowLeft", function () { skip(-15); });
    var skipAhead = control("desktop-forward", "+15s", "L ArrowRight", function () { skip(15); });
    playPause.before(skipBack);
    playPause.after(skipAhead);

    function clock(seconds) {
        var minutes = Math.floor(seconds / 60);
        var hours = Math.floor(minutes / 60);
        var part = String(minutes % 60);
        return (hours ? hours + ":" + part.padStart(2, "0") : part) + ":" +
            String(Math.floor(seconds % 60)).padStart(2, "0");
    }

    function updateTimeline() {
        var duration = native ? native.duration : video.duration;
        var available = onDemand && Number.isFinite(duration) && duration > 0;
        timeline.hidden = skipBack.hidden = skipAhead.hidden = !available;
        if (!available) return;
        seek.disabled = skipBack.disabled = skipAhead.disabled = !(native ? native.seekable : video.seekable.length);
        seek.max = String(Math.ceil(duration));
        var current = native ? native.time : video.currentTime;
        if (!scrubbing) seek.value = String(Math.floor(current));
        var elapsed = scrubbing ? Number(seek.value) : current;
        var position = clock(elapsed);
        var total = clock(duration);
        timeline.firstElementChild.textContent = position;
        timeline.lastElementChild.textContent = total;
        seek.setAttribute("aria-valuetext", position + " of " + total);
        seek.style.setProperty("--played", Math.min(100, 100 * elapsed / duration) + "%");
    }

    function seekTo(time) {
        if (timeline.hidden || seek.disabled) return;
        time = Math.max(0, Math.min(native ? native.duration : video.duration, time));
        if (native) {
            cancelScan();
            native.resume = 0;
            native.target = time;
            native.time = time;
            native.send("seek", time);
        } else {
            video.currentTime = time;
        }
        updateTimeline();
        player.dispatchEvent(new Event("mousemove"));
    }

    function skip(seconds) {
        seekTo((native ? native.time : video.currentTime) + seconds);
    }

    seek.addEventListener("input", function () { scrubbing = true; updateTimeline(); });
    seek.addEventListener("change", function () {
        scrubbing = false;
        seekTo(Number(seek.value));
    });
    seek.addEventListener("pointercancel", function () { scrubbing = false; updateTimeline(); });
    ["loadedmetadata", "durationchange", "timeupdate", "progress", "emptied"].forEach(function (name) {
        video.addEventListener(name, function () { if (!native) updateTimeline(); });
    });

    var hls = null;
    var saveSettings;
    var tracks = document.createElement("dialog");
    tracks.className = "desktop-tracks";
    tracks.setAttribute("aria-labelledby", "tracks-heading");
    tracks.innerHTML = '<header><h2 id="tracks-heading">Audio &amp; subtitles</h2>' +
        '<button type="button" class="control" aria-label="Close">×</button></header>' +
        '<label>Audio<select></select></label><label>Subtitles<select></select></label>' +
        '<label><input type="checkbox" checked> Subtitle background</label>';
    player.appendChild(tracks);
    var [audio, captions] = tracks.querySelectorAll("select");
    var background = tracks.querySelector("input");
    const restart = control("desktop-start-over", "Start over", "", () => {
        seekTo(0);
        if (native?.ready) window.OndaWatch.save(native.channel, 0, native.duration, false, native.delays);
    });
    restart.hidden = true;
    skipAhead.after(restart);
    const timing = document.createElement("section");
    timing.className = "subtitle-timing";
    timing.hidden = true;
    timing.innerHTML = '<header>Subtitle timing <output>0.0 s</output></header>' +
        '<div><button>Earlier −0.1 s</button><button>Later +0.1 s</button></div>' +
        '<div><button>Auto-sync</button><button>Reset</button><button hidden>Undo</button></div>' +
        '<small role="status"></small>';
    tracks.append(timing);
    const [earlier, later, auto, reset, undo] = timing.querySelectorAll("button");
    const feedback = timing.querySelector("small");
    const delay = () => native.delays[native.timedTrack] || 0;
    let scan, serial = 0;
    function cancelScan(message = "") {
        if (scan) {
            native.send("survey", 0);
            scan = null;
            auto.textContent = "Auto-sync";
        }
        feedback.textContent = message;
    }
    function adjust(value, message, manual = true) {
        cancelScan(message);
        if (manual) undo.hidden = true;
        const ms = Math.max(-30000, Math.min(30000, value));
        native.delays[native.timedTrack] = ms;
        native.send("delay", ms);
        timing.querySelector("output").textContent = (ms > 0 ? "+" : "") + (ms / 1000).toFixed(1) + " s";
        earlier.disabled = ms <= -30000;
        later.disabled = ms >= 30000;
        reset.disabled = !ms;
    }
    earlier.onclick = () => adjust(delay() - 100);
    later.onclick = () => adjust(delay() + 100);
    reset.onclick = () => adjust(0);
    auto.onclick = () => {
        if (scan) return cancelScan();
        if (video.paused || native.paused) return cancelScan("Play the video to match subtitles.");
        undo.hidden = true;
        scan = { id: ++serial, start: native.time, readings: [] };
        auto.textContent = "Cancel";
        feedback.textContent = "Matching 30 seconds of dialogue…";
        native.send("survey", serial);
    };
    function analyze(state) {
        if (scan.id === state.survey) scan.readings.push(...state.readings);
        const seconds = Math.floor(native.time - scan.start);
        if (seconds < 31) {
            feedback.textContent = "Matching dialogue… " + Math.max(0, 30 - seconds) + " s left";
            return;
        }
        const diff = window.OndaWatch.matchDelay(scan.readings);
        if (diff == null || Math.abs(delay() + diff) > 30000)
            return cancelScan("No clear match. Try a scene with more dialogue.");
        if (!diff) return cancelScan("Already in sync.");
        const before = delay();
        adjust(before + diff, "Timing adjusted. Check the next few lines.", false);
        undo.hidden = false;
        undo.onclick = () => adjust(before);
    }

    function saveProgress(done = false) {
        if (!native?.channel?.watch || !native.ready || native.resume || native.target != null ||
            !native.duration || (!done && native.time < 1)) return;
        window.OndaWatch.save(native.channel, native.time, native.duration, done, native.delays);
        native.savedAt = native.time;
    }
    window.addEventListener("beforeunload", () => saveProgress());
    var tracksButton = control("desktop-tracks", "Audio & CC", "", function () {
        updateTracks();
        tracks.showModal();
    });
    media.prepend(tracksButton);
    tracks.querySelector("button").onclick = function () { tracks.close(); };
    tracks.addEventListener("keydown", function (event) { event.stopPropagation(); });
    tracks.addEventListener("close", function () {
        if (scan) cancelScan();
        player.dispatchEvent(new Event("mousemove"));
    });

    function captionTracks() {
        return Array.from(video.textTracks).filter(function (track) {
            return track.kind === "captions" || track.kind === "subtitles";
        });
    }

    function options(select, list, selected, off) {
        // Native playback can report the same tracks repeatedly while the picker is open.
        if (off && !select.length) select.add(new Option("Off", "-1"));
        list.forEach(function (track, index) {
            var name = track.name || track.label || track.lang || track.language || "Track " + (index + 1);
            var value = native ? track.id : String(index);
            var row = index + Number(off);
            var option = select.options[row];
            if (!option || option.value !== value || option.text !== name) select[row] = new Option(name, value);
        });
        if (select.length > list.length + Number(off)) select.length = list.length + Number(off);
        if (select.value !== String(selected)) select.value = String(selected);
    }

    function updateTracks() {
        timing.hidden = !onDemand || !native || native.subtitleId === "-1" || !native.subtitles.length;
        if (onDemand && native && native.timedTrack !== native.subtitleId) {
            native.timedTrack = native.subtitleId;
            adjust(delay());
        }
        var useAudio = hls && hls.audioTracks.length;
        var useSubs = hls && hls.subtitleTracks.length;
        var voices = native ? native.audio : useAudio ? hls.audioTracks : Array.from(video.audioTracks || []);
        var subs = native ? native.subtitles : useSubs ? hls.subtitleTracks : captionTracks();
        audio.parentNode.hidden = voices.length < 2;
        captions.parentNode.hidden = background.parentNode.hidden = !subs.length;
        tracksButton.hidden = voices.length < 2 && !subs.length;
        if (!audio.parentNode.hidden) {
            var active = useAudio ? hls.audioTrack : voices.findIndex(function (track) { return track.enabled; });
            options(audio, voices, native ? (native.audioId ?? voices[0].id) : Math.max(0, active), false);
        }
        if (subs.length) {
            var visible = useSubs ? hls.subtitleTrack : subs.findIndex(function (track) { return track.mode === "showing"; });
            options(captions, subs, native ? native.subtitleId : visible, true);
        }
    }

    audio.onchange = function () {
        if (native) {
            cancelScan();
            native.audioId = audio.value;
            native.send("audio", audio.value);
            return;
        }
        var index = Number(audio.value);
        if (hls && hls.audioTracks.length) hls.audioTrack = index;
        else Array.from(video.audioTracks).forEach(function (track, i) { track.enabled = i === index; });
    };
    captions.onchange = function () {
        if (native) {
            native.subtitleId = captions.value;
            native.send("subtitle", captions.value);
            updateTracks();
            return;
        }
        var index = Number(captions.value);
        if (hls && hls.subtitleTracks.length) hls.subtitleTrack = index;
        else captionTracks().forEach(function (track, i) { track.mode = i === index ? "showing" : "disabled"; });
    };
    background.onchange = function () {
        video.classList.toggle("clear-captions", !background.checked);
        if (native) {
            cancelScan();
            native.timedTrack = null;
            native.send("background", background.checked);
        }
        if (saveSettings) saveSettings();
    };
    [video.audioTracks, video.textTracks].forEach(function (list) {
        if (list) ["addtrack", "removetrack", "change"].forEach(function (name) {
            list.addEventListener(name, updateTracks);
        });
    });

    var pip = control("desktop-pip", "Mini player", "", async function () {
        try {
            if (document.pictureInPictureElement) await document.exitPictureInPicture();
            else await video.requestPictureInPicture();
        } catch (_) {
            pip.hidden = true;
        }
    });
    fullscreen.before(pip);
    pip.title = "Picture-in-picture";
    function updatePip() {
        pip.hidden = !document.pictureInPictureEnabled || !video.videoWidth || !video.requestPictureInPicture;
        pip.textContent = document.pictureInPictureElement ? "Exit mini player" : "Mini player";
    }
    ["loadedmetadata", "resize", "enterpictureinpicture", "leavepictureinpicture", "emptied"].forEach(function (name) {
        video.addEventListener(name, updatePip);
    });

    function nativeSettings() {
        return { volume: video.muted ? 0 : video.volume, background: background.checked };
    }

    window.OndaDesktopPlayer = {
        configure: function (enabled, persist) {
            background.checked = enabled !== false;
            video.classList.toggle("clear-captions", !background.checked);
            saveSettings = persist;
        },
        get subtitleBackground() { return background.checked; },
        nativeSettings: nativeSettings,
        open: function (channel, send) {
            const last = channel.watch && window.OndaWatch.find(channel.id);
            native = send ? { send: send, volume: nativeSettings().volume, time: 0, channel,
                resume: last && !last.done ? last.time : 0, savedAt: 0, delays: { ...last?.delays },
                audio: [], subtitles: [], subtitleId: "-1", timedTrack: "-1" } : null;
            scrubbing = false;
            onDemand = Boolean(channel.onDemand);
            updateTimeline();
            updateTracks();
        },
        ready: function () { if (native) native.ready = true; },
        paused: function (paused) {
            if (!native) return;
            native.paused = paused;
            if (paused) { cancelScan(); saveProgress(); }
        },
        ended: function () {
            cancelScan();
            saveProgress(true);
            restart.hidden = true;
            if (native) native.ready = false;
        },
        updateNative: function (state) {
            if (!native) return;
            if (state.time != null) native.time = Math.max(0, state.time);
            if (state.duration != null) native.duration = state.duration;
            if (state.seekable != null) native.seekable = state.seekable;
            if (onDemand && native.ready && state.time != null) {
                if (native.target != null && Math.abs(native.target - native.time) < 2) native.target = null;
                if (native.resume && native.seekable && native.duration > 0) {
                    if (native.resume < native.duration * .95) {
                        native.target = native.resume;
                        native.send("seek", native.resume);
                    }
                    native.resume = 0;
                }
                restart.hidden = !native.seekable || !native.duration;
                if (Math.abs(native.time - native.savedAt) >= 15) saveProgress();
                if (scan && state.audioId !== native.audioId) cancelScan();
                if (scan) analyze(state);
            }
            if (state.delayFailed) cancelScan("This track couldn't be adjusted.");
            updateTimeline();
            if (state.audio) native.audio = state.audio.filter(function (track) { return track.id !== "-1"; });
            if (state.subtitles) native.subtitles = state.subtitles.filter(function (track) { return track.id !== "-1"; });
            if (state.audioId != null) native.audioId = state.audioId;
            if (state.subtitleId != null) native.subtitleId = state.subtitleId;
            if (state.audio || state.subtitles || state.audioId != null || state.subtitleId != null) updateTracks();
        },
        attachHls: function (engine) {
            hls = engine;
            ["MANIFEST_PARSED", "AUDIO_TRACKS_UPDATED", "AUDIO_TRACK_SWITCHED", "SUBTITLE_TRACKS_UPDATED",
                "SUBTITLE_TRACK_SWITCH"].forEach(function (event) { hls.on(window.Hls.Events[event], updateTracks); });
        },
        retrying: function (attempt, max) {
            cancelScan();
            if (native) native.timedTrack = null;
            hls = null;
            var status = document.querySelector("#player-status strong");
            if (status) status.textContent = "Reconnecting… " + attempt + " of " + max;
        },
        close: function () {
            cancelScan();
            saveProgress();
            restart.hidden = true;
            native = null;
            hls = null;
            onDemand = scrubbing = false;
            if (tracks.open) tracks.close();
            if (document.pictureInPictureElement === video) document.exitPictureInPicture().catch(function () {});
            updateTimeline();
            updateTracks();
        }
    };
    updatePip();
    updateTimeline();
    updateTracks();

    function updateVolume() {
        if (video.volume > 0) lastVolume = video.volume;
        var silent = video.muted || video.volume === 0;
        var volume = silent ? 0 : video.volume;
        if (native && native.volume !== volume) {
            native.volume = volume;
            native.send("volume", volume);
        }
        mute.textContent = silent ? "Unmute" : "Mute";
        mute.title = mute.textContent + " (M)";
        mute.dataset.active = String(silent);
        range.value = String(Math.round(video.volume * 100));
    }

    function updateFullscreen() {
        var active = Boolean(document.fullscreenElement);
        fullscreen.textContent = active ? "Exit fullscreen" : "Fullscreen";
        fullscreen.title = fullscreen.textContent + " (F)";
        fullscreen.dataset.active = String(active);
    }

    video.addEventListener("volumechange", updateVolume);
    document.addEventListener("fullscreenchange", updateFullscreen);
    updateVolume();
    updateFullscreen();

    if (!document.fullscreenEnabled) fullscreen.hidden = true;
    new MutationObserver(function () {
        if (player.hidden && document.fullscreenElement) document.exitFullscreen().catch(function () {});
    }).observe(player, { attributes: true, attributeFilter: ["hidden"] });

    document.addEventListener("keydown", function (event) {
        if (player.hidden || !overlay.hidden || event.defaultPrevented || event.repeat ||
            event.ctrlKey || event.metaKey || event.altKey ||
            (event.target.closest && event.target.closest("input:not([type=range]), select, textarea, [contenteditable]"))) return;
        if (event.target.type === "range" && event.key.startsWith("Arrow")) return;
        if (onDemand && !timeline.hidden && ["ArrowLeft", "ArrowRight", "j", "J", "l", "L"].includes(event.key)) {
            event.preventDefault();
            skip(event.key === "ArrowLeft" || event.key.toLowerCase() === "j" ? -15 : 15);
        } else if (event.key === "m" || event.key === "M") {
            event.preventDefault();
            mute.click();
        } else if (document.fullscreenEnabled && (event.key === "f" || event.key === "F")) {
            event.preventDefault();
            fullscreen.click();
        }
    });
})();
