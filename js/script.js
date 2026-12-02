// MNP Management System - frontend logic.
// Talks to the Java HttpServer via same-origin /api endpoints configured in js/config.js.

const API_BASE = (window.MNP_CONFIG && window.MNP_CONFIG.apiBase) || "/api";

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

function normalize(result) {
    if (result && typeof result === "object" && Object.prototype.hasOwnProperty.call(result, "success")) {
        if (!result.success) throw new Error(result.error || result.message || "Request failed");
        return result.data !== undefined ? result.data : result;
    }
    return result;
}

async function api(path, options) {
    const opts = Object.assign({}, options || {});
    const headers = Object.assign({}, opts.headers || {});
    if (opts.body !== undefined && !(opts.body instanceof FormData)) {
        headers["Content-Type"] = "application/json";
    }
    const token = path.indexOf("/admin") === 0
        ? localStorage.getItem("adminToken")
        : localStorage.getItem("userToken");
    if (token) headers[path.indexOf("/admin") === 0 ? "X-Admin-Token" : "X-User-Token"] = token;
    opts.headers = headers;

    let response;
    try {
        response = await fetch(API_BASE + path, opts);
    } catch (e) {
        throw new Error("Cannot reach the server. Please try again.");
    }
    let body = null;
    try { body = await response.json(); } catch (e) { body = null; }
    if (!response.ok) {
        const message = body && (body.error || body.message) ? (body.error || body.message)
            : "Request failed (" + response.status + ")";
        const error = new Error(message);
        error.status = response.status;
        throw error;
    }
    return normalize(body);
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

function currentUser() {
    const id = localStorage.getItem("userId");
    const token = localStorage.getItem("userToken");
    return id && token ? { id: id, token: token } : null;
}

function currentAdmin() {
    return localStorage.getItem("adminToken") ? true : false;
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

async function handleAuthError(error, admin) {
    if (error && error.status === 401) {
        toast("Your session expired. Please login again.", "error");
        ["userId", "fullName", "userToken", "adminToken", "adminUser", "adminUsername"]
            .forEach(function (key) { localStorage.removeItem(key); });
        setTimeout(function () {
            window.location.href = admin ? "admin-login.html" : "login.html";
        }, 900);
        return true;
    }
    return false;
}

// ---------- Registration ----------
const registerForm = document.getElementById("register-form");
if (registerForm) {
    registerForm.addEventListener("submit", async function (event) {
        event.preventDefault();
        const button = registerForm.querySelector('button[type="submit"]');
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
            const data = await api("/register", {
                method: "POST",
                body: JSON.stringify({ fullName: fullName, email: email, mobile: mobile, password: password })
            });
            toast(data && data.message ? data.message : "Registration successful. Please login.");
            setTimeout(function () { window.location.href = "login.html"; }, 900);
        } catch (error) {
            toast(error.message, "error");
            setLoading(button, false);
        }
    });
}

// ---------- Login ----------
const loginForm = document.getElementById("login-form");
if (loginForm) {
    loginForm.addEventListener("submit", async function (event) {
        event.preventDefault();
        const button = loginForm.querySelector('button[type="submit"]');
        const email = document.getElementById("email").value.trim();
        const password = document.getElementById("password").value;
        if (!email || !password) return toast("Email and password are required.", "error");

        setLoading(button, true);
        try {
            const data = await api("/login", {
                method: "POST",
                body: JSON.stringify({ email: email, password: password })
            });
            localStorage.setItem("userId", data.userId);
            localStorage.setItem("fullName", data.fullName);
            localStorage.setItem("userToken", data.token);
            toast("Welcome back, " + data.fullName + "!");
            window.location.href = "dashboard.html";
        } catch (error) {
            toast(error.message, "error");
            setLoading(button, false, "Login");
        }
    });
}

// ---------- New port request ----------
const portForm = document.getElementById("port-request-form");
if (portForm) {
    if (requireUser()) {
        portForm.addEventListener("submit", async function (event) {
            event.preventDefault();
            const button = portForm.querySelector('button[type="submit"]');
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
                const data = await api("/port-request", {
                    method: "POST",
                    body: JSON.stringify({
                        userId: Number(user.id), mobile: mobile, currentNetwork: currentNetwork,
                        newNetwork: newNetwork, upc: upc, notes: notes
                    })
                });
                toast("Request submitted: " + data.requestId);
                setTimeout(function () { window.location.href = "track-request.html"; }, 900);
            } catch (error) {
                await handleAuthError(error, false);
                toast(error.message, "error");
                setLoading(button, false, "Submit Request");
            }
        });
    }
}

