// Treat all API-provided strings as text. CSS classes are selected by the application.
function createUiElement(tag, className = "", text) {
  const element = document.createElement(tag);
  if (className) element.className = className;
  if (text !== undefined) element.textContent = String(text);
  return element;
}

function appendTextCell(row, value, className = "", emphasize = false) {
  const cell = createUiElement("td", className);
  if (emphasize) {
    cell.appendChild(createUiElement("strong", "", value));
  } else {
    cell.textContent = String(value);
  }
  row.appendChild(cell);
  return cell;
}

function transactionStatus(tx) {
  return String(tx.status || tx.decision || "UNKNOWN").toUpperCase();
}

function statusClass(status) {
  switch (status) {
    case "SUCCESS": return "status-success";
    case "FAILED": return "status-failed";
    case "BLOCKED": return "status-blocked";
    case "SECURITY_CHALLENGE_REQUIRED": return "status-security_challenge_required";
    default: return "status-unknown";
  }
}

function transactionStatusLabel(tx, deadlineReached = false) {
  if (tx.challengeExpired) return "Cancelled (expired)";
  if (deadlineReached) return "Time limit reached";
  const status = transactionStatus(tx);
  return status === "SECURITY_CHALLENGE_REQUIRED" ? "Verification required" : status;
}

function createStatusBadge(tx, label = transactionStatusLabel(tx)) {
  return createUiElement("span", "status-badge " + statusClass(transactionStatus(tx)), label);
}
