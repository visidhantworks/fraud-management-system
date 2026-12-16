let userLatitude = null;
let userLongitude = null;
let historyPage = 0;
let historyCursors = [""];
let historyRequest = null;
let historyExpiryTimer = null;
let activeChallenge = null;
let challengeTimer = null;
let challengeBusy = false;
document.addEventListener("DOMContentLoaded", () => {
  const user = requireAuth("USER");
  if (!user) return;

  setIdentity(user);
  setupPayment(user.userId);
  setupChallenge();
  getUserLocation();
  setupHistory();

});

function setIdentity(user) {
  const name = user.name || "User";
  const initial = name.charAt(0).toUpperCase();
  ["sidebarName", "welcomeName"].forEach(id => {
    const el = document.getElementById(id);
    if (el) el.textContent = name;
  });
  ["sidebarAvatar", "topAvatar"].forEach(id => {
    const el = document.getElementById(id);
    if (el) el.textContent = initial;
  });
  const role = document.getElementById("sidebarRole");
  if (role) role.textContent = user.role || "USER";
}


const PENDING = "SECURITY_CHALLENGE_REQUIRED";

function setupPayment(userId) {
  const form = document.getElementById("paymentForm");
  const button = document.getElementById("paymentButton");
  const pinField = document.getElementById("pin");
  const amountField = document.getElementById("amount");
  const retryNotice = document.getElementById("paymentRetryNotice");
  const restored = pendingPayment(userId);
  if (restored) amountField.value = restored.amount;
  function updateRetryNotice() {
    const pending = pendingPayment(userId);
    retryNotice.classList.toggle("hidden", !pending);
    if (pending) retryNotice.textContent = "A previous payment may have completed. Retry the same amount to retrieve its result without creating a duplicate, or review your history.";
  }
  updateRetryNotice();
  form.addEventListener("submit", async (event) => {
    event.preventDefault();
    if (button.disabled) return;

    const amount = Number(amountField.value);
    const pin = pinField.value;
    if (!Number.isFinite(amount) || amount <= 0 || !amountField.checkValidity() || !pin) {
      showAlert("Please enter a valid amount and PIN.", "error");
      return;
    }
    const pending = pendingPayment(userId);
    if ((userLatitude === null || userLongitude === null) && pending?.amount !== amount) {
      showAlert("Location is not available. Please allow location access.", "error");
      return;
    }

    let attempt;
    try {
      attempt = preparePaymentAttempt(userId, amount, userLatitude, userLongitude, () =>
        window.confirm("A previous payment may still have completed. Check your transaction history before starting a different payment. Continue with a new payment?"));
    } catch (_) {
      showAlert("Unable to save a safe payment retry key. Please enable browser storage.", "error");
      return;
    }
    if (!attempt) return;
    setButtonLoading(button, true, "Processing…");
    try {
      const result = await API.makePayment({...attempt, pin});
      if (!result?.transactionId || !["SUCCESS", "FAILED", "BLOCKED", PENDING].includes(result.status)) {
        throw new Error("Payment response was incomplete. Retry the same amount to check the existing payment.");
      }
      clearPaymentAttempt(userId, attempt.idempotencyKey);
      captureChallengeDeadline(result);
      form.reset();
      renderPaymentResult(result);
      void loadMyTransactions();
      if (result.status === PENDING) openChallenge(result);
    } catch (error) {
      if (isConfirmedPaymentError(error)) clearPaymentAttempt(userId, attempt.idempotencyKey);
      if (error.data?.code === "IDEMPOTENCY_CONFLICT") {
        void loadMyTransactions();
      }
      if (error.data?.code === "INVALID_PIN") {
        pinField.value = "";
        pinField.focus();
        void loadMyTransactions();
      } else if (error.status === 401 || error.data?.code === "PAYMENT_BLOCKED") {
        return; // apiFetch is redirecting to sign-in.
      }
      renderPaymentError(error);
    } finally {
      updateRetryNotice();
      setButtonLoading(button, false, "Make Payment");
    }
  });
}