// ---------- User dashboard ----------
const greeting = document.getElementById("dashboard-name");
if (greeting) greeting.textContent = "Hello, " + (localStorage.getItem("fullName") || "there");

const requestsBody = document.getElementById("requests-body");
if (requestsBody && requireUser()) {
    api("/port-request?userId=" + encodeURIComponent(currentUser().id))
        .then(function (requests) {
            renderRows(requestsBody, requests, function (r) { return userRowHtml(r, true); },
                "No requests yet.", 7);
            const count = document.getElementById("dashboard-count");
            if (count) count.textContent = "You have " + (requests.length || 0) + " request(s).";
        })
        .catch(function (error) {
            handleAuthError(error, false);
            requestsBody.innerHTML = '<tr><td colspan="7" class="center">Could not load requests.</td></tr>';
        });
}

// ---------- Tracking ----------
const trackForm = document.getElementById("track-form");
if (trackForm && requireUser()) {
    trackForm.addEventListener("submit", async function (event) {
        event.preventDefault();
        const button = trackForm.querySelector('button[type="submit"]');
        const requestId = document.getElementById("request-id").value.trim();
        const box = document.getElementById("track-result");
        if (!/^MNP-[A-Za-z0-9-]{4,28}$/.test(requestId)) {
            box.classList.remove("hidden");
            box.innerHTML = "<p>Enter a valid request ID, for example MNP-1001.</p>";
            return;
        }
        box.classList.remove("hidden");
        box.innerHTML = "<p>Searching...</p>";
        setLoading(button, true);
        try {
            const query = "?userId=" + encodeURIComponent(currentUser().id) +
                "&requestId=" + encodeURIComponent(requestId);
            const r = await api("/port-request" + query);
            box.className = "track-result";
            box.innerHTML =
                "<h3>" + esc(r.requestId) + " " + statusBadge(r.status) + "</h3>" +
                "<p><strong>Mobile:</strong> " + esc(r.mobile) + "</p>" +
                "<p><strong>Route:</strong> " + esc(r.currentNetwork) + " &rarr; " + esc(r.newNetwork) + "</p>" +
                "<p><strong>UPC:</strong> " + esc(r.upc || r.upcCode || "-") + "</p>" +
                "<p><strong>Submitted:</strong> " + formatDate(r.submittedAt) + "</p>" +
                (r.notes ? "<p><strong>Notes:</strong> " + esc(r.notes) + "</p>" : "");
        } catch (error) {
            await handleAuthError(error, false);
            box.className = "track-result error";
            box.innerHTML = "<p>" + esc(error.message) + "</p>";
        } finally {
            setLoading(button, false, "Track Request");
        }
    });
}

const trackTableBody = document.getElementById("track-table-body");
if (trackTableBody) {
    if (!currentUser()) {
        trackTableBody.innerHTML = '<tr><td colspan="7" class="center">Please <a href="login.html">login</a> to see your requests.</td></tr>';
    } else {
        api("/port-request?userId=" + encodeURIComponent(currentUser().id))
            .then(function (requests) {
                renderRows(trackTableBody, requests, function (r) { return userRowHtml(r, true); },
                    "No requests found.", 7);
                const count = document.getElementById("track-count");
                if (count) count.textContent = "Showing " + (requests.length || 0) + " request(s).";
            })
            .catch(function (error) {
                handleAuthError(error, false);
                trackTableBody.innerHTML = '<tr><td colspan="7" class="center">Could not load requests.</td></tr>';
            });
    }
}

