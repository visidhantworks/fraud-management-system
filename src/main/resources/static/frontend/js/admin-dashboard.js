let pageTransactions = [];
let currentPage = 0;
let adminCursors = [""];
let summaryPending = true;
let riskPolicy;
let activeRequest = null;
let searchTimer;

document.addEventListener("DOMContentLoaded", () => {

  const user = requireAuth("ADMIN");

  if (!user) return;

  setAdminIdentity(user);

  bindControls();

  requestTransactions();

});

function setAdminIdentity(user) {

  const name = user.name || "Admin";

  const initial = name.charAt(0).toUpperCase();

  document.getElementById("sidebarName").textContent = name;

  document.getElementById("sidebarRole").textContent =
    user.role || "ADMIN";

  document.getElementById("sidebarAvatar").textContent = initial;

  document.getElementById("topAvatar").textContent = initial;

}

function bindControls() {

  document.getElementById("searchInput").addEventListener("input", () => {
    clearTimeout(searchTimer);
    searchTimer = setTimeout(() => requestTransactions(), 250);
  });

  ["statusFilter", "riskSort", "dateSort"].forEach(id => {
    document.getElementById(id).addEventListener("change", () => requestTransactions());
  });

  document.getElementById("refreshTransactions").addEventListener("click", () => {
    summaryPending = true;
    requestTransactions();
  });
  document.getElementById("adminPreviousPage").addEventListener("click", () => requestTransactions(currentPage - 1));
  document.getElementById("adminNextPage").addEventListener("click", () => requestTransactions(currentPage + 1));

  /*
   * Behavior modal controls
   */

  document
    .getElementById("behaviorModalClose")
    .addEventListener("click", closeBehaviorModal);

  document
    .getElementById("behaviorModalCloseButton")
    .addEventListener("click", closeBehaviorModal);

  document
    .getElementById("behaviorModalOverlay")
    .addEventListener("click", event => {

      if (event.target.id === "behaviorModalOverlay") {

        closeBehaviorModal();

      }

    });

  // Native dialogs handle Escape and focus restoration. Release scroll locking
  // for every closing route, including the built-in cancel action.
  document.getElementById("behaviorModalOverlay").addEventListener("close", () => {
    document.body.style.overflow = "";
  });

}

// DOM event listeners must return synchronously. Handle unexpected setup failures
// rather than discarding a rejected promise returned by the asynchronous loader.
function requestTransactions(page = 0) {
  loadTransactions(page).catch(error => {
    showAdminAlert(error?.message || "Could not load transactions.", "error");
  });
}

async function loadTransactions(page = 0) {
  if (page === 0) adminCursors = [""];
  if (page < 0 || adminCursors[page] === undefined) return;
  const cursor = adminCursors[page];
  clearTimeout(searchTimer);
  activeRequest?.abort();
  const request = new AbortController();
  activeRequest = request;

  setLoading(true);
  hideAdminAlert();
  document.getElementById("adminPagination").classList.add("hidden");

  const params = {
    page, cursor,
    query: document.getElementById("searchInput").value.trim(),
    riskSort: document.getElementById("riskSort").value,
    dateSort: document.getElementById("dateSort").value,
    includeSummary: summaryPending
  };
  const status = document.getElementById("statusFilter").value;
  if (status !== "ALL") params.status = status;

  try {
    const response = await API.getAdminTransactionPage(params, request.signal);
    if (request !== activeRequest) return;

    pageTransactions = response.transactions;
    currentPage = page;
    adminCursors = adminCursors.slice(0, page + 1);
    if (response.hasNext && response.nextCursor) adminCursors[page + 1] = response.nextCursor;
    if (response.summary) {
      updateStats(response.summary);
      summaryPending = false;
    }
    renderTable(pageTransactions);
    document.getElementById("adminPreviousPage").disabled = currentPage === 0;
    document.getElementById("adminNextPage").disabled = !response.nextCursor;
    document.getElementById("adminPageNumber").textContent = `Page ${currentPage + 1}`;
    document.getElementById("adminPagination").classList.toggle("hidden", !currentPage && !response.hasNext);
  } catch (error) {
    if (request !== activeRequest) return;

    pageTransactions = [];
    showAdminAlert(error.message || "Could not load transactions.", "error");
  } finally {
    if (request === activeRequest) setLoading(false);
  }
}

