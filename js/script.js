// MNP Management System - frontend logic backed by Supabase (Auth + Postgres).
// Connection details live in js/config.js (MNP_CONFIG.supabaseUrl / .supabaseAnonKey).

(function () {
    "use strict";

    const CFG = window.MNP_CONFIG || {};
    const SUPABASE_URL = String(CFG.supabaseUrl || "").trim();
    const SUPABASE_ANON_KEY = String(CFG.supabaseAnonKey || "").trim();
    const CONFIGURED = Boolean(
        SUPABASE_URL && SUPABASE_ANON_KEY &&
        !/YOUR[-_]?PROJECT|YOUR_SUPABASE|YOUR_ANON/i.test(SUPABASE_URL + SUPABASE_ANON_KEY)
    );

    let sb = null;
    if (CONFIGURED && window.supabase && typeof window.supabase.createClient === "function") {
        sb = window.supabase.createClient(SUPABASE_URL, SUPABASE_ANON_KEY, {
            auth: { persistSession: true, autoRefreshToken: true, detectSessionInUrl: true }
        });
    }

    let session = null;
    let profile = null;

    function esc(value) {
        return String(value == null ? "" : value)
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;")
            .replace(/'/g, "&#39;");
    }

    function statusBadge(status) {
        const value = status || "Pending";
        return '<span class="status ' + esc(value.toLowerCase()) + '">' + esc(value) + "</span>";
    }

    function formatDate(value) {
        return value ? esc(String(value).substring(0, 10)) : "-";
    }

    function toast(message, type) {
        let container = document.getElementById("toast-container");
        if (!container) {
            container = document.createElement("div");
            container.id = "toast-container";
            container.setAttribute("aria-live", "polite");
            document.body.appendChild(container);
        }
        const item = document.createElement("div");
        item.className = "toast " + (type === "error" ? "toast-error" : "toast-success");
        item.textContent = message;
        container.appendChild(item);
        setTimeout(function () { item.classList.add("toast-out"); }, 4200);
        setTimeout(function () { if (item.parentNode) item.parentNode.removeChild(item); }, 4800);
    }

    function dialog(contentHtml, title) {
        return new Promise(function (resolve) {
            let overlay = document.getElementById("mnp-dialog");
            if (!overlay) {
                overlay = document.createElement("dialog");
                overlay.id = "mnp-dialog";
                overlay.className = "mnp-dialog";
                document.body.appendChild(overlay);
            }
            overlay.innerHTML = '<form method="dialog">' +
                (title ? "<h3>" + esc(title) + "</h3>" : "") + contentHtml + "</form>";
            overlay.__result = null;
            overlay.querySelectorAll("[data-dialog-value]").forEach(function (button) {
                button.addEventListener("click", function () {
                    overlay.__result = button.getAttribute("data-dialog-value");
                });
            });
            overlay.onclose = function () {
                const result = overlay.__result || false;
                overlay.__result = null;
                resolve(result);
            };
            overlay.showModal();
        });
    }

    async function confirmAction(message) {
        const answer = await dialog(
            "<p>" + esc(message) + "</p><div class='form-actions'>" +
            "<button class='btn btn-small' data-dialog-value='yes' value='yes'>Confirm</button>" +
            "<button class='btn btn-secondary btn-small' data-dialog-value='no' value='no'>Cancel</button>" +
            "</div>", "Please confirm");
        return answer === "yes";
    }

    function setLoading(button, loading, doneText) {
        if (!button) return;
        if (loading) {
            button.dataset.originalText = button.textContent;
            button.disabled = true;
            button.classList.add("is-loading");
            button.textContent = "Working...";
        } else {
            button.disabled = false;
            button.classList.remove("is-loading");
            button.textContent = doneText || button.dataset.originalText || button.textContent;
        }
    }

    function clearLocalSession() {
        ["userId", "fullName", "userToken", "adminToken", "adminUser", "adminUsername"]
            .forEach(function (key) { localStorage.removeItem(key); });
    }

    function currentUser() {
        return session && session.user ? { id: session.user.id, token: session.access_token } : null;
    }

    function currentAdmin() {
        return Boolean(profile && profile.role === "admin");
    }

    function backendReady() {
        if (sb) return true;
        toast("Supabase is not configured yet. Add SUPABASE_URL and SUPABASE_ANON_KEY (see README).", "error");
        return false;
    }

    function requireUser(redirect) {
        if (currentUser()) return true;
        toast("Please login to continue.", "error");
        if (redirect !== false) setTimeout(function () { window.location.href = "login.html"; }, 900);
        return false;
    }

    function requireAdmin(redirect) {
        if (currentAdmin()) return true;
        toast("Admin login required.", "error");
        if (redirect !== false) setTimeout(function () { window.location.href = "admin-login.html"; }, 900);
        return false;
    }

    function mapRequest(row) {
        const embedded = row.profiles && row.profiles.full_name;
        return {
            requestId: row.request_id,
            userId: row.user_id,
            userName: embedded || row.user_name || "",
            mobile: row.mobile,
            currentNetwork: row.current_network,
            newNetwork: row.new_network,
            upc: row.upc_code,
            upcCode: row.upc_code,
            notes: row.notes || "",
            status: row.status,
            submittedAt: row.submitted_at,
            updatedAt: row.updated_at
        };
    }

    async function handleSbError(error, admin) {
        const message = (error && (error.message || error.error_description)) || "";
        const expired = /jwt|session|token|expired|refresh/i.test(message) ||
            (error && (error.code === "PGRST301" || error.status === 401));
        if (!expired) return false;
        try { if (sb) await sb.auth.signOut(); } catch (e) { /* ignore */ }
        session = null;
        profile = null;
        clearLocalSession();
        toast("Your session expired. Please login again.", "error");
        setTimeout(function () {
            window.location.href = admin ? "admin-login.html" : "login.html";
        }, 900);
        return true;
    }

    async function loadProfile() {
        if (!session || !sb) return null;
        const result = await sb.from("profiles").select("*").eq("id", session.user.id).maybeSingle();
        if (result.error) console.warn("[profile] " + result.error.message);
        profile = result.data || {
            id: session.user.id,
            full_name: (session.user.user_metadata && session.user.user_metadata.full_name) || "",
            email: session.user.email,
            role: "user"
        };
        localStorage.setItem("userId", session.user.id);
        localStorage.setItem("fullName", profile.full_name || session.user.email || "User");
        return profile;
    }

    async function initAuth() {
        if (!sb) return null;
        try {
            const result = await sb.auth.getSession();
            session = (result.data && result.data.session) || null;
        } catch (e) {
            session = null;
        }
        sb.auth.onAuthStateChange(function (_event, newSession) {
            session = newSession || null;
            if (!session) profile = null;
        });
        if (session) await loadProfile();
        return session;
    }

    function setupNav() {
        const header = document.querySelector("header nav");
        const links = document.querySelector(".nav-links");
        if (!header || !links) return;
        if (!document.getElementById("nav-toggle") && window.innerWidth <= 768) {
            const toggle = document.createElement("button");
            toggle.id = "nav-toggle";
            toggle.className = "nav-toggle";
            toggle.setAttribute("aria-label", "Toggle navigation");
            toggle.setAttribute("aria-expanded", "false");
            toggle.textContent = "Menu";
            header.insertBefore(toggle, links);
            toggle.addEventListener("click", function () {
                const open = links.classList.toggle("nav-open");
                toggle.setAttribute("aria-expanded", open ? "true" : "false");
            });
        }
        const homeNav = document.getElementById("home-nav");
        if (homeNav && currentUser()) {
            const name = esc(localStorage.getItem("fullName") || "User");
            homeNav.innerHTML =
                '<a href="index.html">Home</a>' +
                '<a href="dashboard.html">Dashboard</a>' +
                '<a href="port-request.html">New Request</a>' +
                '<a href="track-request.html">Track</a>' +
                '<span class="nav-user">' + name + "</span>" +
                '<a href="#" id="logout-link">Logout</a>';
        }
    }

    function userRowHtml(r, withActions) {
        const id = esc(r.requestId);
        let html = "<tr>" +
            "<td>" + id + "</td>" +
            "<td>" + esc(r.mobile) + "</td>" +
            "<td>" + esc(r.currentNetwork) + "</td>" +
            "<td>" + esc(r.newNetwork) + "</td>" +
            "<td>" + statusBadge(r.status) + "</td>" +
            "<td>" + formatDate(r.submittedAt) + "</td>";
        if (withActions) {
            html += "<td>";
            if (r.status === "Pending") {
                html += '<button class="btn btn-reject btn-small" data-cancel-id="' + id + '">Cancel</button> ';
                html += '<button class="btn btn-small" data-edit-id="' + id +
                    '" data-current-network="' + esc(r.currentNetwork) +
                    '" data-new-network="' + esc(r.newNetwork) +
                    '" data-notes="' + esc(r.notes) + '">Edit</button>';
            } else {
                html += '<span class="muted">-</span>';
            }
            html += "</td>";
        }
        return html + "</tr>";
    }

    function adminRowHtml(r, compact) {
        const id = esc(r.requestId);
        let actions = "";
        if (r.status === "Pending") {
            actions = '<button class="btn btn-approve" data-action="Approved" data-id="' + id + '">Approve</button>' +
                '<button class="btn btn-reject" data-action="Rejected" data-id="' + id + '">Reject</button>';
        } else if (r.status === "Approved") {
            actions = '<button class="btn btn-complete" data-action="Completed" data-id="' + id + '">Complete</button>';
        } else if (r.status === "Rejected") {
            actions = '<button class="btn btn-small" data-action="Pending" data-id="' + id + '">Reopen</button>';
        }
        actions += '<button class="btn btn-secondary btn-small" data-history-id="' + id + '">History</button>';
        const buttons = '<div class="action-buttons">' + actions + "</div>";
        if (compact) {
            return "<tr><td>" + id + "</td><td>" + esc(r.userName || r.userId) + "</td><td>" +
                esc(r.mobile) + "</td><td>" + esc(r.currentNetwork) + " &rarr; " + esc(r.newNetwork) +
                "</td><td>" + statusBadge(r.status) + "</td><td>" + formatDate(r.submittedAt) +
                "</td><td>" + buttons + "</td></tr>";
        }
        return "<tr><td>" + id + "</td><td>" + esc(r.userName || r.userId) + "</td><td>" +
            esc(r.mobile) + "</td><td>" + esc(r.currentNetwork) + "</td><td>" + esc(r.newNetwork) +
            "</td><td>" + esc(r.upc || r.upcCode || "-") + "</td><td>" + statusBadge(r.status) +
            "</td><td>" + formatDate(r.submittedAt) + "</td><td>" + buttons + "</td></tr>";
    }

    function renderRows(tbody, rows, htmlFn, emptyMessage, columns) {
        if (!tbody) return;
        if (!rows || rows.length === 0) {
            tbody.innerHTML = '<tr><td colspan="' + columns + '" class="center">' + esc(emptyMessage) + "</td></tr>";
            return;
        }
        tbody.innerHTML = rows.map(htmlFn).join("");
    }

    function initRegister() {
        const form = document.getElementById("register-form");
        if (!form) return;
        form.addEventListener("submit", async function (event) {
            event.preventDefault();
            if (!backendReady()) return;
            const button = form.querySelector('button[type="submit"]');
            const fullName = document.getElementById("fullname").value.trim();
            const email = document.getElementById("email").value.trim();
            const mobile = document.getElementById("mobile").value.trim();
            const password = document.getElementById("password").value;
            const confirm = document.getElementById("confirm-password").value;

            if (fullName.length < 2) return toast("Please enter your full name.", "error");
            if (!/^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/.test(email)) {
                return toast("Please enter a valid email address.", "error");
            }
            if (!/^[0-9]{10,15}$/.test(mobile)) return toast("Mobile must be 10-15 digits.", "error");
            if (password.length < 8) return toast("Password must be at least 8 characters.", "error");
            if (password !== confirm) return toast("Passwords do not match.", "error");

            setLoading(button, true);
            try {
                const result = await sb.auth.signUp({
                    email: email,
                    password: password,
                    options: { data: { full_name: fullName, mobile: mobile } }
                });
                if (result.error) throw result.error;
                if (result.data.user && result.data.user.identities &&
                    result.data.user.identities.length === 0) {
                    throw new Error("This email is already registered. Please login.");
                }
                if (result.data.session) {
                    session = result.data.session;
                    await loadProfile();
                    toast("Registration successful.");
                } else {
                    toast("Account created. Check your email to confirm, then login.");
                }
                setTimeout(function () { window.location.href = "login.html"; }, 1100);
            } catch (error) {
                toast(error.message || "Registration failed.", "error");
                setLoading(button, false);
            }
        });
    }

    function initLogin() {
        const form = document.getElementById("login-form");
        if (!form) return;
        form.addEventListener("submit", async function (event) {
            event.preventDefault();
            if (!backendReady()) return;
            const button = form.querySelector('button[type="submit"]');
            const email = document.getElementById("email").value.trim();
            const password = document.getElementById("password").value;
            if (!email || !password) return toast("Email and password are required.", "error");

            setLoading(button, true);
            try {
                const result = await sb.auth.signInWithPassword({ email: email, password: password });
                if (result.error) throw result.error;
                session = result.data.session;
                await loadProfile();
                toast("Welcome back, " + (profile.full_name || "there") + "!");
                window.location.href = "dashboard.html";
            } catch (error) {
                toast(error.message || "Invalid email or password.", "error");
                setLoading(button, false, "Login");
            }
        });
    }

    function initPortRequest() {
        const form = document.getElementById("port-request-form");
        if (!form) return;
        if (!requireUser()) return;
        form.addEventListener("submit", async function (event) {
            event.preventDefault();
            if (!backendReady()) return;
            const button = form.querySelector('button[type="submit"]');
            const user = currentUser();
            const mobile = document.getElementById("mobile").value.trim();
            const currentNetwork = document.getElementById("current-network").value;
            const newNetwork = document.getElementById("new-network").value;
            const upc = document.getElementById("upc").value.trim();
            const notes = document.getElementById("notes").value.trim();

            if (!/^[0-9]{10,15}$/.test(mobile)) return toast("Enter a valid 10-15 digit mobile number.", "error");
            if (!currentNetwork || !newNetwork) return toast("Select both networks.", "error");
            if (currentNetwork === newNetwork) return toast("Current and new networks must differ.", "error");
            if (!/^[A-Za-z0-9-]{4,30}$/.test(upc)) return toast("UPC must be 4-30 letters, digits or dashes.", "error");
            if (notes.length > 1000) return toast("Notes must be 1000 characters or less.", "error");

            setLoading(button, true);
            try {
                const insert = await sb.from("mnp_requests").insert({
                    user_id: user.id,
                    mobile: mobile,
                    current_network: currentNetwork,
                    new_network: newNetwork,
                    upc_code: upc,
                    notes: notes ? notes : null,
                    status: "Pending"
                }).select("request_id").single();
                if (insert.error) throw insert.error;
                toast("Request submitted: " + insert.data.request_id);
                setTimeout(function () { window.location.href = "track-request.html"; }, 1000);
            } catch (error) {
                if (error && error.code === "23505") {
                    toast("You already have a Pending request for this number and route.", "error");
                } else {
                    await handleSbError(error, false);
                    toast(error.message || "Could not submit request.", "error");
                }
                setLoading(button, false, "Submit Request");
            }
        });
    }

    function initDashboard() {
        const greeting = document.getElementById("dashboard-name");
        if (greeting) greeting.textContent = "Hello, " + (localStorage.getItem("fullName") || "there");
        const body = document.getElementById("requests-body");
        if (!body) return;
        if (!requireUser()) {
            body.innerHTML = '<tr><td colspan="7" class="center">Please login to see your requests.</td></tr>';
            return;
        }
        sb.from("mnp_requests").select("*")
            .eq("user_id", session.user.id)
            .order("submitted_at", { ascending: false })
            .then(function (result) {
                if (result.error) throw result.error;
                const requests = (result.data || []).map(mapRequest);
                renderRows(body, requests, function (r) { return userRowHtml(r, true); },
                    "No requests yet.", 7);
                const count = document.getElementById("dashboard-count");
                if (count) count.textContent = "You have " + requests.length + " request(s).";
            })
            .catch(async function (error) {
                await handleSbError(error, false);
                body.innerHTML = '<tr><td colspan="7" class="center">Could not load requests.</td></tr>';
            });
    }

    function initTrack() {
        const trackForm = document.getElementById("track-form");
        if (trackForm && requireUser()) {
            trackForm.addEventListener("submit", async function (event) {
                event.preventDefault();
                if (!backendReady()) return;
                const button = trackForm.querySelector('button[type="submit"]');
                const requestId = document.getElementById("request-id").value.trim();
                const box = document.getElementById("track-result");
                if (!/^MNP-[A-Za-z0-9-]{4,28}$/.test(requestId)) {
                    box.classList.remove("hidden");
                    box.innerHTML = "<p>Enter a valid request ID, for example MNP-1A2B3C4D5E.</p>";
                    return;
                }
                box.classList.remove("hidden");
                box.innerHTML = "<p>Searching...</p>";
                setLoading(button, true);
                try {
                    const result = await sb.from("mnp_requests").select("*")
                        .eq("request_id", requestId)
                        .eq("user_id", session.user.id)
                        .maybeSingle();
                    if (result.error) throw result.error;
                    if (!result.data) throw new Error("Request ID not found");
                    const r = mapRequest(result.data);
                    box.className = "track-result";
                    box.innerHTML =
                        "<h3>" + esc(r.requestId) + " " + statusBadge(r.status) + "</h3>" +
                        "<p><strong>Mobile:</strong> " + esc(r.mobile) + "</p>" +
                        "<p><strong>Route:</strong> " + esc(r.currentNetwork) + " &rarr; " + esc(r.newNetwork) + "</p>" +
                        "<p><strong>UPC:</strong> " + esc(r.upc || r.upcCode || "-") + "</p>" +
                        "<p><strong>Submitted:</strong> " + formatDate(r.submittedAt) + "</p>" +
                        (r.notes ? "<p><strong>Notes:</strong> " + esc(r.notes) + "</p>" : "");
                } catch (error) {
                    await handleSbError(error, false);
                    box.className = "track-result error";
                    box.innerHTML = "<p>" + esc(error.message) + "</p>";
                } finally {
                    setLoading(button, false, "Track Request");
                }
            });
        }

        const tableBody = document.getElementById("track-table-body");
        if (tableBody) {
            if (!currentUser()) {
                tableBody.innerHTML = '<tr><td colspan="7" class="center">Please <a href="login.html">login</a> to see your requests.</td></tr>';
            } else {
                sb.from("mnp_requests").select("*")
                    .eq("user_id", session.user.id)
                    .order("submitted_at", { ascending: false })
                    .then(function (result) {
                        if (result.error) throw result.error;
                        const requests = (result.data || []).map(mapRequest);
                        renderRows(tableBody, requests, function (r) { return userRowHtml(r, true); },
                            "No requests found.", 7);
                        const count = document.getElementById("track-count");
                        if (count) count.textContent = "Showing " + requests.length + " request(s).";
                    })
                    .catch(async function (error) {
                        await handleSbError(error, false);
                        tableBody.innerHTML = '<tr><td colspan="7" class="center">Could not load requests.</td></tr>';
                    });
            }
        }
    }

    function initUserActions() {
        document.addEventListener("click", async function (event) {
            const cancelButton = event.target.closest("[data-cancel-id]");
            if (cancelButton) {
                if (!backendReady() || !requireUser()) return;
                const id = cancelButton.getAttribute("data-cancel-id");
                if (!await confirmAction("Cancel request " + id + "? This cannot be undone.")) return;
                setLoading(cancelButton, true);
                try {
                    const result = await sb.from("mnp_requests")
                        .update({ status: "Cancelled" })
                        .eq("request_id", id)
                        .eq("user_id", session.user.id)
                        .eq("status", "Pending")
                        .select("request_id");
                    if (result.error) throw result.error;
                    if (!result.data || result.data.length === 0) throw new Error("Only Pending requests can be cancelled.");
                    toast("Request " + id + " cancelled.");
                    window.location.reload();
                } catch (error) {
                    await handleSbError(error, false);
                    toast(error.message, "error");
                    setLoading(cancelButton, false, "Cancel");
                }
                return;
            }

            const editButton = event.target.closest("[data-edit-id]");
            if (editButton) {
                if (!backendReady() || !requireUser()) return;
                const id = editButton.getAttribute("data-edit-id");
                const answer = await dialog(
                    "<div class='form-group'><label for='edit-network'>New network</label>" +
                    "<input id='edit-network' value='" + esc(editButton.getAttribute("data-new-network")) + "'></div>" +
                    "<div class='form-group'><label for='edit-notes'>Notes</label>" +
                    "<textarea id='edit-notes' rows='3'>" + esc(editButton.getAttribute("data-notes")) + "</textarea></div>" +
                    "<div class='form-actions'><button class='btn btn-small' data-dialog-value='save'>Save</button>" +
                    "<button class='btn btn-secondary btn-small' data-dialog-value='no'>Cancel</button></div>",
                    "Edit request " + id);
                if (answer !== "save") return;
                const newNetwork = document.getElementById("edit-network").value.trim();
                const notes = document.getElementById("edit-notes").value.trim();
                if (newNetwork === editButton.getAttribute("data-new-network") && notes === editButton.getAttribute("data-notes")) {
                    return toast("No changes to save.");
                }
                try {
                    const result = await sb.from("mnp_requests")
                        .update({ new_network: newNetwork, notes: notes ? notes : null })
                        .eq("request_id", id)
                        .eq("user_id", session.user.id)
                        .eq("status", "Pending")
                        .select("request_id");
                    if (result.error) throw result.error;
                    if (!result.data || result.data.length === 0) throw new Error("Only Pending requests can be edited.");
                    toast("Request updated.");
                    window.location.reload();
                } catch (error) {
                    await handleSbError(error, false);
                    toast(error.message, "error");
                }
            }
        });
    }

    function initAdminLogin() {
        const form = document.getElementById("admin-login-form");
        if (!form) return;
        form.addEventListener("submit", async function (event) {
            event.preventDefault();
            if (!backendReady()) return;
            const button = form.querySelector('button[type="submit"]');
            const email = document.getElementById("email").value.trim();
            const password = document.getElementById("password").value;
            setLoading(button, true);
            try {
                const result = await sb.auth.signInWithPassword({ email: email, password: password });
                if (result.error) throw result.error;
                session = result.data.session;
                const prof = await loadProfile();
                if (!prof || prof.role !== "admin") {
                    try { await sb.auth.signOut(); } catch (e) { /* ignore */ }
                    session = null;
                    profile = null;
                    clearLocalSession();
                    throw new Error("This account does not have admin access.");
                }
                localStorage.setItem("adminUser", prof.full_name || email);
                toast("Admin login successful.");
                window.location.href = "admin-dashboard.html";
            } catch (error) {
                toast(error.message || "Admin login failed.", "error");
                setLoading(button, false, "Login as Admin");
            }
        });
    }

    function initAdminDashboard() {
        const nameEl = document.getElementById("admin-name");
        if (nameEl && currentAdmin()) nameEl.textContent = "Hello, " + (profile.full_name || "Admin");
        const body = document.getElementById("admin-latest-body");
        if (!body) return;
        if (!requireAdmin()) return;
        loadAdminLatest();
    }

    async function loadAdminLatest() {
        const body = document.getElementById("admin-latest-body");
        if (!body || !currentAdmin()) return;
        try {
            const result = await sb.from("mnp_requests")
                .select("*, profiles(full_name)")
                .order("submitted_at", { ascending: false })
                .limit(500);
            if (result.error) throw result.error;
            const requests = (result.data || []).map(mapRequest);
            ["total", "pending", "approved", "rejected", "completed", "cancelled"].forEach(function (key) {
                const element = document.getElementById("stat-" + key);
                if (!element) return;
                element.textContent = key === "total" ? requests.length
                    : requests.filter(function (r) { return r.status.toLowerCase() === key; }).length;
            });
            renderRows(body, requests.slice(0, 5), function (r) { return adminRowHtml(r, true); },
                "No requests yet.", 7);
        } catch (error) {
            if (!await handleSbError(error, true)) toast(error.message, "error");
        }
    }

    let adminCache = [];

    async function loadAdminRequests() {
        const tbody = document.getElementById("admin-requests-body");
        if (!tbody || !currentAdmin()) return;
        try {
            const result = await sb.from("mnp_requests")
                .select("*, profiles(full_name)")
                .order("submitted_at", { ascending: false })
                .limit(500);
            if (result.error) throw result.error;
            adminCache = (result.data || []).map(mapRequest);
            applyAdminFilter();
        } catch (error) {
            if (!await handleSbError(error, true)) toast(error.message, "error");
        }
    }

    function applyAdminFilter() {
        const tbody = document.getElementById("admin-requests-body");
        if (!tbody) return;
        const select = document.getElementById("status-filter");
        const search = document.getElementById("admin-search");
        const filter = select ? select.value : "All";
        const needle = search ? search.value.trim().toLowerCase() : "";
        let rows = adminCache;
        if (filter !== "All") rows = rows.filter(function (r) { return r.status === filter; });
        if (needle) {
            rows = rows.filter(function (r) {
                return [r.requestId, r.mobile, r.userName, r.upc, r.userId].some(function (value) {
                    return String(value == null ? "" : value).toLowerCase().indexOf(needle) !== -1;
                });
            });
        }
        renderRows(tbody, rows, function (r) { return adminRowHtml(r, false); }, "No requests found.", 9);
    }

    function initAdminRequests() {
        if (!document.getElementById("admin-requests-body")) return;
        if (!requireAdmin()) return;
        loadAdminRequests();
        const statusFilter = document.getElementById("status-filter");
        if (statusFilter) statusFilter.addEventListener("change", applyAdminFilter);
        const search = document.getElementById("admin-search");
        if (search) search.addEventListener("input", function () {
            clearTimeout(window.__adminSearchTimer);
            window.__adminSearchTimer = setTimeout(applyAdminFilter, 250);
        });
        const refresh = document.getElementById("refresh-btn");
        if (refresh) refresh.addEventListener("click", loadAdminRequests);
    }

    function initAdminActions() {
        document.addEventListener("click", async function (event) {
            const actionButton = event.target.closest("[data-action][data-id]");
            if (actionButton) {
                if (!backendReady() || !requireAdmin()) return;
                const id = actionButton.getAttribute("data-id");
                const status = actionButton.getAttribute("data-action");
                if (!await confirmAction("Change request " + id + " to " + status + "?")) return;
                setLoading(actionButton, true);
                try {
                    const result = await sb.from("mnp_requests")
                        .update({ status: status })
                        .eq("request_id", id)
                        .select("request_id");
                    if (result.error) throw result.error;
                    if (!result.data || result.data.length === 0) throw new Error("Request not found or not permitted.");
                    toast("Request " + id + " is now " + status + ".");
                    if (typeof loadAdminRequests === "function") loadAdminRequests();
                    if (typeof loadAdminLatest === "function") loadAdminLatest();
                } catch (error) {
                    if (!await handleSbError(error, true)) toast(error.message, "error");
                    setLoading(actionButton, false);
                }
                return;
            }

            const historyButton = event.target.closest("[data-history-id]");
            if (historyButton) {
                if (!backendReady() || !requireAdmin()) return;
                const id = historyButton.getAttribute("data-history-id");
                try {
                    const result = await sb.from("request_history")
                        .select("*")
                        .eq("request_id", id)
                        .order("changed_at", { ascending: true });
                    if (result.error) throw result.error;
                    const entries = result.data || [];
                    const list = entries.length
                        ? entries.map(function (entry) {
                            return "<li>" + statusBadge(entry.status) + " <span class='muted'>" +
                                esc(entry.changed_at) + " by " + esc(entry.changed_by) + "</span>" +
                                (entry.note ? "<br><span class='muted'>" + esc(entry.note) + "</span>" : "") + "</li>";
                        }).join("")
                        : "<li>No history found.</li>";
                    await dialog("<ul class='history-list'>" + list + "</ul>" +
                        "<div class='form-actions'><button class='btn btn-small' data-dialog-value='close'>Close</button></div>",
                        "History for " + id);
                } catch (error) {
                    if (!await handleSbError(error, true)) toast(error.message, "error");
                }
            }
        });
    }

    async function logout(isAdmin) {
        try { if (sb) await sb.auth.signOut(); } catch (e) { /* ignore */ }
        clearLocalSession();
        session = null;
        profile = null;
        window.location.href = isAdmin ? "admin-login.html" : "index.html";
    }

    function initLogoutLinks() {
        document.querySelectorAll("#logout-link").forEach(function (link) {
            link.addEventListener("click", function (event) { event.preventDefault(); logout(false); });
        });
        document.querySelectorAll("#admin-logout-link").forEach(function (link) {
            link.addEventListener("click", function (event) { event.preventDefault(); logout(true); });
        });
    }

    async function main() {
        if (!CONFIGURED) {
            toast("Supabase is not configured. Add your project URL and anon key to js/config.js (or Vercel env vars).", "error");
        }
        setupNav();
        await initAuth();
        setupNav();
        initRegister();
        initLogin();
        initPortRequest();
        initDashboard();
        initTrack();
        initUserActions();
        initAdminLogin();
        initAdminDashboard();
        initAdminRequests();
        initAdminActions();
        initLogoutLinks();
    }

    main();
})();
