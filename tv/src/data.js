(function (global) {
    'use strict';

    var PLAYLIST_LIMIT = (global.ondaDesktopNetwork ? 64 : 32) * 1024 * 1024;
    var GUIDE_LIMIT = 32 * 1024 * 1024;
    var DAY = 86400000;
    var HLS = 'application/vnd.apple.mpegurl';

    function webUrl(value, base) {
        if (typeof value !== 'string' || !value.trim()) return null;
        try {
            var address = value.trim();
            var url = new URL(!base && address.indexOf('//') === 0 ? 'https:' + address : address, base);
            return /^https?:$/.test(url.protocol) && url.hostname && !url.username && !url.password ? url : null;
        } catch (_) {
            return null;
        }
    }

    function stableId(value) {
        var first = 2166136261;
        var second = 277803737;
        for (var i = 0; i < value.length; i++) {
            var code = value.charCodeAt(i);
            first = Math.imul(first ^ code, 16777619);
            second = Math.imul(second ^ code, 1597334677);
        }
        return (first >>> 0).toString(36) + '-' + (second >>> 0).toString(36);
    }

    function failed(message, retryOutput) {
        var problem = new Error(message);
        problem.retryOutput = Boolean(retryOutput);
        return problem;
    }

    function platformDownload(transport, url, kind, limit, binary) {
        return Promise.resolve().then(function () {
            return transport(url, limit);
        }).catch(function (error) {
            var status = error && error.status;
            throw failed(error && error.message ? error.message : 'The TV could not reach the server.',
                status === 400 || status === 415 || status === 422);
        }).then(function (result) {
            if (!result || typeof result.text !== 'string' || !result.text) {
                throw failed('The ' + kind + ' server returned an empty response.', !binary);
            }
            if (result.text.length > limit) throw failed('This ' + kind + ' is too large for the TV app.');
            return { value: result.text, url: result.url || url };
        });
    }

    function desktopDownload(url, kind, limit, binary, mode) {
        var accept = binary ? 'application/xml,text/xml,application/gzip,*/*' : '*/*';
        return global.ondaDesktopNetwork.get(url, accept, binary, mode).catch(function (error) {
            if (error && /^The (?:live channels|playlist|source playlist) (?:exceed|exceeds|contains) /.test(error.message)) {
                throw failed(error.message);
            }
            throw failed('Could not reach the ' + kind + ' server. Check your connection and provider access.');
        }).then(function (result) {
            var status = result.status;
            if (status === 401 || status === 403) {
                throw failed('The ' + kind + ' server denied access. Check your login details.');
            }
            if (status === 404) throw failed('The ' + kind + ' was not found on the server.');
            if (status < 200 || status >= 300) {
                throw failed('The ' + kind + ' server returned an error.', status === 400 || status === 415 || status === 422);
            }
            var value = binary ? result.bytes : result.text;
            var size = binary ? value && value.byteLength : value && value.length;
            if (!size) throw failed('The ' + kind + ' server returned an empty response.', !binary);
            if (size > limit) throw failed('This ' + kind + ' is too large for Onda Live.');
            return { value: value, url: result.url || url };
        });
    }

    function download(url, kind, limit, binary, mode) {
        if (global.ondaDesktopNetwork) return desktopDownload(url, kind, limit, binary, mode);
        if (typeof global.ondaWebOsRequest === 'function') return platformDownload(global.ondaWebOsRequest, url, kind, limit, binary);
        return new Promise(function (resolve, reject) {
            var xhr = new XMLHttpRequest();
            var subject = kind === 'guide' ? 'guide' : 'playlist';
            var tooLarge = 'This ' + subject + ' is too large for the TV app.';
            var fallingBack = false;
            function networkFailure() {
                if (fallingBack) return;
                if (typeof global.ondaTizenRequest === 'function') {
                    fallingBack = true;
                    platformDownload(global.ondaTizenRequest, url, kind, limit, binary).then(resolve, reject);
                } else {
                    reject(failed('Could not reach the ' + subject + ' server. Check your connection and provider access.'));
                }
            }
            try {
                xhr.open('GET', url, true);
                xhr.timeout = 18000;
                if (binary) xhr.responseType = 'arraybuffer';
                xhr.onload = function () {
                    if (xhr.status === 0) {
                        networkFailure();
                    } else if (xhr.status >= 200 && xhr.status < 300) {
                        var value = binary ? xhr.response : xhr.responseText;
                        if (value === null || value === '') {
                            reject(failed('The ' + subject + ' server returned an empty response.', !binary));
                        } else if ((binary ? value.byteLength : value.length) > limit) {
                            reject(failed(tooLarge));
                        } else {
                            resolve({ value: value, url: xhr.responseURL || url });
                        }
                    } else if (xhr.status === 401 || xhr.status === 403) {
                        reject(failed('The ' + subject + ' server denied access. Check your login details.'));
                    } else if (xhr.status === 404) {
                        reject(failed('The ' + subject + ' was not found on the server.'));
                    } else {
                        reject(failed('The ' + subject + ' server returned an error.', xhr.status === 400 || xhr.status === 415 || xhr.status === 422));
                    }
                };
                xhr.onprogress = function (event) {
                    if (event.loaded > limit) {
                        reject(failed(tooLarge));
                        xhr.abort();
                    }
                };
                xhr.onerror = networkFailure;
                xhr.onabort = function () { reject(failed('The ' + subject + ' download stopped.')); };
                xhr.ontimeout = function () {
                    reject(failed('The ' + subject + ' server took too long to respond.'));
                };
                xhr.send();
            } catch (_) {
                reject(failed('The TV could not open the ' + subject + ' connection.'));
            }
        });
    }

    function attributes(text) {
        var result = Object.create(null);
        var pattern = /([\w-]+)\s*=\s*(?:"((?:\\.|[^"\\])*)"|'([^']*)'|([^\s,]+))/g;
        var match;
        while ((match = pattern.exec(text))) {
            var value = match[2] !== undefined ? match[2].replace(/\\"/g, '"') : match[3] || match[4] || '';
            result[match[1].toLowerCase()] = value.trim();
        }
        return result;
    }

    function infoSeparator(text) {
        var quote = '';
        for (var i = 0; i < text.length; i++) {
            var c = text.charAt(i);
            if (quote && c === '\\') i++;
            else if (quote && c === quote) quote = '';
            else if (!quote && (c === '"' || c === "'")) quote = c;
            else if (!quote && c === ',') return i;
        }
        return -1;
    }

    function decodeOption(text) {
        try { return decodeURIComponent(text.replace(/\+/g, ' ')); } catch (_) { return ''; }
    }

    function addHeader(headers, name, value) {
        var key = name.trim().toLowerCase().replace(/^http-/, '');
        var header = key === 'user-agent' ? 'User-Agent'
            : key === 'referer' || key === 'referrer' ? 'Referer'
            : key === 'origin' ? 'Origin' : null;
        if (header && value.trim() && !/[\u0000-\u001f\u007f]/.test(value)) headers[header] = value.trim();
    }

    function parseM3u(text, id, base, isLiveStream, preferHls) {
        var lines = text.trim().replace(/^\uFEFF/, '').split(/\r\n?|\n/);
        var channels = [];
        var identifiers = Object.create(null);
        var meta = Object.create(null);
        var headers = {};
        var name = '';
        var group = '';
        var mime = '';
        var guideUrl = null;
        var hasHeader = false;
        var hasInfo = false;

        for (var i = 0; i < lines.length; i++) {
            var line = lines[i].trim();
            if (!line) continue;
            if (/^#EXT-X-/i.test(line)) return { channels: [], isHls: true, guideUrl: null };
            if (/^#EXTM3U(?:\s|$)/i.test(line)) {
                hasHeader = true;
                var headerAttributes = attributes(line);
                var guideKeys = Object.keys(headerAttributes);
                for (var keyIndex = 0; !guideUrl && keyIndex < guideKeys.length; keyIndex++) {
                    var key = guideKeys[keyIndex];
                    if (key !== 'x-tvg-url' && key !== 'url-tvg' && key !== 'tvg-url') continue;
                    var addresses = headerAttributes[key].split(',');
                    for (var addressIndex = 0; !guideUrl && addressIndex < addresses.length; addressIndex++) {
                        var guide = webUrl(addresses[addressIndex], base);
                        if (guide) guideUrl = guide.href;
                    }
                }
            } else if (/^#EXTINF:/i.test(line)) {
                if (hasInfo) {
                    group = '';
                    mime = '';
                    headers = {};
                }
                var info = line.slice(8);
                var separator = infoSeparator(info);
                meta = attributes(separator < 0 ? info : info.slice(0, separator));
                name = separator < 0 ? '' : info.slice(separator + 1).trim();
                hasInfo = true;
            } else if (/^#EXTGRP:/i.test(line)) {
                group = line.slice(8).trim();
            } else if (/^#EXTVLCOPT:/i.test(line)) {
                var option = line.slice(11);
                var equals = option.indexOf('=');
                if (equals >= 0) addHeader(headers, option.slice(0, equals), option.slice(equals + 1));
            } else if (/^#KODIPROP:\s*inputstream\.adaptive\.manifest_type\s*=\s*hls\s*$/i.test(line)) {
                mime = HLS;
            } else if (line.charAt(0) !== '#') {
                var pipe = line.indexOf('|');
                var stream = webUrl(pipe < 0 ? line : line.slice(0, pipe), hasHeader || hasInfo ? base : undefined);
                if (stream && (!isLiveStream || isLiveStream(stream))) {
                    if (pipe >= 0) {
                        line.slice(pipe + 1).split('&').forEach(function (entry) {
                            var boundary = entry.indexOf('=');
                            if (boundary >= 0) addHeader(headers, decodeOption(entry.slice(0, boundary)), decodeOption(entry.slice(boundary + 1)));
                        });
                    }
                    var title = name || meta['tvg-name'] || stream.pathname.split('/').pop() || 'Channel ' + (channels.length + 1);
                    var category = meta['group-title'] || group || 'Uncategorized';
                    var station = meta['tvg-id'] || '';
                    var identifier = station + '\n' + category + '\n' + title;
                    var occurrence = identifiers[identifier] || 0;
                    identifiers[identifier] = occurrence + 1;
                    var logo = webUrl(meta['tvg-logo'], base);
                    channels.push({
                        id: stableId(id + '\n' + identifier + '\n' + occurrence),
                        name: title, group: category, url: stream.href, logo: logo ? logo.href : null,
                        tvgId: station || null, tvgName: meta['tvg-name'] || null,
                        mimeType: mime || (/\.m3u8$/i.test(stream.pathname)
                            || (preferHls && !/\.(?:ts|mp4|mpd)$/i.test(stream.pathname)) ? HLS : null), headers: headers
                    });
                }
                meta = Object.create(null);
                headers = {};
                name = '';
                group = '';
                mime = '';
                hasInfo = false;
            }
        }
        return { channels: channels, isHls: false, guideUrl: guideUrl };
    }

    function xtreamGuide(url) {
        if (!/\/get\.php$/i.test(url.pathname)) return null;
        var credentials = Object.create(null);
        url.search.slice(1).split('&').forEach(function (field) {
            var index = field.indexOf('=');
            var name = field.slice(0, index).toLowerCase();
            if (index >= 0 && (name === 'username' || name === 'password')) credentials[name] = field.slice(index + 1);
        });
        if (!credentials.username || !credentials.password) return null;
        return url.origin + url.pathname.replace(/get\.php$/i, 'xmltv.php') + '?username=' + credentials.username + '&password=' + credentials.password;
    }

    function playlistResult(parsed, id, name, source, guideUrl, liveOnly) {
        var channels = parsed.channels;
        if (parsed.isHls && !liveOnly && source) {
            channels = [{ id: stableId(id + '\nhls'), name: name, group: 'Uncategorized', url: source,
                logo: null, tvgId: null, tvgName: null, mimeType: HLS }];
        }
        if (!channels.length) {
            throw failed(liveOnly ? 'The server did not return live channels. Check your login details.'
                : 'This playlist does not contain playable channels.', liveOnly);
        }
        return { id: id, name: name, channels: channels, guideUrl: guideUrl || parsed.guideUrl || null, source: source };
    }

    function importM3u(address, name, liveOnly) {
        var source = webUrl(address);
        if (!source) return Promise.reject(failed('Enter a valid HTTP or HTTPS playlist URL.'));
        var id = stableId('m3u\n' + source.href);
        var title = (name || '').trim() || source.hostname;
        return download(source.href, 'playlist', PLAYLIST_LIMIT, false, liveOnly ? 'live' : 'playlist').then(function (response) {
            var parsed = parseM3u(response.value, id, response.url);
            return playlistResult(parsed, id, title, source.href, parsed.guideUrl || xtreamGuide(source), false);
        });
    }

    function importXtream(server, username, password) {
        var address = (server || '').trim();
        var source = webUrl(address.indexOf('://') >= 0 ? address : address.indexOf('//') === 0 ? 'https:' + address : 'https://' + address);
        if (!source || source.search || source.hash) return Promise.reject(failed('Enter a valid server address without login details or a query.'));
        if (!(username || '').trim() || !password) return Promise.reject(failed('Enter your username and password.'));

        var basePath = source.pathname.replace(/\/+$/, '').replace(/\/(?:get|player_api|panel_api|xmltv)\.php$/i, '');
        var base = source.origin + basePath;
        var encodedUser;
        var credentials;
        try {
            encodedUser = encodeURIComponent(username.trim());
            credentials = 'username=' + encodedUser + '&password=' + encodeURIComponent(password);
        } catch (_) {
            return Promise.reject(failed('The login details contain an invalid character.'));
        }
        var id = stableId('xtream\n' + base + '\n' + encodedUser);
        var guide = base + '/xmltv.php?' + credentials;

        function read(output) {
            var url = base + '/get.php?' + credentials + '&type=m3u_plus&output=' + output;
            return download(url, 'playlist', PLAYLIST_LIMIT, false, 'xtream').then(function (response) {
                var parsed = parseM3u(response.value, id, response.url, function (stream) {
                    var path = stream.pathname;
                    if (path.indexOf(basePath + '/') === 0) path = path.slice(basePath.length);
                    return !/^\/(?:movie|series)\/[^/]+\/[^/]+\/[^/]+/i.test(path);
                }, output === 'm3u8');
                return playlistResult(parsed, id, source.hostname, url, guide, true);
            });
        }

        return read('m3u8').catch(function (problem) {
            if (problem.retryOutput) return read('ts');
            throw problem;
        });
    }

    function readFile(file, encoding) {
        return new Promise(function (resolve, reject) {
            var reader = new FileReader();
            reader.onload = function () { resolve(reader.result); };
            reader.onerror = reader.onabort = function () { reject(failed('Could not read this file.')); };
            try { reader.readAsText(file, encoding); } catch (_) { reject(failed('Could not read this file.')); }
        });
    }

    function importFile(file) {
        if (!file) return Promise.reject(failed('Choose an M3U or M3U8 playlist file.'));
        if (file.size > PLAYLIST_LIMIT) return Promise.reject(failed('This playlist is too large for the TV app.'));
        return readFile(file, 'UTF-8').then(function (text) {
            var title = (file.name || 'Local playlist').replace(/\.m3u8?$/i, '') || 'Local playlist';
            var id = stableId('file\n' + title);
            var parsed = parseM3u(text, id);
            return playlistResult(parsed, id, title, null, null, false);
        });
    }

    function guideText(buffer) {
        if (typeof buffer === 'string') return Promise.resolve(buffer);
        var bytes = new Uint8Array(buffer);
        if (bytes[0] === 0x1f && bytes[1] === 0x8b) {
            if (!global.DecompressionStream || !global.Blob || !Blob.prototype.stream) {
                return Promise.reject(failed('This TV needs an uncompressed XMLTV guide URL.'));
            }
            try {
                var decompressed = new Blob([buffer]).stream().pipeThrough(new DecompressionStream('gzip')).getReader();
                var chunks = [];
                var size = 0;
                function collect() {
                    return decompressed.read().then(function (part) {
                        if (part.done) return readFile(new Blob(chunks), 'UTF-8');
                        size += part.value.byteLength;
                        if (size > GUIDE_LIMIT) {
                            decompressed.cancel().catch(function () {});
                            throw failed('This guide is too large for the TV app.');
                        }
                        chunks.push(part.value);
                        return collect();
                    });
                }
                return collect().catch(function (error) {
                    if (error.message === 'This guide is too large for the TV app.') throw error;
                    throw failed('Could not decompress the XMLTV guide.');
                });
            } catch (_) {
                return Promise.reject(failed('Could not decompress the XMLTV guide.'));
            }
        }
        var header = String.fromCharCode.apply(null, bytes.subarray(0, 128));
        var declared = /encoding\s*=\s*['"]([a-z0-9_-]+)['"]/i.exec(header);
        return readFile(new Blob([buffer]), declared ? declared[1] : 'UTF-8');
    }

    function stationKey(value) { return (value || '').trim().toLowerCase(); }
    function nameKey(value) { return stationKey(value).replace(/[\s_]+/g, ' ').trim(); }

    function searchKey(value) {
        return value.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '');
    }

    function searchChannels(channels, query, numbers) {
        var term = searchKey(query).trim();
        if (!term) return channels;
        // Use punctuation ranges supported by older TV browsers.
        var terms = term.match(/[^\s\x21-\x2f\x3a-\x40\x5b-\x60\x7b-\x7e\u2000-\u206f\u3000-\u303f]+/g) || [term];
        var byNumber = numbers && /^\d+$/.test(term) ? Number(term) : null;
        return channels.filter(function (channel) {
            if (byNumber !== null && numbers[channel.id] === byNumber) return true;
            function matches(item) {
                var label = searchKey(item.name + ' ' + (item.group || ''));
                return terms.every(function (word) { return label.indexOf(word) !== -1; });
            }
            return matches(channel) || !!channel.sources && channel.sources.some(function (s) { return matches(s.channel); });
        });
    }

    function xmlTime(value) {
        var match = /^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})?\s*(?:([+-])(\d{2}):?(\d{2})|UTC|GMT|Z)?$/i.exec((value || '').trim());
        if (!match) return null;
        var month = Number(match[2]);
        if (!month || month > 12 || Number(match[4]) > 23 || Number(match[5]) > 59 || Number(match[6] || 0) > 59
            || Number(match[8] || 0) > 23 || Number(match[9] || 0) > 59) return null;
        var date = Date.UTC(Number(match[1]), month - 1, Number(match[3]), Number(match[4]), Number(match[5]), Number(match[6] || 0));
        if (new Date(date).getUTCMonth() !== month - 1) return null;
        var offset = match[7] ? (Number(match[8]) * 60 + Number(match[9])) * 60000 : 0;
        return date + (match[7] === '+' ? -offset : offset);
    }

    function parseGuide(text, channels, now) {
        if (/<!ENTITY\s/i.test(text)) throw failed('The guide server did not return a readable XMLTV file.');
        var root = new DOMParser().parseFromString(text, 'application/xml').documentElement;
        if (!root || root.localName !== 'tv') throw failed('The guide server did not return a readable XMLTV file.');
        var matchedIds = Object.create(null);
        var programmeEntries = Object.create(null);
        var aliases = Object.create(null);
        var valuesById = Object.create(null);
        var total = 0;

        channels.forEach(function (channel) {
            if (channel.tvgId) matchedIds[stationKey(channel.tvgId)] = true;
            [channel.tvgName, channel.name].forEach(function (name) {
                if (name) aliases[nameKey(name)] = Object.create(null);
            });
        });

        for (var node = root.firstChild; node; node = node.nextSibling) {
            if (node.localName === 'channel') {
                var id = stationKey(node.getAttribute('id'));
                if (!id) continue;
                var names = node.getElementsByTagName('display-name');
                for (var i = 0; i < names.length; i++) {
                    var alias = aliases[nameKey(names[i].textContent)];
                    if (alias) {
                        alias[id] = true;
                        matchedIds[id] = true;
                    }
                }
            } else if (node.localName === 'programme') {
                var station = stationKey(node.getAttribute('channel'));
                if (!station || (!matchedIds[station] && !aliases[nameKey(station)])) continue;
                if (aliases[nameKey(station)]) aliases[nameKey(station)][station] = true;
                var start = xmlTime(node.getAttribute('start'));
                var end = xmlTime(node.getAttribute('stop'));
                if (start === null || start >= now + 2 * DAY || (end !== null && end <= start)
                    || (start < now - DAY && (end === null || end <= now))) continue;
                if (++total > 90000) throw failed('This guide contains too many programmes for the TV app.');
                var title = node.getElementsByTagName('title')[0];
                var desc = node.getElementsByTagName('desc')[0];
                (programmeEntries[station] || (programmeEntries[station] = [])).push({
                    title: title && (end === null || end > now) ? title.textContent.trim().slice(0, 256) : '',
                    start: start, end: end, description: desc ? desc.textContent.trim().slice(0, 1024) : null
                });
            }
        }

        Object.keys(programmeEntries).forEach(function (key) {
            var entries = programmeEntries[key].sort(function (a, b) { return a.start - b.start; });
            var result = [];
            var byTitle = Object.create(null);
            for (var i = 0; i < entries.length; i++) {
                var entry = entries[i];
                if (entry.end === null) {
                    for (var next = i + 1; next < entries.length && entries[next].start === entry.start; next++) { /* same start */ }
                    if (next < entries.length) entry.end = entries[next].start;
                }
                if (!entry.title || entry.end === null || entry.end <= now) continue;
                var title = stationKey(entry.title);
                var previous = byTitle[title];
                if (previous && 2 * (Math.min(previous.end, entry.end) - entry.start) >= Math.min(previous.end - previous.start, entry.end - entry.start)) continue;
                byTitle[title] = entry;
                result.push(entry);
            }
            if (result.length) valuesById[key] = result;
        });

        var map = Object.create(null);
        channels.forEach(function (channel) {
            var schedule = valuesById[stationKey(channel.tvgId)];
            if (!schedule) [channel.tvgName, channel.name].some(function (name) {
                var names = Object.keys(aliases[nameKey(name)] || {}).filter(function (id) { return Boolean(valuesById[id]); });
                if (names.length === 1) schedule = valuesById[names[0]];
                return Boolean(schedule);
            });
            if (schedule) map[channel.id] = schedule;
        });
        return map;
    }

    function loadGuide(playlist) {
        var source = webUrl(playlist.guideUrl);
        if (!source) return Promise.resolve(Object.create(null));
        return download(source.href, 'guide', GUIDE_LIMIT, true).then(function (response) {
            return guideText(response.value);
        }).then(function (text) {
            return parseGuide(text, playlist.channels, Date.now());
        });
    }

    global.OndaData = {
        importXtream: importXtream, importM3u: importM3u, importFile: importFile, loadGuide: loadGuide,
        searchChannels: searchChannels
    };
    if (global.ondaDesktopNetwork) {
        global.OndaData.xtreamGuide = xtreamGuide;
        global.OndaData.stableId = stableId;
    }
})(window);
