"use strict";

var http = require("http");
var https = require("https");
var url = require("url");
var zlib = require("zlib");
var StringDecoder = require("string_decoder").StringDecoder;
var Service = require("webos-service");
var service = new Service("com.ondalive.tv.network");
var active = Object.create(null);
var maxBytes = 128 * 1024 * 1024;

function close(token) {
    var job = active[token];
    if (!job) return;
    delete active[token];
    clearTimeout(job.timer);
    if (job.request) job.request.abort();
    if (job.stream) job.stream.destroy();
}

service.register("fetchText", function (message) {
    if (message.sender !== "com.ondalive.tv" || !message.isSubscription) {
        message.respond({ returnValue: false, errorText: "Onda Live could not open its network service." });
        return;
    }
    var address = message.payload.url;
    var limit = Math.min(Number(message.payload.limit) || maxBytes, maxBytes);
    if (typeof address !== "string" || address.length > 8192 || limit < 1) {
        message.respond({ returnValue: false, errorText: "The download address is invalid." });
        return;
    }

    var token = message.uniqueToken;
    var job = active[token] = {
        request: null, stream: null,
        timer: setTimeout(function () { fail("The server took too long to respond."); }, 55000)
    };

    function reply(value) {
        if (!active[token]) return;
        try { message.respond(value); } catch (_) { close(token); }
    }

    function fail(text, status) {
        reply({ returnValue: false, errorText: text, status: status });
        close(token);
    }

    function request(location, redirects) {
        var parsed;
        try { parsed = url.parse(location); } catch (_) { /* Invalid redirect. */ }
        if (!parsed || !parsed.hostname || parsed.auth ||
            (parsed.protocol !== "http:" && parsed.protocol !== "https:")) {
            fail("Enter a valid HTTP or HTTPS address.");
            return;
        }
        var transport = parsed.protocol === "https:" ? https : http;
        job.request = transport.get({
            hostname: parsed.hostname, port: parsed.port, path: parsed.path,
            headers: { "Accept-Encoding": "gzip, deflate", "User-Agent": "Onda Live TV/1.0" }
        }, function (response) {
            var status = response.statusCode;
            if (status >= 300 && status < 400 && response.headers.location) {
                response.resume();
                if (redirects === 5) fail("The server redirected too many times.");
                else request(url.resolve(location, response.headers.location), redirects + 1);
                return;
            }
            if (status < 200 || status >= 300) {
                response.resume();
                fail(status === 401 || status === 403
                    ? "The provider denied access. Check the login or playlist link."
                    : "The provider returned HTTP " + status + ".", status);
                return;
            }

            var stream = response;
            var encoding = response.headers["content-encoding"];
            if (encoding === "gzip" || (!encoding && /\.gz$/i.test(parsed.pathname || ""))) {
                stream = response.pipe(zlib.createGunzip());
            } else if (encoding === "deflate") {
                stream = response.pipe(zlib.createInflate());
            }
            job.stream = stream;
            var decoder = new StringDecoder("utf8");
            var downloaded = 0;
            stream.on("data", function (buffer) {
                downloaded += buffer.length;
                if (downloaded > limit) {
                    fail("The download is too large for this TV.");
                    return;
                }
                for (var offset = 0; offset < buffer.length; offset += 16384) {
                    var chunk = decoder.write(buffer.slice(offset, offset + 16384));
                    if (chunk) reply({ returnValue: true, chunk: chunk });
                }
            });
            stream.on("end", function () {
                reply({ returnValue: true, chunk: decoder.end(), done: true, url: location });
                close(token);
            });
            stream.on("error", function () { fail("The provider response could not be read."); });
            if (stream !== response) {
                response.on("error", function () { fail("The provider connection was interrupted."); });
            }
        });
        job.request.on("error", function () { fail("Couldn’t reach the provider. Check the TV’s network."); });
    }

    try { request(address, 0); } catch (_) { fail("Couldn’t open the provider connection."); }
}, function (message) {
    close(message.uniqueToken);
});
