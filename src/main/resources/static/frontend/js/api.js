const API_BASE_URL = "";

class ApiError extends Error {

  constructor(
    status,
    message,
    data = null
  ) {
    super(message);

    this.name = "ApiError";
    this.status = status;
    this.data = data;
  }
}


function getToken() {
  return localStorage.getItem(
    "frm_token"
  );
}


function clearAuthStorage() {

  localStorage.removeItem(
    "frm_token"
  );

  localStorage.removeItem(
    "frm_user"
  );
}


function redirectToLogin(message) {
  clearAuthStorage();
  if (message) sessionStorage.setItem("frm_login_notice", message);
  if (!location.pathname.endsWith("login.html")) location.replace("login.html");
}


async function apiFetch(
  path,
  options = {}
) {

  const {
    authenticated = true,
    headers: customHeaders = {},
    ...fetchOptions
  } = options;


  const headers =
    new Headers(customHeaders);


  /*
   * Automatically set JSON content type
   * for JSON request bodies.
   */
  if (
    fetchOptions.body &&
    !(fetchOptions.body instanceof FormData) &&
    !headers.has("Content-Type")
  ) {
    headers.set(
      "Content-Type",
      "application/json"
    );
  }


  /*
   * Existing JWT authentication.
   */
  const token = authenticated ? getToken() : null;
  if (authenticated) {


    if (!token) {

      redirectToLogin();

      throw new ApiError(
        401,
        "Authentication required."
      );
    }


    headers.set(
      "Authorization",
      `Bearer ${token}`
    );
  }


  let response;


  try {

    response =
      await fetch(
        `${API_BASE_URL}${path}`,
        {
          ...fetchOptions,
          headers
        }
      );

  } catch (error) {

    if (error.name === "AbortError") throw error;

    throw new ApiError(
      0,
      "Unable to reach the server. Check your connection and try again."
    );
  }


  const data = await readResponseBody(response);

  /*
   * Handle HTTP errors.
   */
  if (!response.ok) {
    const message = data?.message || data?.error || data?.detail || friendlyHttpMessage(response.status);
    const sessionEnded = response.status === 401 && data?.code !== "INVALID_PIN";
    const blocked = response.status === 403 && data?.code === "PAYMENT_BLOCKED";

    // A delayed response from an old request must not clear a newer login.
    if (authenticated && token === getToken() && (sessionEnded || blocked)) {
      redirectToLogin(message);
    }
    throw new ApiError(response.status, message, data);
  }

  return data;
}


async function readResponseBody(response) {
  const contentType = response.headers.get("content-type") || "";
  try {
    return contentType.includes("application/json") ? await response.json() : await response.text();
  } catch {
    // A malformed or absent response body cannot invalidate the HTTP status.
    return null;
  }
}

function friendlyHttpMessage(
  status
) {

  switch (status) {

    case 400:
      return "The transaction could not be processed.";

    case 401:
      return "Authentication failed. Please sign in again.";

    case 403:
      return "This transaction was blocked or you are not authorized for this action.";

    case 404:
      return "The requested user or resource was not found.";

    case 409:
      return "The request conflicts with the current transaction state.";

    default:
      return "Something went wrong. Please try again.";
  }
}


// Store only the unconfirmed attempt's opaque key and non-secret payment fields.
// The same tab can safely retry after an uncertain response, even after reloading.
function pendingPayment(userId) {
  try {
    const stored = sessionStorage.getItem(`frm_payment_attempt_${userId}`);
    if (!stored) return null;
    const value = JSON.parse(stored);
    return value.idempotencyKey && Number.isFinite(value.amount)
      && Number.isFinite(value.latitude) && Number.isFinite(value.longitude) ? value : null;
  } catch {
    return null;
  }
}

function preparePaymentAttempt(userId, amount, latitude, longitude, confirmNew) {
  const pending = pendingPayment(userId);
  // Reuse the originally submitted coordinates (the browser's location may have drifted).
  if (pending && pending.amount === amount) return pending;
  if (pending && !confirmNew()) return null;
  const attempt = {idempotencyKey: crypto.randomUUID(), amount, latitude, longitude};
  sessionStorage.setItem(`frm_payment_attempt_${userId}`, JSON.stringify(attempt));
  return attempt;
}

function clearPaymentAttempt(userId, idempotencyKey) {
  if (pendingPayment(userId)?.idempotencyKey === idempotencyKey) {
    sessionStorage.removeItem(`frm_payment_attempt_${userId}`);
  }
}

function isConfirmedPaymentError(error) {
  // A generic block or expired session may have happened after an earlier response
  // was lost. Only discard the key when the actual payment decision is confirmed.
  return error.data?.code === "INVALID_PIN" || error.data?.code === "IDEMPOTENCY_CONFLICT"
    || (error.data?.code === "PAYMENT_BLOCKED" && Boolean(error.data.transactionId));
}

/* =========================================================
   API
   ========================================================= */

const API = {

  login: (
    email,
    password
  ) =>
    apiFetch(
      "/api/auth/login",
      {
        method: "POST",
        authenticated: false,
        body: JSON.stringify({
          email,
          password
        })
      }
    ),


  logout: () =>
    apiFetch(
      "/api/auth/logout",
      {
        method: "POST"
      }
    ),


  makePayment: (
    payload
  ) =>
    apiFetch(
      "/api/transactions",
      {
        method: "POST",
        body: JSON.stringify(
          payload
        )
      }
    ),


  /*
   * NEW SECURITY CHALLENGE ENDPOINT
   */
  verifySecurityChallenge: (
    payload
  ) =>
    apiFetch(
      "/api/transactions/security-challenge",
      {
        method: "POST",
        body: JSON.stringify(
          payload
        )
      }
    ),


  getPaymentStatus: (transactionId) =>
    apiFetch("/api/transactions/" + encodeURIComponent(transactionId) + "/status"),

  getAdminTransactions: () =>
    apiFetch(
      "/api/admin/transactions",
      {
        method: "GET"
      }
    ),


  getAdminTransactionPage: (params, signal) =>
    apiFetch("/api/admin/transactions/page?" + new URLSearchParams(params), { signal }),

  getMyTransactionPage: (page, signal, cursor = "") =>
    apiFetch("/api/transactions/my/page?" + new URLSearchParams({ page, cursor }), { signal }),

  getMyTransactions: () =>
    apiFetch(
      "/api/transactions/my",
      {
        method: "GET"
      }
    )
};


window.ApiError = ApiError;

window.apiFetch = apiFetch;

window.API = API;