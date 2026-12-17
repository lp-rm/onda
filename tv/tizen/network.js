(function () {
    "use strict";

    var tizen = window.tizen;
    if (!tizen || !tizen.download || !tizen.DownloadRequest || !tizen.filesystem) return;
    var directoryName = "wgt-private-tmp";
    var sequence = 0;

    window.ondaTizenRequest = function (url, limit, mode) {
        return new Promise(function (resolve, reject) {
            var name = "onda-" + Date.now() + "-" + (++sequence) + ".txt";
            var id = -1;
            var done = false;
            var stream;
            var timer = setTimeout(function () {
                finish(new Error("The provider took too long to respond."));
            }, mode ? 300000 : 90000);

            function remove() {
                try {
                    tizen.filesystem.resolve(directoryName, function (dir) {
                        try { dir.deleteFile(dir.resolve(name).fullPath); } catch (_) { /* Already gone. */ }
                    }, function () {}, "rw");
                } catch (_) { /* The private temporary directory expires with the app. */ }
            }

            function finish(error, text) {
                if (done) return;
                done = true;
                clearTimeout(timer);
                if (error && id >= 0) {
                    try { tizen.download.cancel(id); } catch (_) { /* Download already ended. */ }
                }
                if (stream) try { stream.close(); } catch (_) { /* Closed by the TV. */ }
                remove();
                if (error) reject(error);
                else resolve({ status: 200, text: text, url: url });
            }

            var readError = new Error("The TV couldn’t read the provider download.");
            var unavailable = new Error("This TV couldn’t open the provider connection.");
            unavailable.unavailable = true;
            try {
                var request = new tizen.DownloadRequest(url, directoryName, name, "ALL", {
                    "Accept-Encoding": "identity"
                });
                id = tizen.download.start(request, {
                    onprogress: function (_, received, total) {
                        if (received > limit || total > limit) finish(new Error("The download is too large for this TV."));
                    },
                    oncompleted: function () {
                        if (done) { remove(); return; }
                        tizen.filesystem.resolve(directoryName, function (dir) {
                            try {
                                var file = dir.resolve(name);
                                if (file.fileSize > limit) {
                                    finish(new Error("The download is too large for this TV."));
                                    return;
                                }
                                if (mode) {
                                    file.openStream("r", function (input) {
                                        if (done) { input.close(); return; }
                                        stream = input;
                                        var blocks = 0;
                                        window.OndaSamsung.filter(async function () {
                                            if (done || input.eof || input.bytesAvailable === 0) return { done: true };
                                            if (++blocks % 16 === 0) await new Promise(function (resume) { setTimeout(resume, 0); });
                                            var bytes = input.readBytes(Math.min(131072, input.bytesAvailable));
                                            return { done: false, value: new Uint8Array(bytes) };
                                        }, url, mode).then(function (text) { finish(null, text); }, function () { finish(readError); });
                                    }, function () { finish(readError); });
                                    return;
                                }
                                file.readAsText(function (text) {
                                    finish(null, text);
                                }, function () { finish(readError); }, "UTF-8");
                            } catch (_) { finish(readError); }
                        }, function () { finish(readError); }, "rw");
                    },
                    onfailed: function () { finish(new Error("The TV couldn’t download from this provider.")); },
                    oncanceled: function () { finish(new Error("The provider download was canceled.")); }
                });
                if (id < 0) finish(unavailable);
            } catch (_) {
                finish(unavailable);
            }
        });
    };
})();
