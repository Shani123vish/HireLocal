/*
 * Fills the City / Category <select>s from the database (CatalogServlet), so cities and
 * categories added by the admin show up everywhere. If the request fails, the options
 * already written in the page stay as they are.
 *
 * Works on: select#cityId, select#categoryId, select#skillCategoryId
 */
(function () {
    var script = document.currentScript;
    var base = script.src.replace(/assets\/js\/catalog\.js.*$/, "");

    function fill(select, items) {
        if (!select || !items || items.length === 0) return;
        var previous = select.value;
        select.innerHTML = "";
        items.forEach(function (item) {
            var opt = document.createElement("option");
            opt.value = item.id;
            opt.textContent = item.name;
            select.appendChild(opt);
        });
        if (previous && select.querySelector('option[value="' + previous + '"]')) select.value = previous;
    }

    fetch(base + "CatalogServlet?action=public")
        .then(function (r) { return r.json(); })
        .then(function (data) {
            if (!data.success) return;
            fill(document.getElementById("cityId"), data.cities);
            fill(document.getElementById("categoryId"), data.categories);
            fill(document.getElementById("skillCategoryId"), data.categories);
        })
        .catch(function () { /* keep the built-in options */ });
})();