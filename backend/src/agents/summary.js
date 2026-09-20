// Deterministic natural-language summary (no LLM).
// Swap buildSummary() with an LLM response generator later.

export function buildSummary({ intent, city, identityOk, applications, eligibleSchemes, requiredDocuments, failed = [] }) {
  const lines = [];
  lines.push("Your request has been coordinated successfully.");
  lines.push("");
  if (identityOk) lines.push("✓ Your identity was verified.");
  for (const a of applications) {
    lines.push(`✓ ${a.service} application submitted (ID: ${a.id}, Status: ${a.status}).`);
  }
  if (eligibleSchemes?.length) {
    lines.push(`✓ ${eligibleSchemes.length} government schemes matched your profile.`);
  }
  if (failed.length) {
    lines.push("");
    for (const f of failed) lines.push(`⚠ ${f} needs attention (partial).`);
  }

  const nextSteps = [];
  const incApp = applications.find((a) => /income/i.test(a.service));
  if (requiredDocuments?.income?.length) {
    nextSteps.push(`Keep ready: ${requiredDocuments.income[0]}.`);
  }
  if (incApp) nextSteps.push(`Track application ${incApp.id} from Applications.`);
  if (eligibleSchemes?.length) nextSteps.push(`Review the ${eligibleSchemes.length} eligible schemes.`);
  if (!nextSteps.length) nextSteps.push("Track your applications from the Applications page.");

  const completed = (identityOk ? 1 : 0) + applications.length + (eligibleSchemes?.length ? 1 : 0);
  return {
    message: lines.join("\n"),
    completed,
    pending: failed.length,
    failed,
    nextSteps,
    intent,
    city,
  };
}