function setupChallenge() {
  const dialog = document.getElementById("securityChallenge");
  const form = document.getElementById("securityChallengeForm");
  const input = document.getElementById("securityAnswer");
  const verify = document.getElementById("securityVerifyButton");
  const later = document.getElementById("securityCancelButton");
  const message = document.getElementById("securityChallengeMessage");

  later.addEventListener("click", () => dialog.close());
  dialog.addEventListener("cancel", event => {
    if (verify.disabled) event.preventDefault();
  });
  dialog.addEventListener("close", () => {
    stopChallengeCountdown();
    activeChallenge = null;
    form.reset();
    delete dialog.dataset.transactionId;
  });
  form.addEventListener("submit", async event => {
    event.preventDefault();
    const transactionId = dialog.dataset.transactionId;
    if (!transactionId || challengeBusy) return;
    if (activeChallenge && challengeExpired(activeChallenge)) {
      void confirmChallengeExpiration(activeChallenge);
      return;
    }
    if (verify.disabled) return;
    const answer = input.value.trim();
    if (!answer) {
      message.textContent = "Enter your answer to verify this payment.";
      message.classList.remove("hidden");
      input.focus();
      return;
    }

    challengeBusy = true;
    setButtonLoading(verify, true, "Verifying…");
    later.disabled = input.disabled = true;
    message.classList.add("hidden");
    try {
      const result = await API.verifySecurityChallenge({transactionId, answer});
      dialog.close();
      renderPaymentResult(result);
      void loadMyTransactions(historyPage);
    } catch (error) {
      if (error.status === 401 || error.data?.code === "PAYMENT_BLOCKED") return;
      if (error.data?.code === "PAYMENT_FAILED") {
        // Another tab may already have resolved this challenge.
        dialog.close();
        document.getElementById("paymentResult").classList.add("hidden");
        showAlert(error.message, "error");
        void loadMyTransactions(historyPage);
      } else {
        message.textContent = error.message || "Unable to verify this payment. Please try again.";
        message.classList.remove("hidden");
      }
    } finally {
      challengeBusy = false;
      input.value = "";
      later.disabled = input.disabled = false;
      setButtonLoading(verify, false, "Verify");
      // A lost verification response may coincide with the deadline. Ask the
      // server whether the payment was approved before displaying cancellation.
      if (dialog.open && activeChallenge && challengeExpired(activeChallenge)) {
        void confirmChallengeExpiration(activeChallenge);
      }
    }
  });
}

// Translate the server's remaining duration into a browser-monotonic deadline.
// This avoids prematurely cancelling a challenge because the device clock differs.
function captureChallengeDeadline(tx, now = performance.now(), wallNow = Date.now()) {
  if (tx.status !== PENDING || Number.isFinite(tx.localChallengeDeadline)) return tx;
  const remaining = Number.isFinite(tx.challengeRemainingMillis) ? tx.challengeRemainingMillis
    : Date.parse(tx.challengeExpiresAt) - wallNow;
  if (Number.isFinite(remaining)) tx.localChallengeDeadline = now + Math.max(0, remaining);
  return tx;
}

function challengeRemainingMillis(tx, now = performance.now()) {
  captureChallengeDeadline(tx, now);
  return Number.isFinite(tx.localChallengeDeadline) ? Math.max(0, tx.localChallengeDeadline - now) : null;
}

function challengeExpired(tx, now = performance.now()) {
  return tx.challengeExpired === true || (tx.status === PENDING && challengeRemainingMillis(tx, now) === 0);
}

function formatChallengeCountdown(milliseconds) {
  const seconds = Math.max(0, Math.ceil(milliseconds / 1000));
  return `${String(Math.floor(seconds / 60)).padStart(2, "0")}:${String(seconds % 60).padStart(2, "0")}`;
}

function stopChallengeCountdown() {
  clearInterval(challengeTimer);
  challengeTimer = null;
}

