(function () {
    "use strict";

    if (!window.PalmServiceBridge || !window.webOS || !window.webOS.service) return;

    window.ondaWebOsRequest = function (url, limit) {
        return new Promise(function (resolve, reject) {
            var chunks = [];
            var finished = false;
            var request;
            var timer = setTimeout(function () {
                finish(new Error("The provider took too long to respond."));
            }, 60000);

            function finish(error, response) {
                if (finished) return;
                finished = true;
                clearTimeout(timer);
                if (request) request.cancel();
                if (error) reject(error);
                else resolve({ text: chunks.join(""), url: response.url || url });
            }

            try {
                request = window.webOS.service.request("luna://com.ondalive.tv.network/", {
                    method: "fetchText",
                    parameters: { url: url, limit: limit },
                    subscribe: true,
                    onSuccess: function (response) {
                        if (typeof response.chunk === "string") chunks.push(response.chunk);
                        if (response.done) finish(null, response);
                    },
                    onFailure: function (response) {
                        var error = new Error(typeof response.status === "number"
                            ? response.errorText
                            : "The TV could not complete the provider download.");
                        error.status = response.status;
                        finish(error);
                    }
                });
            } catch (_) {
                finish(new Error("The TV could not start the provider download."));
            }
        });
    };
})();
