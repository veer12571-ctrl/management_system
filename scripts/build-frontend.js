const fs = require("fs");
const path = require("path");

const root = path.resolve(__dirname, "..");
const dist = path.join(root, "dist");
const configured = (process.env.MNP_API_BASE_URL || "").trim();
const isVercel = process.env.VERCEL === "1" || Boolean(process.env.VERCEL_ENV);

if (configured && !/^https?:\/\//i.test(configured) && !configured.startsWith("/")) {
    throw new Error("MNP_API_BASE_URL must be an absolute http(s) URL or a root-relative path");
}

if (isVercel && !configured) {
    throw new Error("MNP_API_BASE_URL must be set for Vercel builds");
}

if (isVercel && configured.startsWith("/")) {
    throw new Error("MNP_API_BASE_URL must be an absolute backend URL on Vercel");
}

if (/^https?:\/\//i.test(configured)) {
    const parsed = new URL(configured);
    if (parsed.username || parsed.password) {
        throw new Error("MNP_API_BASE_URL must not contain credentials");
    }
    if (isVercel) {
        const host = parsed.hostname.toLowerCase();
        if (host === "localhost" || host === "::1" || host.endsWith(".localhost") || /^127\./.test(host)) {
            throw new Error("MNP_API_BASE_URL must not point to localhost");
        }
    }
}

if (isVercel && /^http:\/\//i.test(configured)) {
    throw new Error("MNP_API_BASE_URL must use https on Vercel");
}

const apiBase = (configured || "/api").replace(/\/+$/, "") || "/api";

fs.rmSync(dist, { recursive: true, force: true });
fs.mkdirSync(dist, { recursive: true });

for (const entry of fs.readdirSync(root, { withFileTypes: true })) {
    if (entry.isFile() && entry.name.endsWith(".html")) {
        fs.copyFileSync(path.join(root, entry.name), path.join(dist, entry.name));
    }
}

for (const directory of ["css", "js", "admin"]) {
    fs.cpSync(path.join(root, directory), path.join(dist, directory), { recursive: true });
}

const config = [
    "(function (global) {",
    "    global.MNP_CONFIG = { apiBase: " + JSON.stringify(apiBase) + " };",
    "})(window);",
    ""
].join("\n");

fs.writeFileSync(path.join(dist, "js", "config.js"), config, "utf8");
process.stdout.write("Frontend built to dist (API base: " + apiBase + ")\n");