function startChallengeCountdown(tx) {
  stopChallengeCountdown();
  activeChallenge = captureChallengeDeadline(tx);
  function tick() {
    const remaining = challengeRemainingMillis(tx);
    const label = document.getElementById("challengeExpiry");
    if (remaining === null) {
      label.textContent = "Verify within 2 minutes of the original payment.";
      return;
    }
    label.textContent = remaining > 0
      ? `Time remaining: ${formatChallengeCountdown(remaining)}`
      : "Time limit reached. Checking payment status…";
    if (remaining === 0) {
      stopChallengeCountdown();
      if (!challengeBusy) void confirmChallengeExpiration(tx);
    }
  }
  challengeTimer = setInterval(tick, 250);
  tick();
}

async function confirmChallengeExpiration(tx) {
  const dialog = document.getElementById("securityChallenge");
  if (challengeBusy || !dialog.open || dialog.dataset.transactionId !== tx.transactionId) return;
  const input = document.getElementById("securityAnswer");
  const verify = document.getElementById("securityVerifyButton");
  const later = document.getElementById("securityCancelButton");
  const message = document.getElementById("securityChallengeMessage");
  let pending = false;
  challengeBusy = true;
  stopChallengeCountdown();
  input.disabled = later.disabled = true;
  setButtonLoading(verify, true, "Checking…");
  try {
    const result = await API.getPaymentStatus(tx.transactionId);
    if (!result?.transactionId || !result.status) throw new Error("Payment status unavailable.");
    if (result.status === PENDING && !result.challengeExpired) {
      activeChallenge = captureChallengeDeadline(result);
      pending = true;
    } else {
      dialog.close();
      renderPaymentResult(result);
      void loadMyTransactions(historyPage);
    }
  } catch (error) {
    if (error.status === 401) return;
    message.textContent = "The time limit has passed. Unable to confirm payment status; check your history.";
    message.classList.remove("hidden");
    void loadMyTransactions(historyPage);
  } finally {
    challengeBusy = false;
    later.disabled = false;
    setButtonLoading(verify, false, "Verify");
    input.disabled = verify.disabled = dialog.open && !pending;
    if (dialog.open && pending) startChallengeCountdown(activeChallenge);
  }
}

function openChallenge(tx) {
  if (!tx.securityQuestion && !challengeExpired(tx)) {
    showAlert("No security question is configured for this account. Contact support.", "error");
    return;
  }
  const dialog = document.getElementById("securityChallenge");
  dialog.dataset.transactionId = tx.transactionId;
  document.getElementById("challengePayment").textContent = `${formatCurrency(tx.amount)} · ${tx.transactionId}`;
  document.getElementById("securityQuestion").textContent = tx.securityQuestion || "";
  document.getElementById("securityChallengeMessage").classList.add("hidden");
  const input = document.getElementById("securityAnswer");
  input.value = "";
  input.disabled = false;
  document.getElementById("securityVerifyButton").disabled = false;
  dialog.showModal();
  startChallengeCountdown(tx);
}

function renderPaymentResult(tx) {
  const status = tx.status;
  const panel = document.getElementById("paymentResult");
  const outcomes = {
    SUCCESS: ["success", "✓", "Payment Successful", "Success"],
    FAILED: ["failed", "×", "Payment Failed", "Failed"],
    BLOCKED: ["blocked", "!", "Payment Blocked", "Blocked"],
    [PENDING]: ["pending", "?", "Verification required", "Pending"]
  };
  const [style, icon, title, badge] = tx.challengeExpired
    ? ["failed", "×", "Payment cancelled", "Cancelled"]
    : outcomes[status] || ["pending", "?", "Check payment history", "Unknown"];

  panel.className = `panel result-panel result-${style}`;
  panel.innerHTML = `
    <div class="result-top">
      <div class="result-title">
        <div class="result-icon">${icon}</div>
        <div><span class="eyebrow">Transaction decision</span><h2>${title}</h2></div>
      </div>
      <span class="status-badge status-${escapeHtml(String(status).toLowerCase())}">${badge}</span>
    </div>
    <p class="muted">${escapeHtml(tx.message || "")}</p>
    <div class="result-grid">
      ${resultItem("Transaction ID", tx.transactionId)}
      ${resultItem("Amount", formatCurrency(tx.amount))}
      ${resultItem("Transaction Time", formatDate(tx.createdAt))}
    </div>`;
  if (status === PENDING && !challengeExpired(tx)) {
    panel.querySelector(".result-top").appendChild(verificationButton(tx));
  }
}