function updateStats(summary) {
  riskPolicy = summary;
  const {challengeThreshold, blockThreshold} = summary;
  document.getElementById("highRiskLabel").textContent = `Combined risk ≥ ${challengeThreshold}`;
  document.getElementById("riskPolicy").textContent =
    `With a valid PIN, combined risk from ${challengeThreshold} to below ${blockThreshold} requires verification. ` +
    `Scores of ${blockThreshold} or more block payment. A dash means no combined score was recorded.`;
  document.getElementById("totalCount").textContent = summary.total;
  document.getElementById("successCount").textContent = summary.successful;
  document.getElementById("failedCount").textContent = summary.failed;
  document.getElementById("blockedCount").textContent = summary.blocked;
  document.getElementById("highRiskCount").textContent = summary.highRisk;
}

function riskClass(risk) {
  if (risk == null || !Number.isFinite(Number(risk)) || !riskPolicy) return "muted";
  if (risk >= riskPolicy.blockThreshold) return "risk-high";
  if (risk >= riskPolicy.challengeThreshold) return "risk-med";
  return "risk-low";
}

function renderTable(list) {
  const body = document.getElementById("transactionsBody");
  body.replaceChildren();
  document.getElementById("tableEmpty").classList.toggle("hidden", list.length !== 0);
  document.getElementById("transactionsTableWrap").classList.toggle("hidden", list.length === 0);
  list.forEach(tx => body.appendChild(renderTransactionRow(tx)));
}

function renderTransactionRow(tx) {
  const row = createUiElement("tr");
  appendTextCell(row, tx.transactionId ?? tx.id ?? "—", "", true);
  appendTextCell(row, tx.userName ?? tx.userId ?? "—");
  appendTextCell(row, tx.userEmail ?? "—");
  appendTextCell(row, formatCurrency(tx.amount), "amount");
  appendTextCell(row, formatLocation(tx.latitude, tx.longitude), "location");

  const risk = tx.combinedRisk;
  const riskCell = createUiElement("td");
  riskCell.appendChild(createUiElement("span", "risk-score " + riskClass(risk),
    risk == null ? "—" : Number(risk).toFixed(2)));
  row.appendChild(riskCell);
  appendTextCell(row, tx.riskScore ?? "—");

  const rulesCell = createUiElement("td");
  rulesCell.appendChild(renderRules(tx.triggeredRules));
  row.appendChild(rulesCell);

  const behaviorCell = createUiElement("td");
  behaviorCell.appendChild(renderBehaviorButton(tx));
  row.appendChild(behaviorCell);

  const statusCell = createUiElement("td");
  statusCell.appendChild(createStatusBadge(tx));
  row.appendChild(statusCell);
  appendTextCell(row, formatDate(tx.createdAt ?? tx.transactionTime ?? tx.timestamp), "muted");
  return row;
}

function behaviorClass(category) {
  switch (normalizeBehaviorCategory(category)) {
    case "NORMAL": return "behavior-normal";
    case "SLIGHTLY_ABNORMAL": return "behavior-slightly-abnormal";
    case "HIGHLY_ABNORMAL": return "behavior-highly-abnormal";
    default: return "behavior-unavailable";
  }
}

function renderBehaviorButton(tx) {
  const category = getBehaviorCategory(tx);
  if (!category) {
    return createUiElement("span", "behavior-button behavior-unavailable", "Not available");
  }
  const button = createUiElement("button", "behavior-button " + behaviorClass(category),
    formatBehaviorCategory(category));
  button.type = "button";
  button.dataset.behaviorTransactionId = String(tx.transactionId ?? tx.id ?? "");
  return button;
}