// ---------- User actions: cancel and edit ----------
document.addEventListener("click", async function (event) {
    const cancelButton = event.target.closest("[data-cancel-id]");
    if (cancelButton) {
        const id = cancelButton.getAttribute("data-cancel-id");
        if (!await confirmAction("Cancel request " + id + "? This cannot be undone.")) return;
        setLoading(cancelButton, true);
        try {
            await api("/port-request?requestId=" + encodeURIComponent(id) +
                "&userId=" + encodeURIComponent(currentUser().id), { method: "DELETE" });
            toast("Request " + id + " cancelled.");
            window.location.reload();
        } catch (error) {
            await handleAuthError(error, false);
            toast(error.message, "error");
            setLoading(cancelButton, false, "Cancel");
        }
        return;
    }

    const editButton = event.target.closest("[data-edit-id]");
    if (editButton) {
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
            await api("/port-request?requestId=" + encodeURIComponent(id) +
                "&userId=" + encodeURIComponent(currentUser().id), {
                method: "PUT",
                body: JSON.stringify({ newNetwork: newNetwork, notes: notes })
            });
            toast("Request updated.");
            window.location.reload();
        } catch (error) {
            await handleAuthError(error, false);
            toast(error.message, "error");
        }
    }
});

// ---------- Admin login ----------
const adminLoginForm = document.getElementById("admin-login-form");
if (adminLoginForm) {
    adminLoginForm.addEventListener("submit", async function (event) {
        event.preventDefault();
        const button = adminLoginForm.querySelector('button[type="submit"]');
        const username = document.getElementById("username").value.trim();
        const password = document.getElementById("password").value;
        setLoading(button, true);
        try {
            const data = await api("/admin-login", {
                method: "POST",
                body: JSON.stringify({ username: username, password: password })
            });
            localStorage.setItem("adminUser", data.fullName || username);
            localStorage.setItem("adminToken", data.adminToken);
            toast("Admin login successful.");
            window.location.href = "admin-dashboard.html";
        } catch (error) {
            toast(error.message, "error");
            setLoading(button, false, "Login as Admin");
        }
    });
}

const adminName = document.getElementById("admin-name");
if (adminName && currentAdmin()) adminName.textContent = "Hello, " + (localStorage.getItem("adminUser") || "Admin");

let adminCache = [];

async function loadAdminRequests() {
    const tbody = document.getElementById("admin-requests-body");
    if (!tbody || !requireAdmin(false) || !currentAdmin()) return;
    const search = document.getElementById("admin-search");
    const query = "?limit=500" + (search && search.value.trim()
        ? "&search=" + encodeURIComponent(search.value.trim()) : "");
    try {
        adminCache = await api("/admin-requests" + query);
        applyAdminFilter();
    } catch (error) {
        if (!await handleAuthError(error, true)) toast(error.message, "error");
    }
}

function applyAdminFilter() {
    const tbody = document.getElementById("admin-requests-body");
    if (!tbody) return;
    const select = document.getElementById("status-filter");
    const filter = select ? select.value : "All";
    const rows = filter === "All" ? adminCache
        : adminCache.filter(function (r) { return r.status === filter; });
    renderRows(tbody, rows, function (r) { return adminRowHtml(r, false); },
        "No requests found.", 9);
}

