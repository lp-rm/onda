'use strict';

window.OndaLibrary = function ({ node, button, channelLogo, setModal, drawDialog, closeModal, savedGroups, persist }) {
    const paths = {
        live: 'M4 5h16q2 0 2 2v10q0 2-2 2H4q-2 0-2-2V7q0-2 2-2ZM10 9l5 3-5 3Z',
        football: 'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0ZM12 7l5 3.6-2 5.4H9l-2-5.4ZM12 7V2m5 8.6 4.5-1.6M15 16l2.8 4M9 16l-2.8 4M7 10.6 2.5 9',
        refresh: 'M20 4v6h-6M20 10a8 8 0 1 0 0 5',
        ondemand: 'M4 4h16v16H4ZM4 9h16M9 4 6 9m9-5-3 5m8-5-3 5',
        favorites: 'M12 20 4 12C-2 5 7 0 12 7c5-7 14-2 8 5Z',
        playlists: 'M3 5h17M3 11h10M3 17h7m6-4 5 3-5 3Z',
        brand: 'M3.5 12C7 12 6.7 7.5 9.6 7.5C13 7.5 12.2 16.5 15.6 16.5C18.4 16.5 18.3 12 20.5 12',
        filter: 'M3 6h18M6 12h12M9 18h6',
        moon: 'M20 15A9 9 0 0 1 9 4a8.6 8.6 0 1 0 11 11Z',
        groups: 'M3 4h7v7H3zM14 4h7v7h-7zM3 15h7v6H3zM14 15h7v6h-7z',
        search: 'M17 10a7 7 0 1 0-14 0 7 7 0 1 0 14 0ZM15 15l6 6',
    };

    function icon(name) {
        const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        svg.setAttribute('viewBox', '0 0 24 24');
        svg.setAttribute('class', 'library-icon');
        const path = document.createElementNS(svg.namespaceURI, 'path');
        path.setAttribute('d', paths[name]);
        svg.append(path);
        return svg;
    }

    function theme(night, onChange) {
        const control = button('Night mode', 'rail-action theme-toggle', 'night', () => {
            apply(!night);
            onChange(night);
        });
        function apply(enabled) {
            night = enabled;
            document.documentElement.classList.toggle('night', night);
            control.setAttribute('aria-checked', String(night));
        }
        control.setAttribute('role', 'switch');
        control.prepend(icon('moon'));
        document.querySelector('.rail-bottom').prepend(control);
        apply(night);
    }

    const positions = new Map();
    function live(screen, channels, scope, group, query, show) {
        const bar = node('div', 'live-tools');
        const pick = button('', 'button group-picker', 'live-groups', groups);
        const searchBox = node('label', 'live-search');
        const search = node('input');
        search.type = 'search';
        search.placeholder = 'Search channels';
        search.setAttribute('aria-label', search.placeholder);
        search.dataset.focus = 'live-search';
        search.value = query;
        let timer;
        search.oninput = () => {
            clearTimeout(timer);
            timer = setTimeout(() => { if (bar.isConnected) show(group, search.value); }, 100);
        };
        if (window.OndaSamsung) {
            window.OndaSamsung.liveTools(bar, pick, search, () => choose(group));
        } else {
            searchBox.append(icon('search'), search);
            bar.append(pick, searchBox);
        }
        screen.append(bar, node('section', 'live-results'));
        function choose(name) {
            group = name;
            pick.replaceChildren(icon(window.OndaSamsung ? 'filter' : 'groups'), node('span', '', group || 'All groups'));
            show(group, search.value);
        }
        choose(group);

        function groups() {
            setModal('groups');
            const host = drawDialog('Channel groups', false);
            const state = positions.get(scope) || { query: '', scroll: 0 };
            positions.set(scope, state);
            const input = node('input', 'search-field');
            input.type = 'search';
            input.placeholder = 'Search groups';
            input.setAttribute('aria-label', input.placeholder);
            input.dataset.focus = 'group-search';
            input.value = state.query;
            const list = node('div', 'group-list scroll-zone');
            const counts = new Map();
            for (const { group: name } of channels) if (name) counts.set(name, (counts.get(name) || 0) + 1);
            const names = [...counts.keys()].sort(new Intl.Collator(undefined, { numeric: true }).compare);
            host.append(input, list);
            function row(name, index) {
                const item = node('div', 'group-choice');
                const select = button(name || 'All groups', 'group-name', 'choice-' + index, () => {
                    state.scroll = list.scrollTop;
                    closeModal();
                    choose(name);
                });
                select.setAttribute('aria-pressed', String(group === name));
                select.append(node('small', '', String(name ? counts.get(name) : channels.length)));
                item.append(select);
                if (name) {
                    const saved = savedGroups.has(name);
                    const pin = button(saved ? '★' : '☆', 'button icon-button', 'pin-' + index, () => {
                        if (saved) savedGroups.delete(name);
                        else savedGroups.add(name);
                        persist();
                        const offset = list.scrollTop;
                        draw();
                        list.scrollTop = offset;
                        list.querySelector('[data-focus="pin-' + index + '"]').focus({ preventScroll: true });
                    }, (saved ? 'Unpin ' : 'Pin ') + name);
                    pin.setAttribute('aria-pressed', String(saved));
                    item.append(pin);
                }
                list.append(item);
            }
            function draw() {
                list.replaceChildren();
                row(null, -1);
                const terms = state.query.trim().toLowerCase().split(/\s+/);
                for (const pinned of [true, false]) names.forEach((name, i) => {
                    if (savedGroups.has(name) === pinned && terms.every(term => name.toLowerCase().includes(term))) row(name, i);
                });
                if (list.childElementCount === 1) list.append(node('p', 'dialog-subtitle', 'No matching groups.'));
            }
            input.oninput = () => { state.query = input.value; state.scroll = 0; draw(); list.scrollTop = 0; };
            list.onscroll = () => { state.scroll = list.scrollTop; };
            draw();
            list.scrollTop = state.scroll;
            const selected = window.OndaSamsung && list.querySelector('.group-name[aria-pressed=true]');
            (selected || input).focus({ preventScroll: true });
        }
    }

    function reorder(channels, save) {
        setModal('order');
        const host = drawDialog('Reorder favorites', false);
        const order = channels.slice();
        const list = node('div', 'group-list scroll-zone');
        const actions = node('div', 'dialog-actions');
        actions.append(button('Cancel', 'button', 'order-cancel', () => closeModal()),
            button('Save order', 'button primary', 'order-save', () => {
                closeModal(false);
                save(order.map(channel => channel.id));
            }));
        const dialog = node('dialog', 'order-position');
        dialog.setAttribute('aria-labelledby', 'position-title');
        const title = node('h2', '', 'Move to position');
        title.id = 'position-title';
        const name = node('p', 'dialog-subtitle');
        const form = node('form');
        const field = node('label', 'field', 'Position (1–' + order.length + ')');
        const input = node('input');
        input.inputMode = 'numeric';
        field.append(input);
        const buttons = node('div', 'dialog-actions');
        const apply = button('Move', 'button primary', 'position-apply');
        apply.type = 'submit';
        input.oninput = () => {
            const position = Number(input.value);
            apply.disabled = !/^\d+$/.test(input.value) || position < 1 || position > order.length;
            input.setAttribute('aria-invalid', String(apply.disabled));
        };
        buttons.append(button('Cancel', 'button', 'position-cancel', () => dialog.close()), apply);
        form.append(field, buttons);
        dialog.onkeydown = event => event.stopPropagation();
        dialog.append(title, name, form);
        host.append(list, actions, dialog);

        function moveTo(index, target, step) {
            order.splice(target, 0, order.splice(index, 1)[0]);
            draw();
            if (!step) {
                list.children[index].querySelector('.move-to').focus({ preventScroll: true });
                return;
            }
            const next = list.children[target];
            const control = next.querySelector('[data-focus="order-' + target + '-' + step + '"]');
            (control.disabled ? next.querySelector('.icon-button:enabled') : control).focus();
            next.scrollIntoView({ block: 'nearest' });
        }
        function choosePosition(index) {
            list.children[index].scrollIntoView({ block: 'nearest' });
            name.textContent = order[index].name;
            input.value = String(index + 1);
            input.oninput();
            form.onsubmit = event => {
                event.preventDefault();
                if (apply.disabled) return;
                dialog.close();
                moveTo(index, Number(input.value) - 1);
            };
            dialog.showModal();
            input.select();
        }
        function draw() {
            const offset = list.scrollTop;
            list.replaceChildren();
            order.forEach((channel, index) => {
                const item = node('div', 'group-choice order-choice');
                item.append(node('small', '', String(index + 1)), channelLogo(channel), node('strong', '', channel.name),
                    button('Move to…', 'button move-to', 'order-position-' + index, () => choosePosition(index),
                        'Move ' + channel.name + ' to position'));
                for (const step of [-1, 1]) {
                    const target = index + step;
                    const move = button(step === 1 ? '↓' : '↑', 'button icon-button', 'order-' + index + '-' + step,
                        () => moveTo(index, target, step), 'Move ' + channel.name + (step > 0 ? ' down' : ' up'));
                    move.disabled = target < 0 || target >= order.length;
                    item.append(move);
                }
                list.append(item);
            });
            list.scrollTop = offset;
        }
        draw();
        list.querySelector('button:enabled').focus();
    }
    return { theme, icon, live, reorder };
};