function verificationButton(tx) {
  const button = document.createElement("button");
  button.type = "button";
  button.className = "btn btn-secondary resume-challenge";
  button.textContent = "Verify payment";
  button.addEventListener("click", () => openChallenge(tx));
  return button;
}

function renderPaymentError(error) {
  const panel = document.getElementById("paymentResult");
  let title = "Payment Failed";
  let message = error.message;

  if (error.status === 403) {

    title = "Payment Declined";

    message = "We were unable to process this transaction due to security checks. Please try again later. If you believe this was declined in error, please contact your bank.";

} else if (error.status === 400) {

    title = "Payment Failed";

    message = "We were unable to complete this transaction. Please try again later.";

} else if (error.status === 404) {

    title = "Unable to Process Payment";

    message = "We were unable to process this transaction. Please try again later or contact your bank if the issue persists.";

} else if (error.data?.code === "INVALID_PIN") {

    title = "Incorrect PIN";

    message = "The PIN you entered is incorrect. Please verify your PIN and try again.";

}
  panel.className = "panel result-panel result-failed";
  panel.innerHTML = `<div class="result-title"><div class="result-icon">×</div><div><span class="eyebrow">TRANSACTION ERROR</span><h2>${escapeHtml(title)}</h2><p class="muted">${escapeHtml(message)}</p></div></div>`;
  panel.classList.remove("hidden");
}

function setupHistory() {
  document.getElementById("refreshHistory")?.addEventListener("click", () => loadMyTransactions());
  document.getElementById("historyPreviousPage").addEventListener("click", () => loadMyTransactions(historyPage - 1));
  document.getElementById("historyNextPage").addEventListener("click", () => loadMyTransactions(historyPage + 1));
  void loadMyTransactions();
}

async function loadMyTransactions(page = 0) {
  clearTimeout(historyExpiryTimer);
  if (page === 0) historyCursors = [""];
  if (page < 0 || historyCursors[page] === undefined) return;
  const cursor = historyCursors[page];
  historyRequest?.abort();
  const request = new AbortController();
  historyRequest = request;

  const tableWrap = document.getElementById("historyTableWrap");
  const tbody = document.getElementById("historyBody");
  const emptyState = document.getElementById("historyEmpty");
  const pagination = document.getElementById("historyPagination");

  emptyState.classList.add("hidden");
  pagination.classList.add("hidden");
  tbody.innerHTML = '<tr><td colspan="5">Loading your transactions...</td></tr>';
  tableWrap.classList.remove("hidden");

  try {
    const response = await API.getMyTransactionPage(page, request.signal, cursor);
    if (historyRequest !== request) return;

    historyPage = page;
    historyCursors = historyCursors.slice(0, page + 1);
    if (response.hasNext && response.nextCursor) historyCursors[page + 1] = response.nextCursor;
    emptyState.textContent = "No transactions found.";
    const visible = response.transactions.map(tx => captureChallengeDeadline(tx));
    renderTransactionHistory(visible);
    // Refresh at the nearest deadline even if the user chose Verify later.
    const remaining = visible.filter(tx => tx.status === PENDING)
      .map(tx => challengeRemainingMillis(tx)).filter(ms => ms !== null);
    if (remaining.length) {
      historyExpiryTimer = setTimeout(() => loadMyTransactions(historyPage),
        Math.max(2500, Math.min(...remaining) + 250));
    }
    document.getElementById("historyPreviousPage").disabled = historyPage === 0;
    document.getElementById("historyNextPage").disabled = !response.nextCursor;
    document.getElementById("historyPageNumber").textContent = `Page ${historyPage + 1}`;
    pagination.classList.toggle("hidden", !historyPage && !response.hasNext);
  } catch (error) {
    if (historyRequest !== request) return;

    tableWrap.classList.add("hidden");
    emptyState.textContent = "Unable to load your transactions.";
    emptyState.classList.remove("hidden");
  }
}

