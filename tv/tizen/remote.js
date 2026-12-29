(function (tv) {
    'use strict';
    var ui;
    tv.demo = { id: 'onda-demo', name: 'Onda demo', channels: [
        { id: 'onda-demo:live', name: 'Live test feed', group: 'Demo live',
            url: 'https://demo.unified-streaming.com/k8s/live/scte35.isml/.m3u8' },
        { id: 'onda-demo:animation', name: 'Big Buck Bunny', group: 'Demo clips',
            url: 'https://storage.googleapis.com/exoplayer-test-media-0/BigBuckBunny_320x180.mp4' },
        { id: 'onda-demo:hls', name: 'HLS audio and captions', group: 'Demo clips',
            url: 'https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8' }
    ] };
    tv.setup = function (helpers) {
        ui = helpers;
        var controls = document.querySelector('.player-controls');
        var first = controls.firstElementChild;
        var back = document.getElementById('player-back');
        back.classList.remove('icon-button');
        first.prepend(back);
        first.append(document.querySelector('[data-focus="stream-quality"]'), document.getElementById('player-channels'));
        tv.player.setup(ui);
        controls.prepend(document.querySelector('.player-header'));
        document.getElementById('player-guide').textContent = 'Schedule';
        document.querySelector('.brand-mark').appendChild(ui.icon('brand'));
        document.querySelector('.brand').appendChild(ui.node('span', 'brand-live', 'LIVE'));
        document.getElementById('add-playlist').hidden = true;
    };

    tv.liveTools = function (bar, pick, search, update) {
        var title = ui.node('div', 'page-title');
        title.append(ui.node('h1', '', 'Live TV'), ui.node('p'));
        var label = ui.node('span');
        var action = ui.button('', 'button', 'live-search', function () {
            var dialog = ui.setModal('live-search');
            var body = ui.drawDialog('Search channels', false);
            var input = search.cloneNode();
            input.value = search.value;
            var actions = ui.node('div', 'dialog-actions');
            function apply(value) {
                search.value = value.trim();
                label.textContent = search.value ? 'Edit search' : 'Search';
                ui.closeModal();
                update();
            }
            actions.append(ui.button('Search', 'button primary', 'submit-search', function () { apply(input.value); }),
                ui.button('Clear', 'button', 'clear-search', function () { apply(''); }));
            body.append(input, actions);
            dialog.key = function (event, key) {
                if (event.target !== input || key !== 'Enter') return false;
                event.preventDefault();
                apply(input.value);
                return true;
            };
            ui.focus('channel-query');
        });
        search.dataset.focus = 'channel-query';
        search.className = 'search-field';
        label.textContent = search.value ? 'Edit search' : 'Search';
        action.append(ui.icon('search'), label);
        bar.append(title, pick, action);
    };

    // Rail, toolbar and channel rows have distinct D-pad paths, even when the grid is scrolled.
    tv.move = function (active, direction, all, focus) {
        var rail = active.closest('.rail');
        var page = document.getElementById('screen');
        var top = page.querySelector('.live-tools, .page-head');
        var grid = page.querySelector('.channel-list');
        var current = document.querySelector('.nav-button[aria-current=page]');
        var row = active.closest('.channel');
        if (rail) {
            var nav = all.filter(function (el) { return rail.contains(el); });
            var index = nav.indexOf(active);
            if (direction === 'right') {
                var next = grid ? grid.querySelector('.channel-tune') : page.querySelector('.football-match');
                if (!next) next = all.find(function (el) { return page.contains(el); });
                if (next) focus(next);
            } else if (direction !== 'left') focus(nav[index + (direction === 'up' ? -1 : 1)]);
            return true;
        }
        if (!page.contains(active)) return false;
        if (top && top.contains(active)) {
            var tools = all.filter(function (el) { return top.contains(el); });
            var at = tools.indexOf(active);
            if (direction === 'left') return focus(tools[at - 1] || current);
            if (direction === 'right') { focus(tools[at + 1]); return true; }
            if (direction === 'up') return true;
            if (grid) return focus(grid.querySelector('.channel-tune'));
            if (page.dataset.tab === 'football') { focus(page.querySelector('.football-match')); return true; }
        }
        if (active.classList.contains('football-match')) {
            var other = direction === 'left' ? active.previousElementSibling : active.nextElementSibling;
            if (direction === 'left' || direction === 'right') {
                if (other && other.offsetTop === active.offsetTop) focus(other);
                else if (direction === 'left') focus(current);
                return true;
            }
            // League rows have one to three columns. Pick the nearest card in the adjacent row.
            var cards = page.querySelectorAll('.football-match');
            var step = direction === 'up' ? -1 : 1;
            var center = active.offsetLeft + active.offsetWidth / 2;
            var closest, distance = Infinity;
            for (var n = Array.prototype.indexOf.call(cards, active) + step; cards[n]; n += step) {
                var card = cards[n];
                if (card.offsetTop === active.offsetTop) continue;
                if (closest && card.offsetTop !== closest.offsetTop) break;
                var delta = Math.abs(card.offsetLeft + card.offsetWidth / 2 - center);
                if (delta < distance) { closest = card; distance = delta; }
            }
            if (closest) {
                focus(closest);
                if (closest.offsetTop === cards[0].offsetTop) page.scrollTop = 0;
            } else if (step < 0) focus(top.querySelector('[aria-pressed=true]'));
            return true;
        }
        if (!row || !grid) return false;
        var favorites = page.dataset.tab === 'favorites';
        var width = favorites ? 2 : 3;
        var i = Array.prototype.indexOf.call(grid.children, row);
        var heart = active.classList.contains('icon-button');
        var target = i;
        if (direction === 'left') {
            if (heart) return focus(row.firstElementChild);
            if (i % width === 0) return focus(current);
            target--;
        } else if (direction === 'right') {
            if (favorites && !heart) return focus(row.querySelector('.icon-button'));
            if (i % width === width - 1) return true;
            target++;
        } else {
            target += direction === 'up' ? -width : width;
            if (target < 0) return focus(top && top.querySelector('button') || current);
            if (target >= grid.children.length) {
                var more = grid.nextElementSibling;
                if (more) return focus(more);
                target = Math.min(target, grid.children.length - 1);
            }
        }
        var cell = grid.children[target];
        if (cell) focus(cell.querySelector(favorites && (direction === 'left' || heart && direction !== 'right') ?
            '.icon-button' : '.channel-tune'));
        return true;
    };

    // Keep native select menus out of the D-pad focus graph while a TV picker is open.
    function pick(select) {
        ui.setModal('select');
        var list = ui.drawDialog(select.getAttribute('aria-label'), false);
        Array.from(select.options).forEach(function (option, i) {
            var action = ui.button(option.label, 'button quality-option', 'pick-' + i, function () {
                ui.closeModal();
                select.selectedIndex = i;
                select.dispatchEvent(new Event('change'));
            });
            action.setAttribute('aria-pressed', String(i === select.selectedIndex));
            list.appendChild(action);
        });
        ui.focus('pick-' + select.selectedIndex, 'dialog-close');
    }

    tv.key = function (event, modal, tuned, visible) {
        var code = event.keyCode;
        var key = { 13: 'Enter', 37: 'ArrowLeft', 38: 'ArrowUp', 39: 'ArrowRight', 40: 'ArrowDown' }[code] || event.key;
        if (modal && modal.key && modal.key(event, key)) return true;
        if (!modal && event.target.tagName === 'SELECT' && (key === 'Enter' || code === 13)) {
            event.preventDefault();
            pick(event.target);
            return true;
        }
        if (tuned && !modal && (visible || code === 412 || code === 417) && tv.player.key(event, key)) return true;
        return false;
    };

    tv.reorder = function (channels, save) {
        var order = channels.slice(), selected = new Set(), drag = false, offset = 0;
        var dialog = ui.setModal('order'), list;
        function draw(index) {
            var body = ui.drawDialog('Reorder favorites', false);
            var prompt = ui.node('p', 'dialog-subtitle', drag ? 'Move with ↑ ↓. Press OK to place.' :
                selected.size ? selected.size + ' selected · Left to toggle · OK to move to a position' :
                    'OK to pick up · Left to select multiple · Right to save');
            list = ui.node('div', 'order-list scroll-zone');
            order.forEach(function (channel, i) {
                var checked = selected.has(channel);
                var row = ui.button((checked ? '✓  ' : '') + (i + 1) + '    ' + channel.name, 'button quality-option',
                    'move-' + i, function () {
                        offset = list.scrollTop;
                        if (selected.size) position(i);
                        else { drag = !drag; draw(i); }
                    });
                row.dataset.index = i;
                row.setAttribute('aria-pressed', String(checked || drag && index === i));
                list.appendChild(row);
            });
            var actions = ui.node('div', 'dialog-actions');
            actions.append(ui.button('Cancel', 'button', 'order-cancel', function () { ui.closeModal(); }),
                ui.button('Save order', 'button primary', 'order-save', function () {
                    ui.closeModal(false);
                    save(order.map(function (c) { return c.id; }));
                }));
            body.append(prompt, list, actions);
            list.scrollTop = offset;
            ui.focus('move-' + index);
            dialog.key = function (event, key) {
                var code = event.keyCode, i = Number(event.target.dataset.index);
                if ((key === 'Escape' || code === 10009 || code === 27) && (selected.size || drag)) {
                    selected.clear(); drag = false;
                    offset = list.scrollTop;
                    draw(i || 0);
                } else if (isNaN(i)) return false;
                else if (key === 'ArrowLeft' && !drag) {
                    if (selected.has(order[i])) selected.delete(order[i]);
                    else selected.add(order[i]);
                    offset = list.scrollTop;
                    draw(i);
                } else if (key === 'ArrowRight' && !drag) ui.focus('order-save');
                else if (key === 'ArrowUp' || key === 'ArrowDown') {
                    var dest = Math.max(0, Math.min(order.length - 1, i + (key === 'ArrowUp' ? -1 : 1)));
                    if (drag) {
                        order.splice(dest, 0, order.splice(i, 1)[0]);
                        offset = list.scrollTop;
                        draw(dest);
                    } else ui.focus('move-' + dest);
                } else return false;
                event.preventDefault();
                return true;
            };
        }

        function position(index) {
            var max = order.length - selected.size + 1;
            var body = ui.drawDialog('Move to position', false);
            var input = ui.node('input', 'search-field');
            input.type = 'tel';
            input.dataset.focus = 'position';
            input.placeholder = 'Position 1–' + max;
            var move = ui.button('Move', 'button primary', 'move-apply', function () {
                var value = Number(input.value);
                if (!/^\d+$/.test(input.value) || value < 1 || value > max) {
                    ui.notify('Enter a position between 1 and ' + max + '.');
                    return;
                }
                var block = order.filter(function (c) { return selected.has(c); });
                var rest = order.filter(function (c) { return !selected.has(c); });
                order = rest.slice(0, value - 1).concat(block, rest.slice(value - 1));
                selected.clear();
                draw(index);
            });
            body.append(input, move);
            dialog.key = function (event, key) {
                if (key === 'Escape' || event.keyCode === 10009) draw(index);
                else if (event.target === input && key === 'Enter') move.click();
                else return false;
                event.preventDefault();
                return true;
            };
            ui.focus('position');
        }
        draw(0);
    };
})(window.OndaSamsung);
