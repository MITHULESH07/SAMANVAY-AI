// Field Extractor — structured extraction for synthetic government document formats
import { DOCUMENT_TYPES } from "./schemas.js";

function extractPattern(text, regex) {
  const match = text.match(regex);
  return match ? match[1].trim() : null;
}

export function extractFields(text = "", documentType = DOCUMENT_TYPES.UNKNOWN) {
  const fields = {};
  const lines = text.split("\n").map((l) => l.trim()).filter(Boolean);

  // Common extractions
  const citizenId = extractPattern(text, /Citizen ID\s*:\s*([A-Za-z0-9-]+)/i);
  if (citizenId) fields.citizenId = citizenId;

  const address = extractPattern(text, /(?:Address|Premises Address)\s*:\s*([^\n\r]+)/i);
  if (address) fields.address = address;

  const issueDate = extractPattern(text, /(?:Issue Date|Bill Date)\s*:\s*([0-9]{4}-[0-9]{2}-[0-9]{2}|[0-9]{2}-[0-9]{2}-[0-9]{4})/i);
  if (issueDate) fields.issueDate = issueDate;

  const validUntil = extractPattern(text, /Valid Until\s*:\s*([0-9]{4}-[0-9]{2}-[0-9]{2}|[0-9]{2}-[0-9]{2}-[0-9]{4})/i);
  if (validUntil) fields.validUntil = validUntil;

  switch (documentType) {
    case DOCUMENT_TYPES.INCOME_CERTIFICATE: {
      const certNum = extractPattern(text, /Certificate Number\s*:\s*([A-Za-z0-9-]+)/i);
      const name = extractPattern(text, /Name\s*:\s*([^\n\r]+)/i);
      const incomeStr = extractPattern(text, /Annual Income\s*:\s*[₹Rs.]*\s*([0-9,]+)/i);
      const income = incomeStr ? parseInt(incomeStr.replace(/,/g, ""), 10) : null;

      if (certNum) fields.certificateNumber = certNum;
      if (name) fields.name = name;
      if (income !== null && !isNaN(income)) fields.annualIncome = income;
      break;
    }

    case DOCUMENT_TYPES.ADDRESS_PROOF: {
      const consumerName = extractPattern(text, /(?:Consumer Name|Name)\s*:\s*([^\n\r]+)/i);
      const billDate = extractPattern(text, /Bill Date\s*:\s*([0-9]{4}-[0-9]{2}-[0-9]{2}|[0-9]{2}-[0-9]{2}-[0-9]{4})/i);
      const consumerNum = extractPattern(text, /Consumer Number\s*:\s*([A-Za-z0-9-]+)/i);

      if (consumerName) fields.consumerName = consumerName;
      if (billDate) fields.billDate = billDate;
      if (consumerNum) fields.consumerNumber = consumerNum;
      break;
    }

    case DOCUMENT_TYPES.COMMUNITY_CERTIFICATE: {
      const certNum = extractPattern(text, /Certificate Number\s*:\s*([A-Za-z0-9-]+)/i);
      const name = extractPattern(text, /(?:Applicant Name|Name)\s*:\s*([^\n\r]+)/i);
      const category = extractPattern(text, /(?:Community \/ Category|Community|Category)\s*:\s*([^\n\r]+)/i);

      if (certNum) fields.certificateNumber = certNum;
      if (name) fields.name = name;
      if (category) fields.category = category;
      break;
    }

    case DOCUMENT_TYPES.IDENTITY_DOCUMENT: {
      const idNum = extractPattern(text, /Identity Number\s*:\s*([^\n\r]+)/i);
      const name = extractPattern(text, /(?:Full Name|Name)\s*:\s*([^\n\r]+)/i);
      const dob = extractPattern(text, /Date of Birth\s*:\s*([0-9]{4}-[0-9]{2}-[0-9]{2})/i);
      const gender = extractPattern(text, /Gender\s*:\s*([A-Za-z]+)/i);

      if (idNum) fields.identityNumber = idNum;
      if (name) fields.name = name;
      if (dob) fields.dob = dob;
      if (gender) fields.gender = gender;
      break;
    }

    case DOCUMENT_TYPES.RESIDENCE_CERTIFICATE: {
      const certNum = extractPattern(text, /Certificate Number\s*:\s*([A-Za-z0-9-]+)/i);
      const name = extractPattern(text, /(?:Resident Name|Name)\s*:\s*([^\n\r]+)/i);
      const state = extractPattern(text, /State\s*:\s*([^\n\r]+)/i);
      const city = extractPattern(text, /City\s*:\s*([^\n\r]+)/i);

      if (certNum) fields.certificateNumber = certNum;
      if (name) fields.name = name;
      if (state) fields.state = state;
      if (city) fields.city = city;
      break;
    }

    default:
      break;
  }

  return fields;
}