function renderRules(rules) {
  const container = createUiElement("div", "rules");
  const list = Array.isArray(rules) ? rules : (rules ? [rules] : []);
  if (list.length === 0) {
    container.appendChild(createUiElement("span", "muted", "None"));
  } else {
    list.forEach(rule => container.appendChild(createUiElement("span", "rule-tag", rule)));
  }
  return container;
}

function getBehaviorObject(tx) {

  /*
   * Supports the most likely backend response
   * structures without creating any values.
   */

  return (
    tx.pythonBehavior ??
    tx.behaviorAnalysis ??
    tx.behavior ??
    tx.pythonBehaviorAnalysis ??
    tx
  );

}

function getBehaviorCategory(tx) {

  const behavior =
    getBehaviorObject(tx);

  return (
    behavior.behaviorCategory ??
    behavior.behavior_category ??
    behavior.category ??
    null
  );

}

function getBehavioralRisk(tx) {

  const behavior =
    getBehaviorObject(tx);

  return (
    behavior.behavioralRisk ??
    behavior.behavioral_risk ??
    behavior.pythonBehavioralRisk ??
    null
  );

}

function getBehaviorMetric(tx, ...keys) {

  const behavior =
    getBehaviorObject(tx);

  for (const key of keys) {

    if (
      behavior[key] !== undefined &&
      behavior[key] !== null
    ) {

      return behavior[key];

    }

  }

  return null;

}

const BEHAVIOR_FIELDS = [
  ["behaviorAverageAmount", formatCurrencyOrDash, "averageAmount", "average_amount"],
  ["behaviorMaximumAmount", formatCurrencyOrDash, "maximumAmount", "maximum_amount", "maxAmount", "max_amount"],
  ["behaviorMinimumAmount", formatCurrencyOrDash, "minimumAmount", "minimum_amount", "minAmount", "min_amount"],
  ["behaviorTransactionCount", formatNumber, "transactionCount", "transaction_count"],
  ["behaviorSuccessfulTransactions", formatNumber, "successfulTransactions", "successful_transactions"],
  ["behaviorFailedTransactions", formatNumber, "failedTransactions", "failed_transactions"],
  ["behaviorFailedTransactionRatio", formatPercentage, "failedTransactionRatio", "failed_transaction_ratio"],
  ["behaviorAmountDeviation", formatPercentage, "amountDeviationPercentage", "amount_deviation_percentage", "amountDeviation", "amount_deviation"],
  ["behaviorAmountRisk", formatNumber, "amountBehaviorRisk", "amount_behavior_risk"],
  ["behaviorFailureRisk", formatNumber, "failureBehaviorRisk", "failure_behavior_risk"],
  ["behaviorFrequencyRisk", formatNumber, "frequencyBehaviorRisk", "frequency_behavior_risk"],
  ["behaviorLocationRisk", formatNumber, "locationBehaviorRisk", "location_behavior_risk"]
];

function openBehaviorModal(tx) {
  const transactionId = tx.transactionId ?? tx.id ?? "—";
  document.getElementById("behaviorTransactionId").textContent = `Transaction: ${transactionId}`;
  setBehaviorCategory(getBehaviorCategory(tx));
  document.getElementById("behavioralRisk").textContent = formatNumber(getBehavioralRisk(tx));
  for (const [id, formatter, ...keys] of BEHAVIOR_FIELDS) {
    document.getElementById(id).textContent = formatter(getBehaviorMetric(tx, ...keys));
  }
  const dialog = document.getElementById("behaviorModalOverlay");
  if (!dialog.open) dialog.showModal();
  document.body.style.overflow = "hidden";
}

function closeBehaviorModal() {

  const dialog = document.getElementById("behaviorModalOverlay");
  if (dialog.open) dialog.close();

}

