const fs = require("fs");
const path = require("path");

const root = path.resolve(__dirname, "..");
const dist = path.join(root, "dist");

// Minimal .env loader so `npm run build` works locally without extra deps.
const envPath = path.join(root, ".env");
if (fs.existsSync(envPath)) {
    for (const rawLine of fs.readFileSync(envPath, "utf8").split(/\r?\n/)) {
        const line = rawLine.trim();
        if (!line || line.startsWith("#")) continue;
        const match = line.match(/^([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$/);
        if (!match) continue;
        let value = match[2].trim();
        if ((value.startsWith('"') && value.endsWith('"')) ||
            (value.startsWith("'") && value.endsWith("'"))) {
            value = value.slice(1, -1);
        }
        if (process.env[match[1]] === undefined) process.env[match[1]] = value;
    }
}

const supabaseUrl = (process.env.SUPABASE_URL || "").trim();
const supabaseAnonKey = (process.env.SUPABASE_ANON_KEY || "").trim();
const isVercel = process.env.VERCEL === "1" || Boolean(process.env.VERCEL_ENV);

if (isVercel && (!supabaseUrl || !supabaseAnonKey)) {
    console.warn("SUPABASE_URL / SUPABASE_ANON_KEY not set for Vercel build; falling back to placeholder config. Set them in Vercel project settings to enable the backend.");
}

if (supabaseUrl) {
    if (!/^https:\/\//i.test(supabaseUrl)) {
        throw new Error("SUPABASE_URL must be an https:// URL");
    }
    if (isVercel && /localhost|127\.|::1/.test(new URL(supabaseUrl).hostname)) {
        throw new Error("SUPABASE_URL must not point to localhost on Vercel");
    }
}

// Guard against accidentally shipping a secret key to the browser.
if (supabaseAnonKey) {
    if (/^sb_secret_/i.test(supabaseAnonKey)) {
        throw new Error("SUPABASE_ANON_KEY looks like a secret key; use the anon/public key");
    }
    const parts = supabaseAnonKey.split(".");
    if (parts.length === 3) {
        try {
            const base64 = parts[1].replace(/-/g, "+").replace(/_/g, "/");
            const payload = JSON.parse(Buffer.from(base64, "base64").toString("utf8"));
            if (payload && payload.role === "service_role") {
                throw new Error("SUPABASE_ANON_KEY is a service_role key; use the anon/public key");
            }
        } catch (error) {
            if (String(error.message).includes("service_role")) throw error;
        }
    }
}

const config = [
    "(function (global) {",
    "    global.MNP_CONFIG = {",
    "        supabaseUrl: " + JSON.stringify(supabaseUrl || "https://YOUR-PROJECT.supabase.co") + ",",
    "        supabaseAnonKey: " + JSON.stringify(supabaseAnonKey || "YOUR_SUPABASE_ANON_KEY"),
    "    };",
    "})(window);",
    ""
].join("\n");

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

fs.writeFileSync(path.join(dist, "js", "config.js"), config, "utf8");
process.stdout.write("Frontend built to dist (Supabase URL: " + (supabaseUrl || "not configured") + ")\n");
