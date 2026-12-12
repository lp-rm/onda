(function () {
    "use strict";

    var STORE = "onda-live-tv-v1";
    var desktop = document.documentElement.classList.contains("desktop");
    var device = desktop ? "this PC" : "this TV";
    var PAGE_SIZE = 60;
    var tabs = [
        { id: "live", label: "Live TV", symbol: "◉" },
        { id: "search", label: "Search", symbol: "⌕" },
        { id: "favorites", label: "Favorites", symbol: "♡" },
        { id: "playlists", label: "Playlists", symbol: "▤" }
    ];
    var elements = {};
    ["library", "navigation", "screen", "add-playlist", "player", "player-chrome", "video", "avplay",
        "player-name", "player-current", "player-status", "player-back", "player-favorite", "player-guide",
        "player-channels", "previous", "next", "pause", "overlay", "dialog", "toast"].forEach(function (id) {
        elements[id] = document.getElementById(id);
    });
    var data = window.OndaData;
    var stored = readStore();
    var playlists = stored.playlists;
    var favorites = new Set(stored.favorites);
    var remembered = new Set(playlists.map(function (playlist) { return playlist.id; }));
    var guides = Object.create(null);
    var channels = [];
    var numbers = Object.create(null);
    var owners = Object.create(null);
    var recent = [];
    var tab = "live";
    var playlistScope = null;
    var groupScope = null;
    var limit = PAGE_SIZE;
    var query = "";
    var queryTimer;
    var toastTimer;
    var modal = null;
    var tuned = null;
    var tuningList = [];
    var playerReturnFocus = null;
    var playerState = "idle";
    var playerError = "";
    var controlTimer;
    var chromeVisible = true;
    var browserPreview = !window.webapis && !window.PalmSystem && !/webos|netcast/i.test(navigator.userAgent);

    var playback = window.OndaPlayback.create({
        video: elements.video,
        object: elements.avplay,
        onState: function (status) {
            playerState = status;
            if (status !== "error") playerError = "";
            renderPlayerStatus();
        },
        onError: function (message) {
            playerState = "error";
            playerError = message;
            renderPlayerStatus();
        }
    });

    function readStore() {
        try {
            var saved = desktop ? (window.ondaDesktopStore && window.ondaDesktopStore.read()) : localStorage.getItem(STORE);
            var state = JSON.parse(saved || "null") || {};
            return {
                favorites: Array.isArray(state.favorites) ? state.favorites : [],
                playlists: Array.isArray(state.playlists) ? state.playlists.filter(function (playlist) {
                    return playlist && playlist.id && Array.isArray(playlist.channels);
                }) : []
            };
        } catch (error) {
            return { favorites: [], playlists: [] };
        }
    }

    function persist() {
        try {
            var saved = JSON.stringify({
                favorites: Array.from(favorites),
                playlists: playlists.filter(function (playlist) { return remembered.has(playlist.id); })
            });
            if (desktop) window.ondaDesktopStore.write(saved);
            else localStorage.setItem(STORE, saved);
            return true;
        } catch (error) {
            notify(desktop ? "This PC could not save your changes." : "This TV could not save your changes.");
            return false;
        }
    }

    function node(tag, className, text) {
        var item = document.createElement(tag);
        if (className) item.className = className;
        if (text !== undefined) item.textContent = text;
        return item;
    }

    function button(label, className, key, action, description) {
        var item = node("button", className || "button", label);
        item.type = "button";
        if (key) item.dataset.focus = key;
        if (action) item.addEventListener("click", action);
        if (description) item.setAttribute("aria-label", description);
        return item;
    }

    function notify(message) {
        clearTimeout(toastTimer);
        elements.toast.textContent = message;
        elements.toast.hidden = false;
        toastTimer = setTimeout(function () { elements.toast.hidden = true; }, 3500);
    }

    function userMessage(error, fallback) {
        var message = error && typeof error.message === "string" && !/(https?:\/\/|password=|username=)/i.test(error.message)
            ? error.message : fallback;
        return desktop ? message.replace(/the TV app/g, "Onda Live").replace(/This TV/g, "This PC") : message;
    }

    function refreshIndex() {
        channels = [];
        numbers = Object.create(null);
        owners = Object.create(null);
        playlists.forEach(function (playlist) {
            playlist.channels.forEach(function (channel) {
                channels.push(channel);
                numbers[channel.id] = channels.length;
                owners[channel.id] = playlist;
            });
        });
    }

    function layer() {
        return modal ? elements.dialog : tuned ? elements["player-chrome"] : elements.library;
    }

    function focusables() {
        return Array.prototype.filter.call(layer().querySelectorAll("[data-focus]"), function (item) {
            return !item.disabled && item.getClientRects().length > 0;
        });
    }

    function focusKey() {
        return document.activeElement && document.activeElement.dataset.focus;
    }

    function focusItem(item) {
        if (!item) return false;
        item.focus();
        var container = item.parentElement;
        while (container && container !== document.body) {
            if (container.classList.contains("scroll-zone")) {
                var bounds = container.getBoundingClientRect();
                var rect = item.getBoundingClientRect();
                var padding = 8;
                if (rect.top < bounds.top + padding) container.scrollTop -= bounds.top + padding - rect.top;
                else if (rect.bottom > bounds.bottom - padding) container.scrollTop += rect.bottom - bounds.bottom + padding;
                if (rect.left < bounds.left + padding) container.scrollLeft -= bounds.left + padding - rect.left;
                else if (rect.right > bounds.right - padding) container.scrollLeft += rect.right - bounds.right + padding;
            }
            container = container.parentElement;
        }
        return true;
    }

    function restoreFocus(key, fallback) {
        var all = focusables();
        var wanted = all.find(function (item) { return item.dataset.focus === key; });
        if (!wanted && fallback) wanted = all.find(function (item) { return item.dataset.focus === fallback; });
        return focusItem(wanted || all[0]);
    }

    function moveFocus(direction) {
        var all = focusables();
        var active = document.activeElement;
        if (all.indexOf(active) === -1) {
            focusItem(all[0]);
            return;
        }
        var origin = active.getBoundingClientRect();
        var vertical = direction === "up" || direction === "down";
        var multiplier = direction === "up" || direction === "left" ? -1 : 1;
        var axis = vertical ? "top" : "left";
        var end = vertical ? "bottom" : "right";
        var cross = vertical ? "left" : "top";
        var crossEnd = vertical ? "right" : "bottom";
        var position = (origin[axis] + origin[end]) / 2;
        var best = null;
        var bestScore = Infinity;
        all.forEach(function (item) {
            if (item === active) return;
            var rect = item.getBoundingClientRect();
            var distance = ((rect[axis] + rect[end]) / 2 - position) * multiplier;
            if (distance < 2) return;
            var gap = Math.max(0, rect[cross] - origin[crossEnd], origin[cross] - rect[crossEnd]);
            var offset = Math.abs(rect[cross] + rect[crossEnd] - origin[cross] - origin[crossEnd]) / 2;
            var score = distance + gap * 4 + offset * .2 + (gap > 0 ? 48 : 0);
            if (score < bestScore) {
                best = item;
                bestScore = score;
            }
        });
        focusItem(best);
    }

    function pageHeader(title, description) {
        var header = node("header", "page-head");
        header.appendChild(node("h1", "", title));
        if (description) header.appendChild(node("p", "", description));
        return header;
    }

    function sectionHeader(title, count) {
        var header = node("header", "section-head");
        header.appendChild(node("h2", "", title));
        header.appendChild(node("span", "", count + (count === 1 ? " channel" : " channels")));
        return header;
    }

    function emptyMessage(title, message, actionLabel, action) {
        var empty = node("div", "empty");
        empty.appendChild(node("h2", "", title));
        empty.appendChild(node("p", "", message));
        if (actionLabel) empty.appendChild(button(actionLabel, "button primary", "empty-action", action));
        return empty;
    }

    function findPlaylist(id) {
        return playlists.find(function (playlist) { return playlist.id === id; });
    }

    function ownerOf(channel) {
        return owners[channel.id];
    }

    function programmesFor(channel) {
        var owner = ownerOf(channel);
        var guide = owner && guides[owner.id];
        return (guide && guide.programmes[channel.id]) || [];
    }

    function nowAndNext(channel, now) {
        var result = { current: null, next: null };
        var programmes = programmesFor(channel);
        for (var i = 0; i < programmes.length; i += 1) {
            var item = programmes[i];
            if (item.start <= now && item.end > now && !result.current) result.current = item;
            if (item.start > now) {
                result.next = item;
                break;
            }
        }
        return result;
    }

    function visibleChannels() {
        var source = tab === "live" && playlistScope ? findPlaylist(playlistScope) : null;
        var list = source ? source.channels : channels;
        if (tab === "favorites") return list.filter(function (channel) { return favorites.has(channel.id); });
        if (tab === "live" && groupScope !== null) {
            return list.filter(function (channel) { return channel.group === groupScope; });
        }
        if (tab === "search") return data.searchChannels(list, query, numbers);
        return list;
    }

    function setTab(id) {
        tab = id;
        playlistScope = null;
        groupScope = null;
        limit = PAGE_SIZE;
        elements.screen.scrollTop = 0;
        renderLibrary(id === "search" ? "search-field" : "nav-" + id);
    }

    function renderLibrary(wantedFocus) {
        elements.navigation.textContent = "";
        tabs.forEach(function (entry) {
            var tabButton = button("", "nav-button", "nav-" + entry.id, function () { setTab(entry.id); });
            var symbol = node("span", "", entry.symbol);
            symbol.setAttribute("aria-hidden", "true");
            tabButton.appendChild(symbol);
            tabButton.appendChild(document.createTextNode(entry.label));
            if (tab === entry.id) tabButton.setAttribute("aria-current", "page");
            elements.navigation.appendChild(tabButton);
        });

        var screen = elements.screen;
        var oldScroll = screen.scrollTop;
        screen.textContent = "";
        if (tab === "live") renderLive(screen);
        else if (tab === "search") renderSearch(screen);
        else if (tab === "favorites") renderFavorites(screen);
        else renderPlaylists(screen);
        screen.scrollTop = oldScroll;
        if (!modal && !tuned && (!desktop || wantedFocus)) restoreFocus(wantedFocus, "nav-" + tab);
    }

    function renderLive(screen) {
        var playlist = playlistScope && findPlaylist(playlistScope);
        var source = playlist ? playlist.channels : channels;
        var visible = visibleChannels();
        var last = recent.find(function (channel) {
            return !playlist || owners[channel.id] === playlist;
        });
        var featured = last || source[0];
        var hero = node("section", featured ? "hero" : "hero hero-empty");
        var content = node("div", "hero-inner");
        if (featured) {
            content.appendChild(node("div", "hero-eyebrow", last ? "Last watched" : "From your lineup"));
            content.appendChild(node("h1", "", featured.name));
            var detail = node("p", "");
            detail.dataset.programme = featured.id;
            detail.dataset.fallback = featured.group || "Live TV";
            content.appendChild(detail);
            content.appendChild(button("▶  Watch channel", "button primary", "hero-watch", function () {
                tune(featured, source);
            }));
        } else {
            content.appendChild(node("h1", "", "Live TV"));
            content.appendChild(node("p", "", "Connect your TV provider or import an M3U playlist to start watching."));
            content.appendChild(button("＋  Add playlist", "button primary", "hero-add", openImport));
        }
        hero.appendChild(content);
        screen.appendChild(hero);
        if (!featured) return;

        if (playlist) {
            var scope = node("div", "scope");
            scope.appendChild(node("p", "", playlist.name));
            scope.appendChild(button("Show all playlists", "button", "clear-scope", function () { setTab("live"); }));
            screen.appendChild(scope);
        }
        screen.appendChild(sectionHeader("Channels", visible.length));
        var groups = Array.from(new Set(source.map(function (channel) {
            return channel.group;
        }).filter(Boolean)));
        if (groups.length > 1) {
            var rail = node("div", "groups scroll-zone");
            rail.setAttribute("aria-label", "Channel groups");
            [null].concat(groups).forEach(function (group, index) {
                var groupButton = button(group || "All channels", "group", "group-" + index, function () {
                    groupScope = group;
                    limit = PAGE_SIZE;
                    renderLibrary("group-" + index);
                });
                groupButton.setAttribute("aria-pressed", String(groupScope === group));
                rail.appendChild(groupButton);
            });
            screen.appendChild(rail);
        }
        renderChannelList(screen, visible, "live", false);
        refreshProgrammeLabels();
    }

    function renderSearch(screen) {
        screen.appendChild(pageHeader("Search channels"));
        var label = node("label", "search-label", "Channel name, group or number");
        label.htmlFor = "search-field";
        screen.appendChild(label);
        var input = node("input", "search-field");
        input.id = "search-field";
        input.dataset.focus = "search-field";
        input.autocomplete = "off";
        input.type = "search";
        input.value = query;
        input.addEventListener("input", function () {
            query = input.value;
            limit = PAGE_SIZE;
            clearTimeout(queryTimer);
            queryTimer = setTimeout(renderSearchResults, 100);
        });
        screen.appendChild(input);
        var results = node("section");
        results.id = "search-results";
        screen.appendChild(results);
        renderSearchResults();
    }

    function renderSearchResults() {
        var results = document.getElementById("search-results");
        if (!results) return;
        var visible = visibleChannels();
        results.textContent = "";
        results.appendChild(sectionHeader(query.trim() ? "Results" : "All channels", visible.length));
        if (visible.length) renderChannelList(results, visible, "search", false);
        else if (!channels.length) results.appendChild(emptyMessage("No channels yet", "Add a playlist to search its channels.", "Add playlist", openImport));
        else results.appendChild(emptyMessage("No matches", "Try a different channel name, group or number."));
    }

    function renderFavorites(screen) {
        var saved = visibleChannels();
        screen.appendChild(pageHeader("Favorites", saved.length ? null : "Save channels to find them here."));
        if (saved.length) renderChannelList(screen, saved, "favorites", false);
        else screen.appendChild(emptyMessage("No saved channels", "Select the heart beside a channel to save it.", "Browse channels", function () { setTab("live"); }));
    }

    function renderPlaylists(screen) {
        screen.appendChild(pageHeader("Playlists"));
        if (!playlists.length) {
            screen.appendChild(emptyMessage("No playlists yet", "You can connect with Xtream Codes or use an M3U link or file.", "Add playlist", openImport));
            return;
        }
        playlists.forEach(function (playlist) {
            var card = node("article", "playlist-card");
            var guide = guides[playlist.id];
            var count = playlist.channels.length;
            card.appendChild(node("h2", "", playlist.name));
            var detail = count + (count === 1 ? " channel" : " channels");
            if (remembered.has(playlist.id)) detail += " · Remembered on " + device;
            if (guide && guide.loading) detail += " · Loading program guide…";
            else if (guide && Object.keys(guide.programmes).length) detail += " · Program guide available";
            card.appendChild(node("p", "", detail));
            var actions = node("div", "card-actions");
            actions.appendChild(button("Browse channels", "button primary", "browse-" + playlist.id, function () {
                tab = "live";
                playlistScope = playlist.id;
                groupScope = null;
                limit = PAGE_SIZE;
                elements.screen.scrollTop = 0;
                renderLibrary("hero-watch");
            }));
            actions.appendChild(button("Guide settings", "button", "guide-" + playlist.id, function () { openGuideSettings(playlist); }));
            actions.appendChild(button("Remove", "button", "remove-" + playlist.id, function () { openRemove(playlist); }));
            card.appendChild(actions);
            screen.appendChild(card);
        });
    }

    function renderChannelList(host, list, prefix, switcher) {
        var rows = node("div", switcher ? "channel-list dialog-channel-list" : "channel-list");
        var capacity = switcher ? modal.limit : limit;
        list.slice(0, capacity).forEach(function (channel) {
            rows.appendChild(channelRow(channel, list, prefix, switcher));
        });
        host.appendChild(rows);
        if (list.length > capacity) {
            host.appendChild(button("Show more channels", "button", prefix + "-more", function () {
                var nextKey = prefix + "-tune-" + list[capacity].id;
                if (switcher) {
                    modal.limit += PAGE_SIZE;
                    renderSwitcher(nextKey);
                } else {
                    limit += PAGE_SIZE;
                    renderLibrary(nextKey);
                }
            }));
        }
        refreshProgrammeLabels(rows);
    }

    function channelRow(channel, list, prefix, switcher) {
        var row = node("div", "channel");
        var play = button("", "channel-tune", prefix + "-tune-" + channel.id, function () {
            if (switcher) closeModal(false);
            tune(channel, switcher ? tuningList : list);
        });
        var number = String(numbers[channel.id] || "");
        play.appendChild(node("span", "channel-number", number.length === 1 ? "0" + number : number));
        play.appendChild(channelLogo(channel));
        var copy = node("span", "channel-copy");
        copy.appendChild(node("strong", "", channel.name));
        var metadata = node("small", "", channel.group || "Live TV");
        metadata.dataset.programme = channel.id;
        metadata.dataset.fallback = channel.group || "Live TV";
        copy.appendChild(metadata);
        play.appendChild(copy);
        if (tuned && tuned.id === channel.id) play.setAttribute("aria-current", "true");
        row.appendChild(play);

        var actions = node("div", "channel-actions");
        if (!switcher && programmesFor(channel).length) {
            actions.appendChild(button("◷", "button icon-button", prefix + "-guide-" + channel.id, function () {
                openSchedule(channel);
            }, "Program guide for " + channel.name));
        }
        var saved = favorites.has(channel.id);
        var save = button(saved ? "♥" : "♡", "button icon-button", prefix + "-save-" + channel.id, function () {
            toggleFavorite(channel, save.dataset.focus);
        }, (saved ? "Remove " : "Save ") + channel.name + (saved ? " from favorites" : " to favorites"));
        save.setAttribute("aria-pressed", String(saved));
        actions.appendChild(save);
        row.appendChild(actions);
        return row;
    }

    function channelLogo(channel) {
        var logo = node("span", "logo");
        logo.dataset.color = String(channel.name.charCodeAt(0) % 5);
        logo.setAttribute("aria-hidden", "true");
        var initials = node("span", "", channel.name.trim().split(/\s+/).slice(0, 2).map(function (word) {
            return word.charAt(0).toUpperCase();
        }).join(""));
        logo.appendChild(initials);
        if (/^https?:\/\//i.test(channel.logo || "")) {
            var image = node("img");
            image.alt = "";
            image.hidden = true;
            image.referrerPolicy = "no-referrer";
            image.addEventListener("load", function () {
                image.hidden = false;
                initials.hidden = true;
            });
            image.src = channel.logo;
            logo.appendChild(image);
        }
        return logo;
    }

    function refreshProgrammeLabels(scope) {
        var now = Date.now();
        Array.prototype.forEach.call((scope || elements.screen).querySelectorAll("[data-programme]"), function (label) {
            var id = label.dataset.programme;
            var channel = channels[numbers[id] - 1];
            if (!channel) return;
            var entries = nowAndNext(channel, now);
            label.classList.toggle("programme-current", !!entries.current);
            label.textContent = entries.current ? "Now · " + entries.current.title
                : entries.next ? "Next · " + entries.next.title : label.dataset.fallback;
        });
    }

    function toggleFavorite(channel, key) {
        var switcher = modal && modal.kind === "switcher" ? modal : null;
        var scroll = switcher && elements.dialog.querySelector(".dialog-scroll").scrollTop;
        if (!favorites.has(channel.id)) {
            favorites.add(channel.id);
            persist();
            if (tuned) refreshPlayer();
            else renderLibrary(key);
            if (switcher) renderSwitcher(key, scroll);
            return;
        }

        var operation = setModal("remove-favorite");
        operation.returning = key;
        operation.switcher = switcher;
        operation.switcherScroll = scroll;
        var content = drawDialog("Remove from Favorites?", false);
        content.appendChild(node("p", "dialog-subtitle", channel.name));
        var actions = node("div", "dialog-actions");
        actions.appendChild(button("Cancel", "button", "cancel-favorite", function () { closeModal(); }));
        actions.appendChild(button("Remove", "button primary", "remove-favorite", function () {
            if (tab === "favorites" && (!tuned || playerReturnFocus === "favorites-tune-" + channel.id)) {
                var saved = visibleChannels();
                var index = saved.indexOf(channel);
                var neighbor = saved[index + 1] || saved[index - 1];
                if (tuned) playerReturnFocus = neighbor ? "favorites-tune-" + neighbor.id : "empty-action";
                else operation.returning = neighbor ? "favorites-save-" + neighbor.id : "empty-action";
            }
            favorites.delete(channel.id);
            persist();
            if (tuned) refreshPlayer();
            else renderLibrary();
            closeModal();
        }));
        content.appendChild(actions);
        restoreFocus("cancel-favorite");
    }

    function setModal(kind) {
        var returning = modal ? modal.returning : focusKey();
        modal = { kind: kind, returning: returning };
        clearTimeout(controlTimer);
        elements.overlay.hidden = false;
        if (desktop) elements.library.inert = elements.player.inert = true;
        return modal;
    }

    function closeModal(restore) {
        if (!modal || modal.working) return;
        var returning = modal.returning;
        if (modal.switcher) {
            var scroll = modal.switcherScroll;
            modal = modal.switcher;
            renderSwitcher(returning, scroll);
            return;
        }
        modal = null;
        elements.overlay.hidden = true;
        if (desktop) elements.library.inert = elements.player.inert = false;
        elements.dialog.textContent = "";
        if (tuned) revealControls();
        if (restore !== false) restoreFocus(returning, tuned ? "player-back" : "nav-" + tab);
    }

    function drawDialog(title, wide) {
        var dial = elements.dialog;
        dial.className = wide ? "dialog dialog-wide" : "dialog";
        dial.textContent = "";
        var head = node("header", "dialog-head");
        var heading = node("h2", "", title);
        heading.id = "dialog-title";
        head.appendChild(heading);
        var close = button("×", "control icon-button", "dialog-close", function () { closeModal(); }, "Close");
        close.disabled = !!modal.working;
        head.appendChild(close);
        dial.appendChild(head);
        var body = node("div", "dialog-scroll scroll-zone");
        dial.appendChild(body);
        return body;
    }

    function field(id, label, type, value, placeholder, update) {
        var wrapper = node("div", "field");
        var textLabel = node("label", "", label);
        textLabel.htmlFor = id;
        wrapper.appendChild(textLabel);
        var input = node("input");
        input.type = type;
        input.id = id;
        input.dataset.focus = id;
        input.autocomplete = "off";
        input.autocapitalize = "none";
        input.spellcheck = false;
        input.disabled = !!modal.working;
        input.value = value;
        if (placeholder) input.placeholder = placeholder;
        input.addEventListener("input", function () { update(input.value); });
        wrapper.appendChild(input);
        return wrapper;
    }

    function openImport() {
        var operation = setModal("import");
        operation.mode = "xtream";
        operation.values = { server: "", username: "", password: "", url: "", name: "" };
        operation.remember = false;
        renderImport("mode-xtream");
    }

    function renderImport(wantedFocus) {
        var operation = modal;
        var isXtream = operation.mode === "xtream";
        var inputs = operation.values;
        var host = drawDialog("Add a playlist", false);
        var modeBar = node("div", "import-tabs");
        modeBar.setAttribute("role", desktop ? "group" : "tablist");
        if (desktop) modeBar.setAttribute("aria-label", "Playlist source");
        ["xtream", "m3u"].forEach(function (mode) {
            var choice = button(mode === "xtream" ? "Xtream Codes" : "M3U", "button", "mode-" + mode, function () {
                operation.mode = mode;
                operation.error = "";
                renderImport("mode-" + mode);
            });
            if (!desktop) choice.setAttribute("role", "tab");
            choice.setAttribute(desktop ? "aria-pressed" : "aria-selected", String(operation.mode === mode));
            choice.disabled = !!operation.working;
            modeBar.appendChild(choice);
        });
        host.appendChild(modeBar);
        host.appendChild(node("p", "dialog-subtitle", isXtream
            ? "Enter the login details from your TV provider."
            : "Paste an M3U link or choose a playlist file."));
        var form = node("form");
        form.noValidate = true;
        host.appendChild(form);
        var error = node("p", "error", operation.error || "");
        error.setAttribute("role", "status");
        error.hidden = !operation.error;

        function addField(key, title, type, placeholder) {
            form.appendChild(field("import-" + key, title, type, inputs[key], placeholder, function (value) {
                inputs[key] = value;
                operation.error = "";
                error.hidden = true;
                submit.disabled = !canImport(operation);
            }));
        }

        if (isXtream) {
            addField("server", "Server URL", "url", "https://tv.example.com:8443");
            addField("username", "Username", "text");
            addField("password", "Password", "password");
        } else {
            addField("url", "Playlist URL", "url", "https://…");
            addField("name", "Playlist name (optional)", "text");
        }
        var remember = node("label", "checkbox");
        var mark = node("input");
        mark.type = "checkbox";
        mark.dataset.focus = "remember";
        mark.checked = operation.remember;
        mark.disabled = !!operation.working;
        mark.addEventListener("change", function () { operation.remember = mark.checked; });
        remember.appendChild(mark);
        remember.appendChild(document.createTextNode("Remember on " + device));
        form.appendChild(remember);
        form.appendChild(error);

        var actions = node("div", "dialog-actions");
        var actionText = isXtream ? "Connect" : "Import playlist";
        if (operation.working) actionText = operation.readingFile ? "Reading file…" : isXtream ? "Connecting…" : "Importing…";
        var submit = button(actionText, "button primary", "submit-import");
        submit.type = "submit";
        submit.disabled = !canImport(operation);
        form.addEventListener("submit", function (event) {
            event.preventDefault();
            if (!canImport(operation)) return;
            runImport(operation, function () {
                return isXtream
                    ? data.importXtream(inputs.server, inputs.username, inputs.password)
                    : data.importM3u(inputs.url, inputs.name);
            });
        });
        actions.appendChild(submit);
        if (!isXtream) {
            var file = node("input");
            file.type = "file";
            file.accept = ".m3u,.m3u8,audio/mpegurl,application/vnd.apple.mpegurl";
            file.hidden = true;
            file.addEventListener("change", function () {
                if (!file.files || !file.files[0]) return;
                var selected = file.files[0];
                operation.readingFile = true;
                runImport(operation, function () { return data.importFile(selected); });
            });
            var chooser = button("Choose an M3U file", "button", "choose-file", function () { file.click(); });
            chooser.disabled = !!operation.working;
            actions.appendChild(chooser);
            actions.appendChild(file);
        }
        form.appendChild(actions);
        if (operation.working) form.setAttribute("aria-busy", "true");
        restoreFocus(wantedFocus, "mode-" + operation.mode);
    }

    function canImport(operation) {
        var inputs = operation.values;
        return !operation.working && (operation.mode === "xtream"
            ? !!(inputs.server.trim() && inputs.username.trim() && inputs.password)
            : !!inputs.url.trim());
    }

    function runImport(operation, request) {
        operation.working = true;
        operation.error = "";
        renderImport();
        Promise.resolve().then(request).then(function (playlist) {
            operation.working = false;
            var index = playlists.findIndex(function (existing) { return existing.id === playlist.id; });
            if (index === -1) playlists.push(playlist);
            else playlists[index] = playlist;
            if (operation.remember) remembered.add(playlist.id);
            else remembered.delete(playlist.id);
            var saved = persist();
            refreshIndex();
            closeModal(false);
            setTab("live");
            restoreFocus("hero-watch");
            notify(playlist.name + " is ready." + (!saved && operation.remember ?
                (desktop ? " This PC could not remember it." : " This TV could not remember it.") : ""));
            if (playlist.guideUrl) refreshGuide(playlist);
        }, function (failure) {
            operation.working = false;
            operation.readingFile = false;
            operation.error = userMessage(failure, "Could not add the playlist. Check the details and try again.");
            renderImport(operation.mode === "xtream" ? "import-server" : "import-url");
        });
    }

    function openRemove(playlist) {
        setModal("remove");
        var content = drawDialog("Remove playlist", false);
        content.appendChild(node("p", "dialog-subtitle", "Remove " + playlist.name + " and its channels from " + device + "?"));
        var actions = node("div", "dialog-actions");
        actions.appendChild(button("Cancel", "button", "cancel-remove", function () { closeModal(); }));
        actions.appendChild(button("Remove playlist", "button primary", "confirm-remove", function () {
            var removed = new Set(playlist.channels.map(function (channel) { return channel.id; }));
            playlists = playlists.filter(function (existing) { return existing.id !== playlist.id; });
            recent = recent.filter(function (channel) { return !removed.has(channel.id); });
            removed.forEach(function (id) { favorites.delete(id); });
            if (playlistScope === playlist.id) {
                playlistScope = null;
                groupScope = null;
            }
            delete guides[playlist.id];
            remembered.delete(playlist.id);
            persist();
            refreshIndex();
            closeModal(false);
            renderLibrary("nav-playlists");
        }));
        content.appendChild(actions);
        restoreFocus("cancel-remove");
    }

    function openGuideSettings(playlist) {
        var operation = setModal("guide-settings");
        operation.playlist = playlist;
        operation.url = "";
        renderGuideSettings("guide-url");
    }

    function renderGuideSettings(wantedFocus) {
        var operation = modal;
        var playlist = operation.playlist;
        var guide = guides[playlist.id];
        var content = drawDialog("Guide settings", false);
        content.appendChild(node("p", "dialog-subtitle", playlist.name));
        var form = node("form");
        form.noValidate = true;
        var apply = button("Save guide", "button primary", "save-guide");
        apply.type = "submit";
        apply.disabled = !operation.url.trim();
        form.appendChild(field("guide-url", "XMLTV URL", "url", operation.url, "https://…/guide.xml", function (value) {
            operation.url = value;
            apply.disabled = !value.trim();
        }));
        form.appendChild(node("p", "dialog-subtitle", playlist.guideUrl
            ? "A guide source is configured. Add a new URL to replace it."
            : "Set a program guide URL from your TV provider."));
        if (guide && guide.loading) form.appendChild(node("p", "dialog-subtitle", "Loading program guide…"));
        if (guide && guide.error) form.appendChild(node("p", "error", guide.error));
        var controls = node("div", "dialog-actions");
        controls.appendChild(apply);
        if (playlist.guideUrl) {
            var refresh = button("Refresh guide", "button", "refresh-guide", function () { refreshGuide(playlist); });
            refresh.disabled = !!(guide && guide.loading);
            controls.appendChild(refresh);
        }
        form.addEventListener("submit", function (event) {
            event.preventDefault();
            if (!operation.url.trim()) return;
            var updated = Object.assign({}, playlist, { guideUrl: operation.url.trim() });
            playlists = playlists.map(function (entry) { return entry.id === updated.id ? updated : entry; });
            operation.playlist = updated;
            operation.url = "";
            persist();
            refreshIndex();
            refreshGuide(updated);
        });
        form.appendChild(controls);
        content.appendChild(form);
        restoreFocus(wantedFocus, "guide-url");
    }

    function refreshGuide(playlist) {
        var current = guides[playlist.id];
        var request = { programmes: current ? current.programmes : {}, loading: true, error: "" };
        guides[playlist.id] = request;
        renderGuideChange(playlist.id, false);
        Promise.resolve().then(function () { return data.loadGuide(playlist); }).then(function (result) {
            if (guides[playlist.id] !== request) return;
            request.programmes = result || {};
            request.loading = false;
            renderGuideChange(playlist.id, true);
        }, function (failure) {
            if (guides[playlist.id] !== request) return;
            request.loading = false;
            request.error = userMessage(failure, "Could not load the program guide.");
            renderGuideChange(playlist.id, false);
        });
    }

    function renderGuideChange(id, updated) {
        var key = focusKey();
        if (tuned) refreshPlayer();
        if (!tuned && tab === "playlists") renderLibrary(key);
        else if (!tuned && updated && tab !== "search") renderLibrary(key);
        else if (!tuned && updated) {
            renderSearchResults();
            if (!modal) restoreFocus(key, "search-field");
        }
        if (modal && modal.kind === "guide-settings" && modal.playlist.id === id) renderGuideSettings(key);
        if (modal && modal.kind === "schedule" && ownerOf(modal.channel) && ownerOf(modal.channel).id === id) renderSchedule(key);
    }

    function openSchedule(channel) {
        setModal("schedule").channel = channel;
        renderSchedule("schedule-first");
    }

    function renderSchedule(wantedFocus) {
        var channel = modal.channel;
        var playlist = ownerOf(channel);
        var guide = playlist && guides[playlist.id];
        var content = drawDialog("Program guide", true);
        content.appendChild(node("p", "dialog-subtitle", channel.name));
        var now = Date.now();
        var entries = programmesFor(channel).filter(function (item) { return item.end > now; });
        var selection = nowAndNext(channel, now);
        var controls = node("div", "dialog-actions");
        if (playlist) controls.appendChild(button("Guide settings", "button", "schedule-settings", function () { openGuideSettings(playlist); }));
        content.appendChild(controls);
        if (guide && guide.loading) content.appendChild(node("p", "dialog-subtitle", "Loading program guide…"));
        if (guide && guide.error) content.appendChild(node("p", "error", guide.error));
        if (!entries.length && !(guide && guide.loading)) {
            content.appendChild(emptyMessage("No upcoming programs", "Add or refresh an XMLTV source in Guide settings."));
        }
        var previousDay = "";
        entries.forEach(function (item, index) {
            var start = new Date(item.start);
            var end = new Date(item.end);
            var day = new Date(Math.max(item.start, now)).toLocaleDateString(undefined, { weekday: "long", month: "short", day: "numeric" });
            if (day !== previousDay) {
                content.appendChild(node("h3", "show-day", day));
                previousDay = day;
            }
            var nowPlaying = item === selection.current;
            var card = node("article", nowPlaying ? "show-card show-now" : "show-card");
            card.tabIndex = 0;
            card.dataset.focus = index ? "schedule-" + item.start : "schedule-first";
            var time = start.toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" }) + " – " +
                end.toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" });
            var status = nowPlaying ? "On now · " : item === selection.next ? "Up next · " : "";
            card.appendChild(node("span", "", status + time));
            card.appendChild(node("h3", "", item.title));
            if (item.description) card.appendChild(node("p", "", item.description));
            content.appendChild(card);
        });
        restoreFocus(wantedFocus, "schedule-settings");
    }

    function openSwitcher() {
        var operation = setModal("switcher");
        operation.query = "";
        operation.limit = PAGE_SIZE;
        renderSwitcher("switch-tune-" + tuned.id);
    }

    function renderSwitcher(wantedFocus, scroll) {
        var operation = modal;
        var host = drawDialog("Switch channel", true);
        var search = field("switch-search", "Search channels", "search", operation.query, "", function (value) {
            operation.query = value;
            operation.limit = PAGE_SIZE;
            renderSwitcherResults();
        });
        host.appendChild(search);
        var results = node("div");
        results.id = "switch-results";
        host.appendChild(results);
        renderSwitcherResults();
        if (scroll) host.scrollTop = scroll;
        restoreFocus(wantedFocus, "switch-search");
    }

    function renderSwitcherResults() {
        var results = document.getElementById("switch-results");
        var list = data.searchChannels(tuningList, modal.query);
        results.textContent = "";
        if (list.length) renderChannelList(results, list, "switch", true);
        else results.appendChild(emptyMessage("No matching channels", "Try a different channel name or group."));
    }

    function tune(channel, queue) {
        if (!tuned) playerReturnFocus = focusKey();
        var previousChannel = tuned;
        tuned = channel;
        tuningList = queue.length ? queue : channels;
        recent = [channel].concat(recent.filter(function (entry) { return entry.id !== channel.id; })).slice(0, 8);
        elements.library.hidden = true;
        elements.player.hidden = false;
        playerState = "loading";
        playerError = "";
        refreshPlayer();
        renderPlayerStatus();
        revealControls();
        restoreFocus(previousChannel ? focusKey() : "player-channels", "player-channels");
        playback.play(channel);
    }

    function closePlayer() {
        if (!tuned) return;
        clearTimeout(controlTimer);
        tuned = null;
        tuningList = [];
        playback.stop();
        elements.player.hidden = true;
        elements.library.hidden = false;
        renderLibrary(playerReturnFocus);
        playerReturnFocus = null;
    }

    function tuningIndex() {
        return tuned ? tuningList.findIndex(function (channel) { return channel.id === tuned.id; }) : -1;
    }

    function adjacentChannel(offset) {
        var index = tuningIndex();
        var channel = index < 0 ? null : tuningList[index + offset];
        if (channel) tune(channel, tuningList);
    }

    function refreshPlayer() {
        if (!tuned) return;
        var entries = nowAndNext(tuned, Date.now());
        var description = [];
        if (entries.current) description.push("Now · " + entries.current.title);
        if (entries.next) description.push("Next · " + entries.next.title);
        elements["player-name"].textContent = tuned.name;
        elements["player-current"].textContent = description.length ? description.join("   |   ") : (tuned.group || "");
        var saved = favorites.has(tuned.id);
        elements["player-favorite"].textContent = saved ? "♥ Saved" : "♡ Save";
        elements["player-favorite"].setAttribute("aria-pressed", String(saved));
        var index = tuningIndex();
        elements.previous.disabled = index < 1;
        elements.next.disabled = index < 0 || index >= tuningList.length - 1;
    }

    function renderPlayerStatus() {
        if (!tuned) return;
        var before = focusKey();
        var status = elements["player-status"];
        status.textContent = "";
        elements.pause.textContent = playerState === "paused" ? "Play" : "Pause";
        elements.pause.disabled = playerState !== "playing" && playerState !== "paused";
        if (playerState === "loading") {
            status.appendChild(node("strong", "", "Tuning in…"));
            revealControls();
        } else if (playerState === "error") {
            status.appendChild(node("strong", "", "Channel unavailable"));
            status.appendChild(node("p", "", playerError || "Try opening this channel again or switch to another one."));
            status.appendChild(button("Try again", "button primary", "retry-play", function () { tune(tuned, tuningList); }));
            revealControls();
            if (!modal && (!before || before === "retry-play" || before === "pause")) restoreFocus("retry-play");
        } else if (playerState === "playing" && chromeVisible && !modal) {
            revealControls();
        }
    }

    function revealControls() {
        if (!tuned) return;
        clearTimeout(controlTimer);
        chromeVisible = true;
        elements.player.classList.remove("controls-hidden");
        if (playerState === "playing" && !modal) {
            controlTimer = setTimeout(function () {
                var focused = document.activeElement;
                if (desktop && elements["player-chrome"].contains(focused) && focused.matches(":focus-visible")) return;
                chromeVisible = false;
                elements.player.classList.add("controls-hidden");
            }, 5250);
        }
    }

    function togglePlayback() {
        if (!tuned || modal) return;
        revealControls();
        if (playerState === "playing") playback.pause();
        else if (playerState === "paused") playback.resume();
        else if (playerState === "error") tune(tuned, tuningList);
    }

    function confirmExit() {
        setModal("exit");
        var content = drawDialog("Exit Onda Live?", false);
        var actions = node("div", "dialog-actions");
        actions.appendChild(button("Keep watching", "button primary", "cancel-exit", function () { closeModal(); }));
        actions.appendChild(button("Exit", "button", "confirm-exit", function () {
            window.tizen.application.getCurrentApplication().exit();
        }));
        content.appendChild(actions);
        restoreFocus("cancel-exit");
    }

    function handleBack() {
        if (modal) {
            closeModal();
            return true;
        }
        if (tuned) {
            closePlayer();
            return true;
        }
        if (tab !== "live" || playlistScope || groupScope !== null) {
            setTab("live");
            return true;
        }
        if (!browserPreview && window.tizen && window.tizen.application) {
            confirmExit();
            return true;
        }
        if (!browserPreview && window.webOS && typeof window.webOS.platformBack === "function") {
            window.webOS.platformBack();
            return true;
        }
        return false;
    }

    function routeKey(event) {
        if (desktop) {
            routeDesktopKey(event);
            return;
        }
        var code = event.keyCode;
        var key = event.key;
        var input = event.target.tagName === "INPUT";
        var editing = input && event.target.type !== "checkbox";
        var direction = { 37: "left", 38: "up", 39: "right", 40: "down" }[code] ||
            { ArrowLeft: "left", ArrowUp: "up", ArrowRight: "right", ArrowDown: "down" }[key];
        var enter = code === 13 || key === "Enter";
        var back = code === 461 || code === 10009 || code === 27 || key === "Escape" ||
            key === "GoBack" || key === "BrowserBack" || (!editing && code === 8);
        if (editing && window.PalmSystem && window.webOS && window.webOS.keyboard &&
            window.webOS.keyboard.isShowing()) return;
        if (back) {
            if (handleBack()) event.preventDefault();
            return;
        }
        if (tuned && !modal && (code === 10252 || key === "MediaPlayPause")) {
            event.preventDefault();
            togglePlayback();
            return;
        }
        if (tuned && !modal && (code === 427 || code === 428 || key === "ChannelUp" || key === "ChannelDown")) {
            event.preventDefault();
            adjacentChannel(code === 427 || key === "ChannelUp" ? 1 : -1);
            return;
        }
        if (tuned && !modal && (direction || enter) && !chromeVisible) {
            event.preventDefault();
            revealControls();
            restoreFocus(focusKey(), "player-channels");
            return;
        }
        if (direction && !(editing && (direction === "left" || direction === "right"))) {
            event.preventDefault();
            if (tuned) revealControls();
            moveFocus(direction);
        } else if (enter && !editing) {
            var focused = document.activeElement;
            if (focused && (focused.tagName === "BUTTON" || (input && event.target.type === "checkbox"))) {
                event.preventDefault();
                focused.click();
            }
        } else if ((code === 9 || key === "Tab") && (modal || tuned)) {
            if (tuned) revealControls();
            var sequence = focusables();
            if (sequence.length) {
                event.preventDefault();
                var position = sequence.indexOf(document.activeElement);
                var advance = event.shiftKey ? -1 : 1;
                focusItem(sequence[(position + advance + sequence.length) % sequence.length]);
            }
        }
    }

    function routeDesktopKey(event) {
        if (event.defaultPrevented || event.altKey || event.ctrlKey || event.metaKey) return;
        var key = event.key;
        if (key === "Escape" || key === "BrowserBack") {
            if (key === "Escape" && !modal && document.fullscreenElement) return;
            if (handleBack()) event.preventDefault();
            return;
        }
        if (key === "Tab" && modal) {
            var sequence = focusables();
            if (!sequence.length) return;
            var active = document.activeElement;
            var edge = event.shiftKey ? sequence[0] : sequence[sequence.length - 1];
            if (active === edge || sequence.indexOf(active) === -1) {
                event.preventDefault();
                focusItem(event.shiftKey ? sequence[sequence.length - 1] : sequence[0]);
            }
            return;
        }
        var target = event.target;
        var editable = target.closest && target.closest("input, select, textarea, [contenteditable]");
        if (!tuned || modal || event.repeat || editable) return;
        var activatesControl = target.closest && target.closest("button, a");
        if (key === "MediaPlayPause" || /^(k|K)$/.test(key) ||
            (key === " " && !activatesControl)) {
            event.preventDefault();
            togglePlayback();
        } else if (key === "ChannelUp" || key === "ChannelDown") {
            event.preventDefault();
            adjacentChannel(key === "ChannelUp" ? 1 : -1);
        }
    }

    elements["add-playlist"].addEventListener("click", openImport);
    elements["player-back"].addEventListener("click", closePlayer);
    elements.previous.addEventListener("click", function () { adjacentChannel(-1); });
    elements.next.addEventListener("click", function () { adjacentChannel(1); });
    elements.pause.addEventListener("click", togglePlayback);
    elements["player-favorite"].addEventListener("click", function () { toggleFavorite(tuned, "player-favorite"); revealControls(); });
    elements["player-guide"].addEventListener("click", function () { openSchedule(tuned); });
    elements["player-channels"].addEventListener("click", openSwitcher);
    elements.overlay.addEventListener("click", function (event) { if (event.target === elements.overlay) closeModal(); });
    elements.player.addEventListener("mousemove", function () { if (!modal) revealControls(); });
    elements.player.addEventListener("click", function () { if (!modal) revealControls(); });
    if (desktop) elements.player.addEventListener("focusin", function () { if (!modal) revealControls(); });
    document.addEventListener("keydown", routeKey);
    if (window.tizen && window.tizen.tvinputdevice) {
        ["MediaPlayPause", "ChannelUp", "ChannelDown"].forEach(function (key) {
            try { window.tizen.tvinputdevice.registerKey(key); } catch (error) { /* Optional remote button. */ }
        });
    }
    window.addEventListener("pagehide", function () { if (tuned) playback.stop(); });
    setInterval(function () {
        if (tuned) refreshPlayer();
        else refreshProgrammeLabels();
        if (modal && modal.kind === "switcher") refreshProgrammeLabels(elements.dialog);
        if (modal && modal.kind === "schedule") renderSchedule(focusKey());
    }, 30000);
    refreshIndex();
    renderLibrary(desktop ? null : "nav-live");
    playlists.filter(function (playlist) { return !!playlist.guideUrl; }).forEach(refreshGuide);
})();
