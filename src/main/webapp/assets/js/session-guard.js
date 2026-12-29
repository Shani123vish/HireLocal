/*
 * Session guard. A browser shares ONE login cookie between all its tabs, so logging in as
 * another account in tab B silently changes tab A as well. This script notices that
 * (and expired sessions / server restarts) and stops the page from acting as the wrong user.
 *
 * Checks: right after load, every 5 seconds, and whenever the tab becomes visible again.
 */
(function () {
    var script = document.currentScript;
    var base = script.src.replace(/assets\/js\/session-guard\.js.*$/, "");

    var path = location.pathname;
    var folderRole = path.indexOf("/customer/") > -1 ? "CUSTOMER"
                   : path.indexOf("/worker/") > -1 ? "WORKER"
                   : path.indexOf("/admin/") > -1 ? "ADMIN" : null;

    var blocked = false;

    function block(message) {
        if (blocked) return;
        blocked = true;
        var box = document.createElement("div");
        box.style.cssText = "position:fixed;inset:0;background:rgba(17,24,39,.92);z-index:99999;display:flex;align-items:center;justify-content:center;padding:24px;font-family:sans-serif";
        box.innerHTML =
            '<div style="background:#fff;max-width:420px;border-radius:12px;padding:24px;text-align:center">' +
            '<p style="font-size:18px;font-weight:700;margin:0 0 8px">Please log in again</p>' +
            '<p style="color:#4b5563;font-size:14px;margin:0 0 6px"></p>' +
            '<p style="color:#6b7280;font-size:12px;margin:0 0 16px">Tip: one browser keeps one login for all its tabs. ' +
            'To use two accounts at once, use a different browser or an incognito window.</p>' +
            '<a href="' + base + 'login.html" style="display:inline-block;background:#1d4ed8;color:#fff;padding:10px 20px;border-radius:8px;font-weight:600;text-decoration:none">Go to login</a>' +
            '</div>';
        box.querySelector("p:nth-child(2)").textContent = message;
        document.body.appendChild(box);
    }

    function check() {
        if (blocked) return;
        fetch(base + "SessionServlet", { cache: "no-store" })
            .then(function (r) { return r.json(); })
            .then(function (d) {
                if (!d.userId) {
                    return block("Your session has ended (logged out, timed out, or the server restarted).");
                }
                var okRole = !folderRole || d.userRole === folderRole || (folderRole === "ADMIN" && d.userRole === "SUPER_ADMIN");
                if (!okRole) {
                    return block("This tab is now logged in as a " + d.userRole.toLowerCase() + " because you logged in with another account in a different tab.");
                }
                var saved = sessionStorage.getItem("hl_uid");
                if (saved === null) {
                    sessionStorage.setItem("hl_uid", String(d.userId));
                } else if (saved !== String(d.userId)) {
                    block("The account in this tab was changed by a login in another tab.");
                }
            })
            .catch(function () { /* server unreachable - try again next tick */ });
    }

    check();
    setInterval(check, 5000);
    document.addEventListener("visibilitychange", function () { if (!document.hidden) check(); });
})();