function renderTransactionHistory(transactions) {

  const tableWrap = document.getElementById("historyTableWrap");
  const tbody = document.getElementById("historyBody");
  const emptyState = document.getElementById("historyEmpty");

  if (!tableWrap || !tbody || !emptyState) return;

  if (!Array.isArray(transactions) || transactions.length === 0) {

    tableWrap.classList.add("hidden");
    emptyState.classList.remove("hidden");

    return;
  }

  emptyState.classList.add("hidden");
  tableWrap.classList.remove("hidden");

  tbody.innerHTML = transactions.map(tx => {

    const status = String(tx.status || "UNKNOWN").toUpperCase();

    return `
      <tr>

        <td>
          <strong>${escapeHtml(tx.transactionId || "—")}</strong>
        </td>

        <td>
          <strong>${formatCurrency(tx.amount)}</strong>
        </td>

        <td>
          ${escapeHtml(formatLocation(tx.latitude, tx.longitude))}
        </td>

        <td>
          <span class="status-badge status-${status.toLowerCase()}">
            ${tx.challengeExpired ? "Cancelled (expired)" : challengeExpired(tx) ? "Time limit reached" : status === PENDING ? "Verification required" : escapeHtml(status)}
          </span>
        </td>

        <td>
          ${escapeHtml(formatDate(tx.createdAt))}
        </td>

      </tr>
    `;

  }).join("");
  transactions.forEach((tx, index) => {
    if (tx.status === PENDING && !challengeExpired(tx)) {
      tbody.rows[index].cells[3].appendChild(verificationButton(tx));
    }
  });
}

function resultItem(label, value) {
  return `<div class="result-item"><span>${escapeHtml(label)}</span><strong>${escapeHtml(String(value ?? "—"))}</strong></div>`;
}
function formatCurrency(value) {
  const n = Number(value);
  return Number.isFinite(n) ? new Intl.NumberFormat("en-IN", {style:"currency", currency:"INR", maximumFractionDigits:2}).format(n) : "—";
}
function formatLocation(lat, lng) {
  if (lat == null || lng == null) return "—";
  return `${Number(lat).toFixed(4)}, ${Number(lng).toFixed(4)}`;
}
function formatDate(value) {
  if (!value) return "—";
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? String(value) : date.toLocaleString("en-IN", {dateStyle:"medium", timeStyle:"short"});
}
function formatRules(rules) {
  if (Array.isArray(rules)) return rules.length ? rules.join(", ") : "None";
  return rules || "None";
}
function setButtonLoading(button, loading, text) {
  button.disabled = loading;
  button.querySelector(".button-text").textContent = text;
  button.querySelector(".spinner").classList.toggle("hidden", !loading);
}
function showAlert(message, type) {
  const box = document.getElementById("globalAlert");
  box.textContent = message;
  box.className = `alert alert-${type}`;
  setTimeout(() => box.classList.add("hidden"), 4500);
}
function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, ch => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#039;'}[ch]));
}


function getUserLocation() {
    const locationStatus = document.getElementById("locationStatus");

    if (!navigator.geolocation) {
        locationStatus.textContent = "❌ Location is not supported by this browser.";
        return;
    }

    navigator.geolocation.getCurrentPosition(
        (position) => {
            userLatitude = position.coords.latitude;
            userLongitude = position.coords.longitude;

            locationStatus.textContent = "📍 Location detected";
        },
        (error) => {
            userLatitude = null;
            userLongitude = null;

            locationStatus.textContent =
                "❌ Location permission is required to make a payment.";
        }
    );
}