function setBehaviorCategory(category) {
  const element = document.getElementById("behaviorCategory");
  element.textContent = category ? formatBehaviorCategory(category) : "Not available";
  element.className = "behavior-category-value";
  if (category) element.classList.add(behaviorClass(category));
}

function normalizeBehaviorCategory(value) {

  return String(value || "")
    .trim()
    .toUpperCase()
    .replace(/[\s-]+/g, "_");

}

function formatBehaviorCategory(value) {

  const normalized =
    normalizeBehaviorCategory(
      value
    );

  switch (normalized) {

    case "NORMAL":
      return "NORMAL";

    case "SLIGHTLY_ABNORMAL":
      return "SLIGHTLY ABNORMAL";

    case "HIGHLY_ABNORMAL":
      return "HIGHLY ABNORMAL";

    default:
      return String(value);

  }

}

function formatNumber(value) {

  if (
    value === null ||
    value === undefined ||
    value === ""
  ) {

    return "—";

  }

  const number =
    Number(value);

  return Number.isFinite(number)
    ? number.toLocaleString("en-IN", {
        maximumFractionDigits: 2
      })
    : String(value);

}

function formatPercentage(value) {

  if (
    value === null ||
    value === undefined ||
    value === ""
  ) {

    return "—";

  }

  const number =
    Number(value);

  if (!Number.isFinite(number)) {

    return String(value);

  }

  return `${number.toLocaleString(
    "en-IN",
    {
      maximumFractionDigits: 2
    }
  )}%`;

}

function formatCurrencyOrDash(value) {

  if (
    value === null ||
    value === undefined ||
    value === ""
  ) {

    return "—";

  }

  return formatCurrency(value);

}

function setLoading(loading) {

  document
    .getElementById("tableLoading")
    .classList
    .toggle(
      "hidden",
      !loading
    );

  if (loading) {

    document
      .getElementById("transactionsTableWrap")
      .classList
      .add("hidden");

    document
      .getElementById("tableEmpty")
      .classList
      .add("hidden");

  }

  const btn =
    document.getElementById(
      "refreshTransactions"
    );

  btn.disabled = loading;

}

function showAdminAlert(message, type) {

  const box =
    document.getElementById(
      "adminAlert"
    );

  box.textContent = message;

  box.className =
    `alert alert-${type}`;

}

function hideAdminAlert() {

  document
    .getElementById("adminAlert")
    .classList
    .add("hidden");

}

function formatCurrency(value) {

  const n =
    Number(value);

  return Number.isFinite(n)
    ? new Intl.NumberFormat(
        "en-IN",
        {
          style: "currency",
          currency: "INR",
          maximumFractionDigits: 2
        }
      ).format(n)
    : "—";

}

function formatLocation(lat, lng) {

  if (
    lat == null ||
    lng == null
  ) {

    return "—";

  }

  return `${Number(lat).toFixed(4)}, ${Number(lng).toFixed(4)}`;

}

function formatDate(value) {

  if (!value) {

    return "—";

  }

  const date =
    new Date(value);

  return Number.isNaN(
    date.getTime()
  )
    ? String(value)
    : date.toLocaleString(
        "en-IN",
        {
          dateStyle: "medium",
          timeStyle: "short"
        }
      );

}

/*
 * IMPORTANT:
 *
 * Because the Behavior button is generated dynamically,
 * we use event delegation on the table body.
 *
 * This also means the button keeps working after:
 * - searching
 * - sorting
 * - filtering
 * - refreshing
 */

document.addEventListener("click", event => {

  const button =
    event.target?.closest?.(
      "[data-behavior-transaction-id]"
    );

  if (!button) return;

  const transactionId =
    button.dataset.behaviorTransactionId;

  const transaction =
    pageTransactions.find(
      tx =>
        String(
          tx.transactionId ??
          tx.id ??
          ""
        ) === String(transactionId)
    );

  if (!transaction) {

    showAdminAlert(
      "Could not find the selected transaction.",
      "error"
    );

    return;

  }

  openBehaviorModal(transaction);

});
