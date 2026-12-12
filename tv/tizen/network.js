(function () {
    "use strict";

    var tizen = window.tizen;
    if (!tizen || !tizen.download || !tizen.DownloadRequest || !tizen.filesystem) return;
    var directoryName = "wgt-private-tmp";
    var sequence = 0;

    window.ondaTizenRequest = function (url, limit) {
        return new Promise(function (resolve, reject) {
            var name = "onda-" + Date.now() + "-" + (++sequence) + ".txt";
            var id = -1;
            var done = false;
            var timer = setTimeout(function () {
                finish(new Error("The provider took too long to respond."));
            }, 55000);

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
                remove();
                if (error) reject(error);
                else resolve({ text: text, url: url });
            }

            var readError = new Error("The TV couldn’t read the provider download.");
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
                                file.readAsText(function (text) {
                                    finish(null, text);
                                }, function () { finish(readError); }, "UTF-8");
                            } catch (_) { finish(readError); }
                        }, function () { finish(readError); }, "rw");
                    },
                    onfailed: function () { finish(new Error("The TV couldn’t download from this provider.")); },
                    oncanceled: function () { finish(new Error("The provider download was canceled.")); }
                });
                if (id < 0) finish(new Error("Check the TV’s network connection."));
            } catch (_) {
                finish(new Error("This TV couldn’t open the provider connection."));
            }
        });
    };
})();
