// API location is resolved at runtime: the Java server serves both the site and /api
// from the same origin, so no localhost URLs or secrets are ever shipped to the browser.
(function (global) {
    var override = global.MNP_API_BASE_URL;
    global.MNP_CONFIG = {
        apiBase: (typeof override === "string" && override.trim())
            ? override.replace(/\/$/, "") : "/api"
    };
})(window);