const adminLatestBody = document.getElementById("admin-latest-body");
async function loadAdminLatest() {
    if (!adminLatestBody || !currentAdmin()) return;
    try {
        const requests = await api("/admin-requests?limit=500");
        adminCache = requests;
        ["total", "pending", "approved", "rejected", "completed", "cancelled"].forEach(function (key) {
            const element = document.getElementById("stat-" + key);
            if (!element) return;
            element.textContent = key === "total" ? requests.length
                : requests.filter(function (r) {
                    return r.status.toLowerCase() === key;
                }).length;
        });
        renderRows(adminLatestBody, requests.slice(0, 5), function (r) { return adminRowHtml(r, true); },
            "No requests yet.", 7);
    } catch (error) {
        if (!await handleAuthError(error, true)) toast(error.message, "error");
    }
}
if (adminLatestBody) {
    if (requireAdmin()) loadAdminLatest();
}

if (document.getElementById("admin-requests-body")) {
    if (requireAdmin()) {
        loadAdminRequests();
        const statusFilter = document.getElementById("status-filter");
        if (statusFilter) statusFilter.addEventListener("change", applyAdminFilter);
        const search = document.getElementById("admin-search");
        if (search) search.addEventListener("input", function () {
            clearTimeout(window.__adminSearchTimer);
            window.__adminSearchTimer = setTimeout(loadAdminRequests, 350);
        });
        const refresh = document.getElementById("refresh-btn");
        if (refresh) refresh.addEventListener("click", loadAdminRequests);
    }
}

document.addEventListener("click", async function (event) {
    const actionButton = event.target.closest("[data-action][data-id]");
    if (actionButton) {
        const id = actionButton.getAttribute("data-id");
        const status = actionButton.getAttribute("data-action");
        if (!await confirmAction("Change request " + id + " to " + status + "?")) return;
        setLoading(actionButton, true);
        try {
            await api("/admin-update", {
                method: "POST",
                body: JSON.stringify({ requestId: id, status: status })
            });
            toast("Request " + id + " is now " + status + ".");
            if (typeof loadAdminRequests === "function") loadAdminRequests();
            if (typeof loadAdminLatest === "function") loadAdminLatest();
        } catch (error) {
            if (!await handleAuthError(error, true)) toast(error.message, "error");
            setLoading(actionButton, false);
        }
        return;
    }

    const historyButton = event.target.closest("[data-history-id]");
    if (historyButton) {
        const id = historyButton.getAttribute("data-history-id");
        try {
            const entries = await api("/admin-history?requestId=" + encodeURIComponent(id));
            const list = entries.length
                ? entries.map(function (entry) {
                    return "<li>" + statusBadge(entry.status) + " <span class='muted'>" +
                        esc(entry.changedAt) + " by " + esc(entry.changedBy) + "</span>" +
                        (entry.note ? "<br><span class='muted'>" + esc(entry.note) + "</span>" : "") + "</li>";
                }).join("")
                : "<li>No history found.</li>";
            await dialog("<ul class='history-list'>" + list + "</ul>" +
                "<div class='form-actions'><button class='btn btn-small' data-dialog-value='close'>Close</button></div>",
                "History for " + id);
        } catch (error) {
            if (!await handleAuthError(error, true)) toast(error.message, "error");
        }
    }
});

// ---------- Logout (revokes the server-side token as well) ----------
async function logout(isAdmin) {
    try {
        await api(isAdmin ? "/admin-logout" : "/logout", { method: "POST" });
    } catch (e) {
        // Clear the local session even if the server is unreachable.
    }
    localStorage.removeItem(isAdmin ? "adminToken" : "userToken");
    localStorage.removeItem(isAdmin ? "adminUser" : "userId");
    localStorage.removeItem(isAdmin ? "adminUsername" : "fullName");
    window.location.href = isAdmin ? "admin-login.html" : "index.html";
}

document.querySelectorAll("#logout-link").forEach(function (link) {
    link.addEventListener("click", function (event) { event.preventDefault(); logout(false); });
});
document.querySelectorAll("#admin-logout-link").forEach(function (link) {
    link.addEventListener("click", function (event) { event.preventDefault(); logout(true); });
});

setupNav();
