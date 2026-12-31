(() => {
  "use strict";

  const API_BASE = "/api/v1";
  const DEFAULT_PAGE_SIZE = 20;
  const LOOKUP_PAGE_SIZE = 100;
  const LOOKUP_MAX_PAGES = 10;

  const VIEW_TITLES = {
    overview: "Overview",
    products: "Products",
    categories: "Categories",
    warehouses: "Warehouses",
    stock: "Warehouse Stock",
    orders: "Orders",
    audit: "Audit Log",
  };

  const VALID_VIEWS = Object.keys(VIEW_TITLES);

  const EVENT_LABELS = {
    CATEGORY_CREATED: { label: "Category created", tone: "success" },
    WAREHOUSE_CREATED: { label: "Warehouse created", tone: "success" },
    PRODUCT_CREATED: { label: "Product created", tone: "success" },
    STOCK_CHANGED: { label: "Stock changed", tone: "warning" },
    ORDER_CREATED: { label: "Order created", tone: "primary" },
    ORDER_CANCELLED: { label: "Order cancelled", tone: "danger" },
  };

  // Auth credentials stay strictly in memory.
  let authorization = null;
  let currentUser = null;
  let activeView = "overview";
  let confirmAction = null;

  const pagination = {
    products: { page: 0, size: DEFAULT_PAGE_SIZE },
    categories: { page: 0, size: DEFAULT_PAGE_SIZE },
    warehouses: { page: 0, size: DEFAULT_PAGE_SIZE },
    stock: { page: 0, size: DEFAULT_PAGE_SIZE },
    orders: { page: 0, size: DEFAULT_PAGE_SIZE },
    audit: { page: 0, size: DEFAULT_PAGE_SIZE },
  };

  const lookup = {
    categories: null,
    products: null,
    warehouses: null,
  };

  let selectedWarehouseId = "";
  let currentStockRows = new Map();

  // The quantity the user saw when picking a product; sent as expectedOnHand.
  let stockSeen = null;
  let stockSeenSeq = 0;

  // Reused while the order content is unchanged, so a retry cannot create a second order.
  let pendingOrder = null;
  let orderInFlight = false;

  let warehouseTotal = 0;
  const knownProducts = new Map();
  const productSearchResults = new WeakMap();

  // Monotonic sequence counters prevent stale responses from overwriting current views.
  const reqSeq = {
    overview: 0,
    products: 0,
    categories: 0,
    warehouses: 0,
    stock: 0,
    orders: 0,
    audit: 0,
  };

  // --- DOM Helpers ---
  function $(id) {
    return document.getElementById(id);
  }

  function clearEl(node) {
    while (node.firstChild) {
      node.removeChild(node.firstChild);
    }
  }

  function el(tag, options, ...children) {
    const node = document.createElement(tag);
    if (options) {
      if (options.className) node.className = options.className;
      if (options.text !== undefined && options.text !== null) node.textContent = String(options.text);
      if (options.type) node.type = options.type;
      if (options.href) node.href = options.href;
      if (options.title) node.title = options.title;
      if (options.value !== undefined) node.value = String(options.value);
      if (options.id) node.id = options.id;
      if (options.name) node.name = options.name;
      if (options.placeholder) node.placeholder = options.placeholder;
      if (options.scope) node.scope = options.scope;
      if (options.disabled) node.disabled = true;
      if (options.required) node.required = true;
      if (options.attrs) {
        for (const [k, v] of Object.entries(options.attrs)) {
          if (v !== undefined && v !== null) node.setAttribute(k, String(v));
        }
      }
      if (options.onClick) node.addEventListener("click", options.onClick);
    }
    for (const child of children) {
      if (child === null || child === undefined || child === false) continue;
      if (typeof child === "string" || typeof child === "number") {
        node.appendChild(document.createTextNode(String(child)));
      } else {
        node.appendChild(child);
      }
    }
    return node;
  }

  function createBadge(text, tone) {
    return el("span", {
      className: `badge badge-${tone || "neutral"}`,
      text,
    });
  }

  function setInlineError(id, message) {
    const node = $(id);
    if (!node) return;
    if (!message) {
      node.hidden = true;
      node.textContent = "";
    } else {
      node.textContent = message;
      node.hidden = false;
    }
  }

  function showToast(message, tone) {
    const region = $("toast-region");
    const toast = el("div", {
      className: `toast ${tone ? "toast-" + tone : ""}`,
      text: message,
      attrs: { role: tone === "error" ? "alert" : "status" },
    });
    region.appendChild(toast);
    window.setTimeout(() => {
      if (toast.parentNode) toast.parentNode.removeChild(toast);
    }, 4500);
  }

  function renderLoading(container, label) {
    clearEl(container);
    container.appendChild(
      el(
        "div",
        { className: "state-box" },
        el("span", { className: "spinner", attrs: { "aria-hidden": "true" } }),
        el("p", { className: "state-text", text: label || "Loading…" })
      )
    );
  }

  function renderEmpty(container, title, message, actionBtn) {
    clearEl(container);
    const box = el(
      "div",
      { className: "state-box" },
      el("p", { className: "state-title", text: title }),
      el("p", { className: "state-text", text: message })
    );
    if (actionBtn) box.appendChild(actionBtn);
    container.appendChild(box);
  }

  function renderError(container, message, onRetry) {
    clearEl(container);
    const box = el(
      "div",
      { className: "state-box" },
      el("p", { className: "state-title", text: "Could not load data" }),
      el("p", { className: "state-text", text: message })
    );
    if (onRetry) {
      box.appendChild(
        el("button", {
          type: "button",
          className: "btn btn-secondary btn-sm",
          text: "Try again",
          onClick: onRetry,
        })
      );
    }
    container.appendChild(box);
  }

  function createTable(columns, rows) {
    const theadRow = el("tr");
    for (const col of columns) {
      theadRow.appendChild(
        el("th", {
          scope: "col",
          className: col.className || "",
          text: col.label,
        })
      );
    }
    const tbody = el("tbody");
    for (const row of rows) {
      const tr = el("tr");
      for (const cell of row) {
        tr.appendChild(cell);
      }
      tbody.appendChild(tr);
    }
    return el(
      "div",
      { className: "table-wrap" },
      el("table", { className: "data-table" }, el("thead", null, theadRow), tbody)
    );
  }

  function renderPagination(container, stateKey, data, onChange) {
    clearEl(container);
    if (!data) return;

    const total = Number(data.totalElements) || 0;
    const totalPages = Number(data.totalPages) || 0;
    const page = Number(data.page) || 0;
    const size = Number(data.size) || pagination[stateKey].size;

    const infoText =
      total === 0
        ? "0 results"
        : `Page ${page + 1} of ${Math.max(totalPages, 1)} · ${total.toLocaleString()} total`;

    const sizeSelect = el("select", {
      attrs: { "aria-label": "Rows per page" },
    });
    for (const opt of [10, 20, 50, 100]) {
      const option = el("option", { value: opt, text: String(opt) });
      if (opt === size) option.selected = true;
      sizeSelect.appendChild(option);
    }
    sizeSelect.addEventListener("change", () => {
      pagination[stateKey].size = Number(sizeSelect.value);
      pagination[stateKey].page = 0;
      onChange();
    });

    const prevBtn = el("button", {
      type: "button",
      className: "btn btn-secondary btn-sm",
      text: "Previous",
      disabled: page <= 0,
      onClick: () => {
        if (pagination[stateKey].page > 0) {
          pagination[stateKey].page -= 1;
          onChange();
        }
      },
    });

    const nextBtn = el("button", {
      type: "button",
      className: "btn btn-secondary btn-sm",
      text: "Next",
      disabled: totalPages === 0 || page + 1 >= totalPages,
      onClick: () => {
        if (page + 1 < totalPages) {
          pagination[stateKey].page += 1;
          onChange();
        }
      },
    });

    container.appendChild(
      el(
        "div",
        { className: "pagination" },
        el("span", { className: "pagination-info", text: infoText }),
        el(
          "div",
          { className: "pagination-controls" },
          el("label", { className: "pagination-size" }, "Rows", sizeSelect),
          prevBtn,
          nextBtn
        )
      )
    );
  }

  // --- Auth, CSRF, and API Client ---
  function encodeBasicAuth(username, password) {
    const bytes = new TextEncoder().encode(`${username}:${password}`);
    let binary = "";
    for (let i = 0; i < bytes.length; i += 1) {
      binary += String.fromCharCode(bytes[i]);
    }
    return "Basic " + btoa(binary);
  }

  function csrfToken() {
    const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/);
    if (!match) return null;
    try {
      return decodeURIComponent(match[1]);
    } catch (_err) {
      return match[1];
    }
  }

  async function api(method, path, body, authOverride, extraHeaders) {
    const authHeader = authOverride !== undefined ? authOverride : authorization;
    const headers = { ...extraHeaders };
    if (authHeader) headers.Authorization = authHeader;

    if (method !== "GET" && method !== "HEAD") {
      const token = csrfToken();
      if (token !== null) {
        headers["X-XSRF-TOKEN"] = token;
      }
    }
    if (body !== undefined) {
      headers["Content-Type"] = "application/json";
    }

    let response;
    try {
      response = await fetch(API_BASE + path, {
        method,
        headers,
        credentials: "same-origin",
        body: body === undefined ? undefined : JSON.stringify(body),
      });
    } catch (_err) {
      const err = new Error("Network error. Check your connection and try again.");
      err.status = 0;
      throw err;
    }

    if (!response.ok) {
      const err = new Error(`HTTP ${response.status}`);
      err.status = response.status;
      throw err;
    }

    const text = await response.text();
    if (!text) return null;
    try {
      return JSON.parse(text);
    } catch (_err) {
      const err = new Error("Unexpected response from server.");
      err.status = response.status;
      throw err;
    }
  }

  function errorMessageForStatus(status, context) {
    if (status === 0) return "Network error. Check your connection and try again.";
    if (status === 401) {
      return context === "login"
        ? "Invalid username or password."
        : "Authentication required or CSRF token rejected.";
    }
    if (status === 403) return "You do not have permission to perform this action.";
    if (status === 404) return "The requested resource was not found.";
    if (status === 409) {
      if (context === "warehouse") return "A warehouse with this code may already exist.";
      if (context === "product") return "A product with this SKU may already exist, or the category conflicts.";
      if (context === "stock") return "Stock cannot be updated due to a conflict (for example, quantity below reserved stock).";
      if (context === "order") return "Order conflicts with available stock or current state.";
      return "This change conflicts with existing data.";
    }
    if (status === 400) return "Invalid request. Please check your input values.";
    if (status >= 500) return "Server error. Please try again later.";
    return `Request failed (HTTP ${status}).`;
  }

  // Per docs/panel-api.md: CSRF failure returns 401. Check GET /me once without auto-retrying the write.
  async function describeWriteError(err, context) {
    if (err.status === 401 && authorization) {
      try {
        await api("GET", "/me");
        return "Your session is active, but the security token (CSRF) was missing or rejected. Please try submitting again.";
      } catch (meErr) {
        if (meErr.status === 401) {
          return "Your credentials were rejected. Please sign out and sign in again.";
        }
      }
    }
    return errorMessageForStatus(err.status, context);
  }

  // --- Roles ---
  function hasRole(role) {
    return Boolean(currentUser && Array.isArray(currentUser.roles) && currentUser.roles.includes(role));
  }

  function isAdmin() {
    return hasRole("ADMIN");
  }

  function canAdjustStock() {
    return hasRole("ADMIN") || hasRole("WAREHOUSE");
  }

  function canManageOrders() {
    return hasRole("ADMIN") || hasRole("SALES");
  }

  function applyRoleVisibility() {
    const nodes = document.querySelectorAll("[data-require-role]");
    for (const node of nodes) {
      const allowed = node
        .getAttribute("data-require-role")
        .split(",")
        .map((s) => s.trim())
        .some((r) => hasRole(r));
      node.hidden = !allowed;
    }

    const overviewGrid = document.querySelector(".overview-grid");
    if (overviewGrid) {
      overviewGrid.classList.toggle("overview-grid-single", !isAdmin());
    }
  }

  // --- Lookup Caches ---
  async function fetchAllItems(path) {
    const all = [];
    for (let page = 0; page < LOOKUP_MAX_PAGES; page += 1) {
      const data = await api("GET", `${path}?page=${page}&size=${LOOKUP_PAGE_SIZE}`);
      const items = Array.isArray(data.items) ? data.items : [];
      all.push(...items);
      if (path === "/warehouses") warehouseTotal = Number(data.totalElements) || 0;
      if (page + 1 >= (Number(data.totalPages) || 0) || items.length === 0) break;
    }
    return all;
  }

  async function ensureLookup(key, force) {
    if (!force && lookup[key] !== null) return lookup[key];
    const items = await fetchAllItems(`/${key}`);
    lookup[key] = items;
    if (key === "products") rememberProducts(items);
    return items;
  }

  function showWarehouseWarnings(shown) {
    const message =
      warehouseTotal > shown
        ? `Only the first ${shown.toLocaleString()} of ${warehouseTotal.toLocaleString()} warehouses are listed in the selector.`
        : "";
    setInlineError("stock-warehouse-warning", message);
    setInlineError("order-warehouse-warning", message);
  }

  // --- Product Picker ---
  function productOptionLabel(product) {
    return `${product.sku} — ${product.name}`;
  }

  function rememberProducts(items) {
    for (const item of items) knownProducts.set(item.id, item);
  }

  // Lists the active search results (or the default list) and never drops the current selection.
  function fillProductSelect(select, fallback) {
    const items = (productSearchResults.get(select) || fallback || []).slice();
    const selected = knownProducts.get(Number(select.value));
    if (selected && !items.some((item) => item.id === selected.id)) items.unshift(selected);
    populateSelect(select, items, "Select product…", productOptionLabel);
  }

  function selectProduct(select, product) {
    rememberProducts([product]);
    if (!Array.from(select.options).some((option) => option.value === String(product.id))) {
      select.appendChild(el("option", { value: product.id, text: productOptionLabel(product) }));
    }
    select.value = String(product.id);
  }

  function bindProductSearch(input, select, note) {
    let timer = 0;
    let seq = 0;

    function showNote(message) {
      note.textContent = message;
      note.hidden = !message;
    }

    async function search(query, current) {
      try {
        const data = await api("GET", `/products?page=0&size=${LOOKUP_PAGE_SIZE}&q=${encodeURIComponent(query)}`);
        if (current !== seq || !currentUser) return;
        const items = Array.isArray(data.items) ? data.items : [];
        const total = Number(data.totalElements) || 0;
        rememberProducts(items);
        productSearchResults.set(select, items);
        fillProductSelect(select, items);
        if (total === 0) showNote("No matching products.");
        else if (total > items.length) showNote(`Showing ${items.length} of ${total} matches. Refine the search.`);
        else showNote(`${total} match(es).`);
      } catch (err) {
        if (current === seq) showNote(errorMessageForStatus(err.status));
      }
    }

    input.addEventListener("input", () => {
      window.clearTimeout(timer);
      seq += 1;
      const current = seq;
      const query = input.value.trim();
      if (!query) {
        productSearchResults.delete(select);
        fillProductSelect(select, lookup.products);
        showNote("");
        return;
      }
      timer = window.setTimeout(() => search(query, current), 250);
    });

    // Enter in the search box must not submit the surrounding form.
    input.addEventListener("keydown", (event) => {
      if (event.key === "Enter") event.preventDefault();
    });
  }

  function invalidateLookup(key) {
    lookup[key] = null;
  }

  function findById(list, id) {
    if (!Array.isArray(list)) return null;
    return list.find((item) => item.id === id) || null;
  }

  function categoryLabel(id) {
    const match = findById(lookup.categories, id);
    return match ? match.name : `Category #${id}`;
  }

  function warehouseLabel(id) {
    const match = findById(lookup.warehouses, id);
    return match ? `${match.code} — ${match.name}` : `Warehouse #${id}`;
  }

  function productShortLabel(id) {
    const match = knownProducts.get(id);
    return match ? `${match.sku} (${match.name})` : `Product #${id}`;
  }

  // --- Formatting ---
  function formatTimestamp(iso) {
    if (!iso) return "—";
    const date = new Date(iso);
    if (Number.isNaN(date.getTime())) return String(iso);
    try {
      return new Intl.DateTimeFormat(undefined, {
        year: "numeric",
        month: "short",
        day: "2-digit",
        hour: "2-digit",
        minute: "2-digit",
        second: "2-digit",
      }).format(date);
    } catch (_err) {
      return String(iso);
    }
  }

  function eventMeta(eventType) {
    return EVENT_LABELS[eventType] || { label: eventType || "Event", tone: "neutral" };
  }

  // --- Navigation & Drawer ---
  function closeSidebar() {
    $("sidebar").classList.remove("is-open");
    $("sidebar-backdrop").hidden = true;
    $("menu-btn").setAttribute("aria-expanded", "false");
  }

  function toggleSidebar() {
    const sidebar = $("sidebar");
    const willOpen = !sidebar.classList.contains("is-open");
    sidebar.classList.toggle("is-open", willOpen);
    $("sidebar-backdrop").hidden = !willOpen;
    $("menu-btn").setAttribute("aria-expanded", String(willOpen));
    if (willOpen) {
      const closeBtn = $("sidebar-close-btn");
      if (closeBtn) closeBtn.focus();
    }
  }

  function resolveViewFromHash() {
    const raw = window.location.hash.replace(/^#/, "").trim().toLowerCase();
    if (VALID_VIEWS.includes(raw)) {
      if (raw === "audit" && !isAdmin()) return "overview";
      return raw;
    }
    return "overview";
  }

  function navigate(view, options) {
    if (!currentUser) return;
    let target = VALID_VIEWS.includes(view) ? view : "overview";
    if (target === "audit" && !isAdmin()) target = "overview";

    activeView = target;
    closeSidebar();

    if (!options || options.updateHash !== false) {
      if (window.location.hash !== `#${target}`) {
        window.location.hash = `#${target}`;
      }
    }

    for (const v of VALID_VIEWS) {
      const section = $(`view-${v}`);
      if (section) section.hidden = v !== target;
    }

    for (const link of document.querySelectorAll(".nav-link")) {
      const isActive = link.getAttribute("data-nav") === target;
      link.classList.toggle("is-active", isActive);
      if (isActive) {
        link.setAttribute("aria-current", "page");
      } else {
        link.removeAttribute("aria-current");
      }
    }

    $("page-title").textContent = VIEW_TITLES[target];

    if (options && options.focusMain) {
      $("main-content").focus();
    }

    loadView(target);
  }

  function loadView(view) {
    if (view === "overview") return loadOverview();
    if (view === "products") return loadProducts();
    if (view === "categories") return loadCategories();
    if (view === "warehouses") return loadWarehouses();
    if (view === "stock") return loadStock();
    if (view === "orders") return loadOrders();
    if (view === "audit") return loadAudit();
    return undefined;
  }

  // --- Confirmation Dialog ---
  function openConfirmDialog({ title, message, confirmText, cancelText, onConfirm }) {
    const dialog = $("confirm-dialog");
    $("confirm-dialog-title").textContent = title;
    $("confirm-dialog-message").textContent = message;
    $("confirm-ok-btn").textContent = confirmText || "Confirm";
    $("confirm-cancel-btn").textContent = cancelText || "Cancel";
    $("confirm-ok-btn").disabled = false;
    confirmAction = onConfirm;
    if (typeof dialog.showModal === "function") {
      dialog.showModal();
    }
  }

  function closeConfirmDialog() {
    const dialog = $("confirm-dialog");
    confirmAction = null;
    if (dialog.open) dialog.close();
  }

  // --- Select Population Helpers ---
  function populateSelect(selectEl, items, placeholder, labelFn, preserveValue) {
    const prev = preserveValue !== undefined ? String(preserveValue) : selectEl.value;
    clearEl(selectEl);
    selectEl.appendChild(el("option", { value: "", text: placeholder }));
    for (const item of items) {
      const opt = el("option", { value: String(item.id), text: labelFn(item) });
      if (String(item.id) === prev) opt.selected = true;
      selectEl.appendChild(opt);
    }
  }

  // --- Overview Screen ---
  function renderOverviewSkeletons() {
    const stats = $("overview-stats");
    clearEl(stats);
    const count = isAdmin() ? 5 : 4;
    for (let i = 0; i < count; i += 1) {
      stats.appendChild(
        el(
          "div",
          { className: "skeleton-card", attrs: { "aria-hidden": "true" } },
          el("div", { className: "skeleton-line skeleton-line-sm" }),
          el("div", { className: "skeleton-line skeleton-line-lg" })
        )
      );
    }
  }

  function renderStatCard(label, value, meta, targetView) {
    return el(
      "button",
      {
        type: "button",
        className: "stat-card",
        onClick: () => navigate(targetView, { focusMain: true }),
      },
      el("span", { className: "stat-label", text: label }),
      el("span", { className: "stat-value", text: Number(value).toLocaleString() }),
      el("span", { className: "stat-meta", text: meta })
    );
  }

  async function loadOverview() {
    const seq = ++reqSeq.overview;
    setInlineError("overview-error", "");
    renderOverviewSkeletons();
    renderLoading($("overview-recent-orders"), "Loading recent orders…");
    if (isAdmin()) {
      renderLoading($("overview-recent-audit"), "Loading recent events…");
    }

    const calls = [
      api("GET", "/products?page=0&size=1"),
      api("GET", "/categories?page=0&size=1"),
      api("GET", "/warehouses?page=0&size=1"),
      api("GET", "/orders?page=0&size=5"),
      ensureLookup("warehouses", false).catch(() => null),
      ensureLookup("products", false).catch(() => null),
    ];
    if (isAdmin()) {
      calls.push(api("GET", "/audit-events?page=0&size=5"));
    }

    try {
      const results = await Promise.all(calls);
      if (seq !== reqSeq.overview) return;

      const [products, categories, warehouses, orders, _whLookup, _pLookup, audit] = results;
      const stats = $("overview-stats");
      clearEl(stats);
      stats.appendChild(renderStatCard("Products", products.totalElements, "View catalog", "products"));
      stats.appendChild(renderStatCard("Categories", categories.totalElements, "Manage groups", "categories"));
      stats.appendChild(renderStatCard("Warehouses", warehouses.totalElements, "Check locations", "warehouses"));
      stats.appendChild(renderStatCard("Orders", orders.totalElements, "Track reservations", "orders"));
      if (isAdmin() && audit) {
        stats.appendChild(renderStatCard("Audit Events", audit.totalElements, "Inspect log", "audit"));
      }

      const orderItems = Array.isArray(orders.items) ? orders.items : [];
      const recentOrdersEl = $("overview-recent-orders");
      if (orderItems.length === 0) {
        renderEmpty(recentOrdersEl, "No orders yet", "Orders created by Sales or Admin will appear here.");
      } else {
        const rows = orderItems.map((order) => [
          el("td", { className: "cell-mono cell-strong", text: `#${order.id}` }),
          el("td", { text: warehouseLabel(order.warehouseId) }),
          el("td", {
            className: "cell-num",
            text: `${Array.isArray(order.items) ? order.items.length : 0} line(s)`,
          }),
          el(
            "td",
            { className: "cell-actions" },
            createBadge(order.status, order.status === "RESERVED" ? "primary" : "danger")
          ),
        ]);
        clearEl(recentOrdersEl);
        recentOrdersEl.appendChild(
          createTable(
            [
              { label: "Order" },
              { label: "Warehouse" },
              { label: "Lines", className: "cell-num" },
              { label: "Status", className: "cell-actions" },
            ],
            rows
          )
        );
      }

      if (isAdmin() && audit) {
        const auditItems = Array.isArray(audit.items) ? audit.items : [];
        const recentAuditEl = $("overview-recent-audit");
        if (auditItems.length === 0) {
          renderEmpty(recentAuditEl, "No audit events", "System changes will be logged here.");
        } else {
          const rows = auditItems.map((ev) => {
            const meta = eventMeta(ev.eventType);
            return [
              el("td", null, createBadge(meta.label, meta.tone)),
              el("td", { className: "cell-mono", text: ev.actor }),
              el("td", { className: "cell-muted", title: ev.occurredAt, text: formatTimestamp(ev.occurredAt) }),
            ];
          });
          clearEl(recentAuditEl);
          recentAuditEl.appendChild(
            createTable(
              [{ label: "Event" }, { label: "Actor" }, { label: "Occurred" }],
              rows
            )
          );
        }
      }
    } catch (err) {
      if (seq !== reqSeq.overview) return;
      const msg = errorMessageForStatus(err.status);
      setInlineError("overview-error", msg);
      clearEl($("overview-stats"));
      renderError($("overview-recent-orders"), msg, () => loadOverview());
      if (isAdmin()) {
        renderError($("overview-recent-audit"), msg, () => loadOverview());
      }
    }
  }

  // --- Categories Screen ---
  async function loadCategories() {
    const seq = ++reqSeq.categories;
    const body = $("categories-body");
    const foot = $("categories-pagination");
    renderLoading(body, "Loading categories…");
    clearEl(foot);

    const { page, size } = pagination.categories;
    try {
      const data = await api("GET", `/categories?page=${page}&size=${size}`);
      if (seq !== reqSeq.categories) return;

      $("categories-total-badge").textContent = `${Number(data.totalElements).toLocaleString()} total`;
      const items = Array.isArray(data.items) ? data.items : [];

      if (items.length === 0) {
        renderEmpty(
          body,
          page > 0 ? "No categories on this page" : "No categories yet",
          isAdmin()
            ? "Create your first category above to organize products."
            : "Categories created by an administrator will appear here."
        );
      } else {
        const rows = items.map((cat) => [
          el("td", { className: "cell-mono", text: `#${cat.id}` }),
          el("td", { className: "cell-strong", text: cat.name }),
        ]);
        clearEl(body);
        body.appendChild(createTable([{ label: "ID" }, { label: "Name" }], rows));
      }

      renderPagination(foot, "categories", data, loadCategories);
    } catch (err) {
      if (seq !== reqSeq.categories) return;
      $("categories-total-badge").textContent = "—";
      renderError(body, errorMessageForStatus(err.status), loadCategories);
    }
  }

  async function handleCreateCategory(event) {
    event.preventDefault();
    setInlineError("category-form-error", "");
    const input = $("category-name");
    const btn = $("category-submit-btn");
    const name = input.value.trim();

    if (!name) {
      setInlineError("category-form-error", "Please enter a category name.");
      input.focus();
      return;
    }

    btn.disabled = true;
    btn.textContent = "Creating…";
    try {
      const created = await api("POST", "/categories", { name });
      input.value = "";
      invalidateLookup("categories");
      showToast(`Created category "${created.name}" (#${created.id}).`, "success");
      await loadCategories();
    } catch (err) {
      const msg = await describeWriteError(err, "category");
      setInlineError("category-form-error", msg);
    } finally {
      btn.disabled = false;
      btn.textContent = "Create category";
    }
  }

  // --- Warehouses Screen ---
  async function loadWarehouses() {
    const seq = ++reqSeq.warehouses;
    const body = $("warehouses-body");
    const foot = $("warehouses-pagination");
    renderLoading(body, "Loading warehouses…");
    clearEl(foot);

    const { page, size } = pagination.warehouses;
    try {
      const data = await api("GET", `/warehouses?page=${page}&size=${size}`);
      if (seq !== reqSeq.warehouses) return;

      $("warehouses-total-badge").textContent = `${Number(data.totalElements).toLocaleString()} total`;
      const items = Array.isArray(data.items) ? data.items : [];

      if (items.length === 0) {
        renderEmpty(
          body,
          page > 0 ? "No warehouses on this page" : "No warehouses yet",
          isAdmin()
            ? "Create your first warehouse above to track inventory."
            : "Warehouses created by an administrator will appear here."
        );
      } else {
        const rows = items.map((wh) => [
          el("td", { className: "cell-mono", text: `#${wh.id}` }),
          el("td", { className: "cell-mono cell-strong", text: wh.code }),
          el("td", { text: wh.name }),
          el(
            "td",
            { className: "cell-actions" },
            el("button", {
              type: "button",
              className: "btn btn-secondary btn-sm",
              text: "View stock",
              onClick: () => {
                selectedWarehouseId = String(wh.id);
                pagination.stock.page = 0;
                navigate("stock", { focusMain: true });
              },
            })
          ),
        ]);
        clearEl(body);
        body.appendChild(
          createTable(
            [{ label: "ID" }, { label: "Code" }, { label: "Name" }, { label: "Action", className: "cell-actions" }],
            rows
          )
        );
      }

      renderPagination(foot, "warehouses", data, loadWarehouses);
    } catch (err) {
      if (seq !== reqSeq.warehouses) return;
      $("warehouses-total-badge").textContent = "—";
      renderError(body, errorMessageForStatus(err.status), loadWarehouses);
    }
  }

  async function handleCreateWarehouse(event) {
    event.preventDefault();
    setInlineError("warehouse-form-error", "");
    const codeInput = $("warehouse-code");
    const nameInput = $("warehouse-name");
    const btn = $("warehouse-submit-btn");
    const code = codeInput.value.trim();
    const name = nameInput.value.trim();

    if (!code) {
      setInlineError("warehouse-form-error", "Please enter a warehouse code.");
      codeInput.focus();
      return;
    }
    if (!name) {
      setInlineError("warehouse-form-error", "Please enter a warehouse name.");
      nameInput.focus();
      return;
    }

    btn.disabled = true;
    btn.textContent = "Creating…";
    try {
      const created = await api("POST", "/warehouses", { code, name });
      codeInput.value = "";
      nameInput.value = "";
      invalidateLookup("warehouses");
      showToast(`Created warehouse "${created.code}" (#${created.id}).`, "success");
      await loadWarehouses();
    } catch (err) {
      const msg = await describeWriteError(err, "warehouse");
      setInlineError("warehouse-form-error", msg);
    } finally {
      btn.disabled = false;
      btn.textContent = "Create warehouse";
    }
  }

  // --- Products Screen ---
  async function loadProducts() {
    const seq = ++reqSeq.products;
    const body = $("products-body");
    const foot = $("products-pagination");
    renderLoading(body, "Loading products…");
    clearEl(foot);

    const { page, size } = pagination.products;
    try {
      const [data, categories] = await Promise.all([
        api("GET", `/products?page=${page}&size=${size}`),
        ensureLookup("categories", false).catch(() => []),
      ]);
      if (seq !== reqSeq.products) return;

      if (isAdmin()) {
        const catSelect = $("product-category");
        populateSelect(catSelect, categories, "Select category…", (c) => `${c.name} (#${c.id})`);
        const hint = $("product-form-hint");
        const submitBtn = $("product-submit-btn");
        if (categories.length === 0) {
          hint.textContent = "Create at least one category before adding products.";
          hint.hidden = false;
          submitBtn.disabled = true;
        } else {
          hint.hidden = true;
          submitBtn.disabled = false;
        }
      }

      $("products-total-badge").textContent = `${Number(data.totalElements).toLocaleString()} total`;
      const items = Array.isArray(data.items) ? data.items : [];

      if (items.length === 0) {
        renderEmpty(
          body,
          page > 0 ? "No products on this page" : "No products yet",
          isAdmin()
            ? "Create your first product above once a category exists."
            : "Products added by an administrator will appear here."
        );
      } else {
        const rows = items.map((prod) => [
          el("td", { className: "cell-mono", text: `#${prod.id}` }),
          el("td", { className: "cell-mono cell-strong", text: prod.sku }),
          el("td", { text: prod.name }),
          el("td", null, createBadge(categoryLabel(prod.categoryId), "neutral")),
        ]);
        clearEl(body);
        body.appendChild(
          createTable([{ label: "ID" }, { label: "SKU" }, { label: "Name" }, { label: "Category" }], rows)
        );
      }

      renderPagination(foot, "products", data, loadProducts);
    } catch (err) {
      if (seq !== reqSeq.products) return;
      $("products-total-badge").textContent = "—";
      renderError(body, errorMessageForStatus(err.status), loadProducts);
    }
  }

  async function handleCreateProduct(event) {
    event.preventDefault();
    setInlineError("product-form-error", "");
    const skuInput = $("product-sku");
    const nameInput = $("product-name");
    const catSelect = $("product-category");
    const btn = $("product-submit-btn");

    const sku = skuInput.value.trim();
    const name = nameInput.value.trim();
    const categoryId = Number(catSelect.value);

    if (!sku) {
      setInlineError("product-form-error", "Please enter a SKU.");
      skuInput.focus();
      return;
    }
    if (!name) {
      setInlineError("product-form-error", "Please enter a product name.");
      nameInput.focus();
      return;
    }
    if (!Number.isInteger(categoryId) || categoryId <= 0) {
      setInlineError("product-form-error", "Please select a category.");
      catSelect.focus();
      return;
    }

    btn.disabled = true;
    btn.textContent = "Creating…";
    try {
      const created = await api("POST", "/products", { sku, name, categoryId });
      skuInput.value = "";
      nameInput.value = "";
      invalidateLookup("products");
      showToast(`Created product "${created.sku}" (#${created.id}).`, "success");
      await loadProducts();
    } catch (err) {
      const msg = await describeWriteError(err, "product");
      setInlineError("product-form-error", msg);
    } finally {
      btn.disabled = false;
      btn.textContent = "Create product";
    }
  }

  // --- Stock Screen ---
  function stockSeenMatchesSelection() {
    return Boolean(
      stockSeen &&
        stockSeen.warehouseId === selectedWarehouseId &&
        stockSeen.productId === Number($("stock-product-select").value)
    );
  }

  function updateStockFormHint() {
    if (!canAdjustStock()) return;
    const hint = $("stock-form-hint");
    if (stockSeenMatchesSelection()) {
      hint.textContent = `Current: ${stockSeen.onHand} on hand · ${stockSeen.reserved} reserved · ${stockSeen.available} available.`;
    } else {
      hint.textContent = "Sets the exact on-hand quantity for the selected product in this warehouse.";
    }
  }

  // Called when the selection changes (and after a save or conflict), never while submitting.
  async function captureStockSeen() {
    stockSeenSeq += 1;
    const seq = stockSeenSeq;
    const warehouseId = selectedWarehouseId;
    const productId = Number($("stock-product-select").value);
    stockSeen = null;
    updateStockFormHint();
    if (!warehouseId || !productId) return;

    let row = currentStockRows.get(productId);
    if (!row) {
      try {
        const data = await api(
          "GET",
          `/warehouses/${encodeURIComponent(warehouseId)}/stocks?productId=${encodeURIComponent(productId)}`
        );
        row = data.items[0] || { onHand: 0, reserved: 0, available: 0 };
      } catch (err) {
        if (seq === stockSeenSeq) setInlineError("stock-form-error", errorMessageForStatus(err.status));
        return;
      }
    }
    if (seq !== stockSeenSeq) return;
    stockSeen = {
      warehouseId,
      productId,
      onHand: row.onHand,
      reserved: row.reserved,
      available: row.available,
    };
    updateStockFormHint();
  }

  function isWholeNumberString(raw) {
    return /^\d+$/.test(raw);
  }

  async function loadStock() {
    const seq = ++reqSeq.stock;
    const body = $("stock-body");
    const foot = $("stock-pagination");
    currentStockRows = new Map();
    renderLoading(body, "Loading warehouse stock…");
    clearEl(foot);
    setInlineError("stock-form-error", "");

    try {
      const [warehouses, products] = await Promise.all([
        ensureLookup("warehouses", false),
        ensureLookup("products", false).catch(() => []),
      ]);
      if (seq !== reqSeq.stock) return;

      const whSelect = $("stock-warehouse-select");
      showWarehouseWarnings(warehouses.length);
      if (warehouses.length === 0) {
        selectedWarehouseId = "";
        populateSelect(whSelect, [], "No warehouses available", (w) => `${w.code} — ${w.name}`, "");
        $("stock-table-title").textContent = "Inventory levels";
        $("stock-total-badge").textContent = "0 items";
        renderEmpty(
          body,
          "No warehouses yet",
          isAdmin()
            ? "Create a warehouse first before viewing or adjusting stock."
            : "No warehouses have been configured yet."
        );
        if (canAdjustStock()) {
          $("stock-submit-btn").disabled = true;
          populateSelect($("stock-product-select"), [], "No products", (p) => p.sku, "");
        }
        return;
      }

      if (!selectedWarehouseId || !warehouses.some((w) => String(w.id) === selectedWarehouseId)) {
        selectedWarehouseId = String(warehouses[0].id);
      }

      populateSelect(whSelect, warehouses, "Select warehouse…", (w) => `${w.code} — ${w.name}`, selectedWarehouseId);

      const wh = warehouses.find((w) => String(w.id) === selectedWarehouseId);
      $("stock-table-title").textContent = wh ? `${wh.code} — ${wh.name}` : "Inventory levels";

      if (canAdjustStock()) {
        fillProductSelect($("stock-product-select"), products);
        $("stock-submit-btn").disabled = products.length === 0;
        if (products.length === 0) {
          $("stock-form-hint").textContent = "Create products first before setting stock levels.";
        } else {
          updateStockFormHint();
        }
      }

      const { page, size } = pagination.stock;
      const data = await api("GET", `/warehouses/${encodeURIComponent(selectedWarehouseId)}/stocks?page=${page}&size=${size}`);
      if (seq !== reqSeq.stock) return;

      $("stock-total-badge").textContent = `${Number(data.totalElements).toLocaleString()} item(s)`;
      const items = Array.isArray(data.items) ? data.items : [];
      currentStockRows = new Map(items.map((item) => [item.productId, item]));
      if (canAdjustStock() && !stockSeenMatchesSelection()) captureStockSeen();

      if (items.length === 0) {
        renderEmpty(
          body,
          page > 0 ? "No stock rows on this page" : "No stock recorded yet",
          canAdjustStock()
            ? "Use the form above to set the initial on-hand quantity for a product."
            : "Stock records for this warehouse will appear here."
        );
      } else {
        const columns = [
          { label: "SKU" },
          { label: "Product" },
          { label: "On hand", className: "cell-num" },
          { label: "Reserved", className: "cell-num" },
          { label: "Available", className: "cell-num" },
        ];
        if (canAdjustStock()) {
          columns.push({ label: "Action", className: "cell-actions" });
        }

        const rows = items.map((item) => {
          const availTone = item.available <= 0 ? "danger" : item.available <= 5 ? "warning" : "success";
          const cells = [
            el("td", { className: "cell-mono cell-strong", text: item.sku }),
            el("td", { text: item.name }),
            el("td", { className: "cell-num", text: item.onHand }),
            el("td", { className: "cell-num", text: item.reserved }),
            el("td", { className: "cell-num" }, createBadge(String(item.available), availTone)),
          ];
          if (canAdjustStock()) {
            cells.push(
              el(
                "td",
                { className: "cell-actions" },
                el("button", {
                  type: "button",
                  className: "btn btn-secondary btn-sm",
                  text: "Adjust",
                  onClick: () => {
                    selectProduct($("stock-product-select"), {
                      id: item.productId,
                      sku: item.sku,
                      name: item.name,
                    });
                    $("stock-quantity-input").value = String(item.onHand);
                    captureStockSeen();
                    $("stock-quantity-input").focus();
                    $("stock-quantity-input").select();
                  },
                })
              )
            );
          }
          return cells;
        });

        clearEl(body);
        body.appendChild(createTable(columns, rows));
      }

      renderPagination(foot, "stock", data, loadStock);
    } catch (err) {
      if (seq !== reqSeq.stock) return;
      $("stock-total-badge").textContent = "—";
      renderError(body, errorMessageForStatus(err.status), loadStock);
    }
  }

  async function handleAdjustStock(event) {
    event.preventDefault();
    setInlineError("stock-form-error", "");

    const warehouseId = Number(selectedWarehouseId);
    const productSelect = $("stock-product-select");
    const qtyInput = $("stock-quantity-input");
    const btn = $("stock-submit-btn");

    const productId = Number(productSelect.value);
    const rawQty = qtyInput.value.trim();
    const quantity = Number(rawQty);

    if (!Number.isInteger(warehouseId) || warehouseId <= 0) {
      setInlineError("stock-form-error", "Please select a warehouse.");
      return;
    }
    if (!Number.isInteger(productId) || productId <= 0) {
      setInlineError("stock-form-error", "Please select a product.");
      productSelect.focus();
      return;
    }
    if (!isWholeNumberString(rawQty) || !Number.isSafeInteger(quantity) || quantity < 0) {
      setInlineError("stock-form-error", "Quantity must be a whole number (0 or greater).");
      qtyInput.focus();
      return;
    }

    if (!stockSeenMatchesSelection()) {
      setInlineError("stock-form-error", "Current stock was not loaded yet. Check the value below, then save again.");
      captureStockSeen();
      return;
    }
    const expectedOnHand = stockSeen.onHand;

    btn.disabled = true;
    btn.textContent = "Saving…";
    try {
      await api("PUT", `/warehouses/${encodeURIComponent(warehouseId)}/stocks/${encodeURIComponent(productId)}`, {
        quantity,
        expectedOnHand,
      });
      showToast(`Stock updated to ${quantity} on hand.`, "success");
      stockSeen = null;
      await loadStock();
    } catch (err) {
      let msg = await describeWriteError(err, "stock");
      if (err.status === 409) {
        // Show the latest value; the user decides whether to save again.
        stockSeen = null;
        await loadStock();
        await captureStockSeen();
        if (stockSeen && stockSeen.onHand !== expectedOnHand) {
          msg = `Stock changed to ${stockSeen.onHand} on hand since you selected it. Review the quantity and save again.`;
        }
      }
      setInlineError("stock-form-error", msg);
    } finally {
      btn.disabled = false;
      btn.textContent = "Save quantity";
    }
  }

  // --- Orders Screen ---
  function syncOrderLineRemoveButtons() {
    const list = $("order-lines");
    const disable = list.children.length <= 1;
    for (const row of list.children) {
      const btn = row.querySelector("button");
      if (btn) btn.disabled = disable;
    }
  }

  function addOrderLineRow(products) {
    const list = $("order-lines");
    const row = el("div", { className: "order-line-row" });

    const prodSelect = el("select", {
      attrs: { "aria-label": "Product" },
    });
    fillProductSelect(prodSelect, products || lookup.products);

    const searchInput = el("input", {
      type: "search",
      placeholder: "Search SKU or name",
      attrs: { maxlength: "64", autocomplete: "off", "aria-label": "Search products" },
    });
    const searchNote = el("p", { className: "field-hint", attrs: { "aria-live": "polite" } });
    searchNote.hidden = true;
    bindProductSearch(searchInput, prodSelect, searchNote);

    const qtyInput = el("input", {
      type: "number",
      value: "1",
      placeholder: "Qty",
      attrs: {
        min: "1",
        step: "1",
        inputmode: "numeric",
        "aria-label": "Quantity",
      },
    });

    const removeBtn = el("button", {
      type: "button",
      className: "btn btn-ghost btn-icon",
      text: "×",
      title: "Remove line",
      attrs: { "aria-label": "Remove product line" },
      onClick: () => {
        if (list.children.length > 1) {
          list.removeChild(row);
          syncOrderLineRemoveButtons();
        }
      },
    });

    row.appendChild(el("div", { className: "product-picker" }, searchInput, prodSelect, searchNote));
    row.appendChild(qtyInput);
    row.appendChild(removeBtn);
    list.appendChild(row);
    syncOrderLineRemoveButtons();
  }

  function syncOrderFormSelects(warehouses, products) {
    if (!canManageOrders()) return;
    populateSelect(
      $("order-warehouse-select"),
      warehouses,
      "Select warehouse…",
      (w) => `${w.code} — ${w.name}`
    );

    const list = $("order-lines");
    if (list.children.length === 0) {
      addOrderLineRow(products);
    } else {
      for (const row of list.children) {
        const select = row.querySelector("select");
        if (select) {
          fillProductSelect(select, products);
        }
      }
    }

    const hint = $("order-form-hint");
    const submitBtn = $("order-submit-btn");
    const addBtn = $("add-order-line-btn");
    if (warehouses.length === 0 || products.length === 0) {
      hint.textContent = "At least one warehouse and one product are required to create an order.";
      hint.hidden = false;
      submitBtn.disabled = true;
      addBtn.disabled = true;
    } else {
      hint.hidden = true;
      submitBtn.disabled = orderInFlight;
      addBtn.disabled = false;
    }
    showWarehouseWarnings(warehouses.length);
  }

  // getRandomValues, unlike randomUUID, also works on plain-HTTP origins.
  function newIdempotencyKey() {
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
  }

  async function loadOrders() {
    const seq = ++reqSeq.orders;
    const body = $("orders-body");
    const foot = $("orders-pagination");
    renderLoading(body, "Loading orders…");
    clearEl(foot);

    const { page, size } = pagination.orders;
    try {
      const [data, warehouses, products] = await Promise.all([
        api("GET", `/orders?page=${page}&size=${size}`),
        ensureLookup("warehouses", false).catch(() => []),
        ensureLookup("products", false).catch(() => []),
      ]);
      if (seq !== reqSeq.orders) return;

      syncOrderFormSelects(warehouses, products);

      $("orders-total-badge").textContent = `${Number(data.totalElements).toLocaleString()} total`;
      const items = Array.isArray(data.items) ? data.items : [];

      if (items.length === 0) {
        renderEmpty(
          body,
          page > 0 ? "No orders on this page" : "No orders yet",
          canManageOrders()
            ? "Create your first order using the form above."
            : "Orders created by Sales or Admin will appear here."
        );
      } else {
        const columns = [
          { label: "Order" },
          { label: "Warehouse" },
          { label: "Items" },
          { label: "Status" },
        ];
        if (canManageOrders()) {
          columns.push({ label: "Action", className: "cell-actions" });
        }

        const rows = items.map((order) => {
          const lineList = el("ul", { className: "order-items-list" });
          const orderItems = Array.isArray(order.items) ? order.items : [];
          for (const line of orderItems) {
            lineList.appendChild(
              el("li", { text: `${productShortLabel(line.productId)} × ${line.quantity}` })
            );
          }

          const statusTone = order.status === "RESERVED" ? "primary" : "danger";
          const cells = [
            el("td", { className: "cell-mono cell-strong", text: `#${order.id}` }),
            el("td", { text: warehouseLabel(order.warehouseId) }),
            el("td", null, lineList),
            el("td", null, createBadge(order.status, statusTone)),
          ];

          if (canManageOrders()) {
            const actionCell = el("td", { className: "cell-actions" });
            if (order.status === "RESERVED") {
              actionCell.appendChild(
                el("button", {
                  type: "button",
                  className: "btn btn-danger-outline btn-sm",
                  text: "Cancel",
                  onClick: () => promptCancelOrder(order.id),
                })
              );
            } else {
              actionCell.appendChild(el("span", { className: "cell-muted", text: "—" }));
            }
            cells.push(actionCell);
          }

          return cells;
        });

        clearEl(body);
        body.appendChild(createTable(columns, rows));
      }

      renderPagination(foot, "orders", data, loadOrders);
    } catch (err) {
      if (seq !== reqSeq.orders) return;
      $("orders-total-badge").textContent = "—";
      renderError(body, errorMessageForStatus(err.status), loadOrders);
    }
  }

  async function handleCreateOrder(event) {
    event.preventDefault();
    if (orderInFlight) return;
    setInlineError("order-form-error", "");

    const whSelect = $("order-warehouse-select");
    const warehouseId = Number(whSelect.value);
    if (!Number.isInteger(warehouseId) || warehouseId <= 0) {
      setInlineError("order-form-error", "Please select a warehouse.");
      whSelect.focus();
      return;
    }

    const lineRows = Array.from($("order-lines").children);
    const items = [];
    const seen = new Set();

    for (const row of lineRows) {
      const prodSelect = row.querySelector("select");
      const qtyInput = row.querySelector("input[type='number']");
      const productId = Number(prodSelect.value);
      const rawQty = qtyInput.value.trim();
      const quantity = Number(rawQty);

      if (!Number.isInteger(productId) || productId <= 0) {
        setInlineError("order-form-error", "Select a product for every order line.");
        prodSelect.focus();
        return;
      }
      if (seen.has(productId)) {
        setInlineError("order-form-error", "Each product can only appear once per order. Combine duplicate lines.");
        prodSelect.focus();
        return;
      }
      if (!isWholeNumberString(rawQty) || !Number.isSafeInteger(quantity) || quantity < 1) {
        setInlineError("order-form-error", "Each order line quantity must be a whole number of at least 1.");
        qtyInput.focus();
        return;
      }
      seen.add(productId);
      items.push({ productId, quantity });
    }

    if (items.length === 0) {
      setInlineError("order-form-error", "Add at least one product line.");
      return;
    }

    const signature = JSON.stringify([warehouseId, [...items].sort((a, b) => a.productId - b.productId)]);
    if (!pendingOrder || pendingOrder.signature !== signature) {
      pendingOrder = { signature, key: newIdempotencyKey() };
    }

    const btn = $("order-submit-btn");
    orderInFlight = true;
    btn.disabled = true;
    btn.textContent = "Creating…";
    try {
      const created = await api("POST", "/orders", { warehouseId, items }, undefined, {
        "Idempotency-Key": pendingOrder.key,
      });
      pendingOrder = null;
      const lines = $("order-lines");
      clearEl(lines);
      addOrderLineRow(lookup.products || []);
      pagination.orders.page = 0;
      showToast(`Created order #${created.id}.`, "success");
      await loadOrders();
    } catch (err) {
      const msg = await describeWriteError(err, "order");
      setInlineError("order-form-error", msg);
    } finally {
      orderInFlight = false;
      btn.disabled = false;
      btn.textContent = "Create order";
    }
  }

  function promptCancelOrder(orderId) {
    openConfirmDialog({
      title: `Cancel order #${orderId}?`,
      message: "This will cancel the order and release its reserved stock. This action cannot be undone.",
      confirmText: "Cancel order",
      cancelText: "Keep order",
      onConfirm: async () => {
        const okBtn = $("confirm-ok-btn");
        okBtn.disabled = true;
        okBtn.textContent = "Cancelling…";
        try {
          await api("POST", `/orders/${encodeURIComponent(orderId)}/cancel`);
          closeConfirmDialog();
          showToast(`Order #${orderId} cancelled.`, "success");
          await loadOrders();
        } catch (err) {
          const msg = await describeWriteError(err, "order");
          closeConfirmDialog();
          showToast(msg, "error");
        }
      },
    });
  }

  // --- Audit Log Screen (ADMIN only) ---
  async function loadAudit() {
    if (!isAdmin()) {
      navigate("overview");
      return;
    }
    const seq = ++reqSeq.audit;
    const body = $("audit-body");
    const foot = $("audit-pagination");
    renderLoading(body, "Loading audit events…");
    clearEl(foot);

    const { page, size } = pagination.audit;
    try {
      const data = await api("GET", `/audit-events?page=${page}&size=${size}`);
      if (seq !== reqSeq.audit) return;

      $("audit-total-badge").textContent = `${Number(data.totalElements).toLocaleString()} total`;
      const items = Array.isArray(data.items) ? data.items : [];

      if (items.length === 0) {
        renderEmpty(
          body,
          page > 0 ? "No events on this page" : "No audit events yet",
          "Actions performed in StockFlow will be recorded here."
        );
      } else {
        const rows = items.map((ev) => {
          const meta = eventMeta(ev.eventType);
          return [
            el("td", { className: "cell-mono", text: `#${ev.id}` }),
            el("td", { className: "cell-muted", title: ev.occurredAt, text: formatTimestamp(ev.occurredAt) }),
            el("td", null, createBadge(meta.label, meta.tone)),
            el("td", { className: "cell-mono", text: ev.actor }),
            el("td", null, createBadge(ev.resourceType, "neutral")),
            el("td", { className: "cell-mono", text: ev.resourceId }),
          ];
        });
        clearEl(body);
        body.appendChild(
          createTable(
            [
              { label: "ID" },
              { label: "Occurred" },
              { label: "Event" },
              { label: "Actor" },
              { label: "Resource" },
              { label: "Resource ID" },
            ],
            rows
          )
        );
      }

      renderPagination(foot, "audit", data, loadAudit);
    } catch (err) {
      if (seq !== reqSeq.audit) return;
      $("audit-total-badge").textContent = "—";
      renderError(body, errorMessageForStatus(err.status), loadAudit);
    }
  }

  // --- Sign In / Sign Out ---
  function renderUserSummary() {
    const username = currentUser ? currentUser.username : "—";
    $("user-name").textContent = username;
    $("user-avatar").textContent = username.slice(0, 1).toUpperCase();

    const rolesEl = $("user-roles");
    clearEl(rolesEl);
    if (currentUser && Array.isArray(currentUser.roles)) {
      for (const role of currentUser.roles) {
        rolesEl.appendChild(createBadge(role, role === "ADMIN" ? "primary" : "neutral"));
      }
    }
  }

  function resetClientData() {
    lookup.categories = null;
    lookup.products = null;
    lookup.warehouses = null;
    selectedWarehouseId = "";
    currentStockRows = new Map();
    stockSeen = null;
    stockSeenSeq += 1;
    pendingOrder = null;
    warehouseTotal = 0;
    knownProducts.clear();
    productSearchResults.delete($("stock-product-select"));
    setInlineError("stock-product-search-note", "");
    showWarehouseWarnings(0);
    for (const key of Object.keys(pagination)) {
      pagination[key].page = 0;
      pagination[key].size = DEFAULT_PAGE_SIZE;
    }

    const containers = [
      "overview-stats",
      "overview-recent-orders",
      "overview-recent-audit",
      "products-body",
      "products-pagination",
      "categories-body",
      "categories-pagination",
      "warehouses-body",
      "warehouses-pagination",
      "stock-body",
      "stock-pagination",
      "orders-body",
      "orders-pagination",
      "order-lines",
      "audit-body",
      "audit-pagination",
      "user-roles",
    ];
    for (const id of containers) {
      const node = $(id);
      if (node) clearEl(node);
    }

    for (const badgeId of [
      "products-total-badge",
      "categories-total-badge",
      "warehouses-total-badge",
      "stock-total-badge",
      "orders-total-badge",
      "audit-total-badge",
    ]) {
      const badge = $(badgeId);
      if (badge) badge.textContent = "—";
    }
    $("stock-table-title").textContent = "Inventory levels";

    for (const selectId of [
      "product-category",
      "stock-warehouse-select",
      "stock-product-select",
      "order-warehouse-select",
    ]) {
      const select = $(selectId);
      if (select) populateSelect(select, [], "Select…", () => "", "");
    }

    for (const errId of [
      "overview-error",
      "product-form-error",
      "category-form-error",
      "warehouse-form-error",
      "stock-form-error",
      "order-form-error",
    ]) {
      setInlineError(errId, "");
    }

    $("product-form").reset();
    $("category-form").reset();
    $("warehouse-form").reset();
    $("stock-form").reset();
    $("order-form").reset();
  }

  async function handleLogin(event) {
    event.preventDefault();
    setInlineError("login-error", "");

    const usernameInput = $("login-username");
    const passwordInput = $("login-password");
    const submitBtn = $("login-submit-btn");

    const username = usernameInput.value.trim();
    const password = passwordInput.value;

    if (!username || !password) {
      setInlineError("login-error", "Please enter both username and password.");
      (!username ? usernameInput : passwordInput).focus();
      return;
    }

    submitBtn.disabled = true;
    submitBtn.textContent = "Signing in…";

    const candidateAuth = encodeBasicAuth(username, password);
    try {
      const me = await api("GET", "/me", undefined, candidateAuth);
      authorization = candidateAuth;
      currentUser = me;
      passwordInput.value = "";
      passwordInput.type = "password";
      $("toggle-password-btn").textContent = "Show";
      $("toggle-password-btn").setAttribute("aria-pressed", "false");
      $("toggle-password-btn").setAttribute("aria-label", "Show password");

      resetClientData();
      renderUserSummary();
      applyRoleVisibility();

      $("login-view").hidden = true;
      $("app-shell").hidden = false;
      navigate(resolveViewFromHash(), { focusMain: true });
    } catch (err) {
      authorization = null;
      currentUser = null;
      setInlineError("login-error", errorMessageForStatus(err.status, "login"));
      passwordInput.focus();
      passwordInput.select();
    } finally {
      submitBtn.disabled = false;
      submitBtn.textContent = "Sign in";
    }
  }

  function handleLogout() {
    closeConfirmDialog();
    closeSidebar();
    authorization = null;
    currentUser = null;
    resetClientData();

    for (const k of Object.keys(reqSeq)) {
      reqSeq[k] += 1;
    }

    $("app-shell").hidden = true;
    $("login-view").hidden = false;
    setInlineError("login-error", "");
    $("login-password").value = "";
    if (window.location.hash) {
      window.history.replaceState(null, "", window.location.pathname);
    }
    $("login-username").focus();
    showToast("Signed out. Credentials cleared from memory.");
  }

  // --- Event Binding ---
  function bindEvents() {
    $("login-form").addEventListener("submit", handleLogin);
    $("toggle-password-btn").addEventListener("click", () => {
      const input = $("login-password");
      const btn = $("toggle-password-btn");
      const showing = input.type === "text";
      input.type = showing ? "password" : "text";
      btn.textContent = showing ? "Show" : "Hide";
      btn.setAttribute("aria-pressed", String(!showing));
      btn.setAttribute("aria-label", showing ? "Show password" : "Hide password");
    });

    $("logout-btn").addEventListener("click", handleLogout);
    $("menu-btn").addEventListener("click", toggleSidebar);
    $("sidebar-close-btn").addEventListener("click", closeSidebar);
    $("sidebar-backdrop").addEventListener("click", closeSidebar);

    $("refresh-btn").addEventListener("click", () => {
      lookup.categories = null;
      lookup.products = null;
      lookup.warehouses = null;
      loadView(activeView);
    });

    for (const link of document.querySelectorAll(".nav-link")) {
      link.addEventListener("click", (event) => {
        event.preventDefault();
        navigate(link.getAttribute("data-nav"), { focusMain: true });
      });
    }

    for (const link of document.querySelectorAll("[data-nav-shortcut]")) {
      link.addEventListener("click", (event) => {
        event.preventDefault();
        navigate(link.getAttribute("data-nav-shortcut"), { focusMain: true });
      });
    }

    $("category-form").addEventListener("submit", handleCreateCategory);
    $("warehouse-form").addEventListener("submit", handleCreateWarehouse);
    $("product-form").addEventListener("submit", handleCreateProduct);
    $("stock-form").addEventListener("submit", handleAdjustStock);
    $("order-form").addEventListener("submit", handleCreateOrder);

    $("stock-warehouse-select").addEventListener("change", (event) => {
      selectedWarehouseId = event.target.value;
      pagination.stock.page = 0;
      loadStock();
    });

    $("stock-product-select").addEventListener("change", captureStockSeen);
    bindProductSearch($("stock-product-search"), $("stock-product-select"), $("stock-product-search-note"));
    $("add-order-line-btn").addEventListener("click", () => addOrderLineRow(lookup.products || []));

    $("confirm-cancel-btn").addEventListener("click", closeConfirmDialog);
    $("confirm-ok-btn").addEventListener("click", () => {
      if (typeof confirmAction === "function") confirmAction();
    });
    $("confirm-dialog").addEventListener("cancel", () => {
      confirmAction = null;
    });

    window.addEventListener("hashchange", () => {
      if (!currentUser) return;
      navigate(resolveViewFromHash(), { updateHash: false });
    });

    document.addEventListener("keydown", (event) => {
      if (event.key === "Escape" && $("sidebar").classList.contains("is-open")) {
        closeSidebar();
        $("menu-btn").focus();
      }
    });
  }

  bindEvents();
  $("login-username").focus();
})();
