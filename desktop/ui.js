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
        button.setAttribute("aria-keyshortcuts", shortcut);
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

    function updateVolume() {
        if (video.volume > 0) lastVolume = video.volume;
        var silent = video.muted || video.volume === 0;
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
            (event.target.closest && event.target.closest("input, select, textarea, [contenteditable]"))) return;
        if (event.key === "m" || event.key === "M") {
            event.preventDefault();
            mute.click();
        } else if (document.fullscreenEnabled && (event.key === "f" || event.key === "F")) {
            event.preventDefault();
            fullscreen.click();
        }
    });
})();
