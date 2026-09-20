export const citizen = {
  id: "CIT-2026-8841",
  name: "Aarav Sharma",
  dob: "1995-06-14",
  gender: "Male",
  state: "Tamil Nadu",
  city: "Chennai",
  pincode: "600028",
  mobile: "+91-98XXXXXX42",
  email: "aarav.s.demo@samanvay.ai",
  verified: true
};

export const schemes = [
  { id:"SCH-01", name:"PM Scholarship Scheme", dept:"Education", eligibility:"Income < 6L, Age 18-30", benefit:"₹50,000/year", match:true },
  { id:"SCH-02", name:"Skill Development Scheme", dept:"Skill India", eligibility:"Age 18-35, Unemployed", benefit:"Free training + stipend", match:true },
  { id:"SCH-03", name:"Housing Assistance Scheme", dept:"Housing & Urban Affairs", eligibility:"EWS, No pucca house", benefit:"₹2.5L subsidy", match:false },
  { id:"SCH-04", name:"Employment Support Scheme", dept:"Labour", eligibility:"Registered job seeker", benefit:"₹3,000/month", match:true },
  { id:"SCH-05", name:"Education Assistance Scheme", dept:"Social Welfare", eligibility:"SC/ST/OBC student", benefit:"Tuition waiver", match:false },
  { id:"SCH-06", name:"Mudra Yojana", dept:"Finance", eligibility:"Small entrepreneur", benefit:"Loan up to 10L", match:false },
];

export const documentsMap = {
  income_certificate: ["Identity Proof (Aadhaar - masked)", "Address Proof", "Income Proof (Salary slip / ITR)"],
  address_update: ["Identity Proof", "New Address Proof (Rent agreement / Utility bill)"],
  scholarship: ["Income Certificate", "Bonafide Certificate", "Bank Passbook"]
};

let applications = [
  { id:"SAM-INC-20491", service:"Income Certificate", dept:"Revenue Services", status:"Under Review", updated:"Today", createdAt: new Date(Date.now()-36e5).toISOString(), timeline:["Request Created","Documents Verified","Application Submitted","Department Review"] },
  { id:"SAM-ADR-10482", service:"Address Update", dept:"Identity Services", status:"Submitted", updated:"Today", createdAt: new Date(Date.now()-18e5).toISOString(), timeline:["Request Created","Documents Verified","Application Submitted"] },
  { id:"SAM-SCH-30121", service:"Skill Scheme", dept:"Welfare Services", status:"Eligible", updated:"Yesterday", createdAt: new Date(Date.now()-864e5).toISOString(), timeline:["Eligibility Checked","Eligible"] },
];

export function getApplications(){ return applications; }
export function addApplication(app){
  if (!app.createdAt) app.createdAt = new Date().toISOString();
  applications.unshift(app);
  return app;
}
export function getApplicationById(id){ return applications.find(a=>a.id===id) || null; }

// ---- Orchestration request history (in-memory; citizen + admin share it) ----
let requests = [];

export function addRequest(record){
  if (!record || !record.requestId) return record;
  const idx = requests.findIndex((r) => r.requestId === record.requestId);
  if (idx >= 0) {
    requests[idx] = { ...requests[idx], ...record };
  } else {
    requests.unshift(record);
    if (requests.length > 50) requests.length = 50;
  }
  return record;
}
export function getRequests(){
  return requests.map((r) => ({
    requestId: r.requestId,
    query: r.request?.text || r.query,
    city: r.request?.city,
    intent: r.plan?.intent,
    status: r.status,
    durationMs: r.durationMs || 0,
    timestamp: r.timestamp,
    applications: (r.applications || []).map((a) => ({ id: a.id, service: a.service, status: a.status })),
    toolCalls: (r.toolCalls || []).length,
    tasks: (r.plan?.tasks || []).length,
  }));
}
export function getRequestById(id){ return requests.find((r) => r.requestId === id) || null; }


export const servicesRegistry = [
  { name:"Identity Verification", dept:"Identity Services", connector:"IdentityConnector", api:"/api/gov/identity/verify", status:"SIMULATED", simulated:true, tools:["verify_identity"] },
  { name:"Address Update", dept:"Address Services", connector:"AddressConnector", api:"/api/gov/address/update", status:"SIMULATED", simulated:true, tools:["update_address","get_required_documents"] },
  { name:"Income Certificate", dept:"Revenue Services", connector:"RevenueConnector", api:"/api/gov/income-certificate/apply", status:"SIMULATED", simulated:true, tools:["get_required_documents","apply_income_certificate","check_application_status"] },
  { name:"Scheme Eligibility", dept:"Welfare Services", connector:"WelfareConnector", api:"/api/gov/schemes/eligibility", status:"SIMULATED", simulated:true, tools:["get_scheme_eligibility"] },
  { name:"Application Status", dept:"Central Registry", connector:"CentralRegistryConnector", api:"/api/gov/application/:id", status:"SIMULATED", simulated:true, tools:["check_application_status"] },
];
