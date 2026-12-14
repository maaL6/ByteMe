// Tiện ích chung cho các kịch bản pha 2.
import http from "k6/http";

export const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
export const PASSWORD = "ByteMeDemo!2026";
export const JSON_HEADERS = { "Content-Type": "application/json" };
// Số khách hàng benchmark do kaggle/dataset/bench-seed.sql sinh ra (cust1..custN).
export const BENCH_USERS = Number(__ENV.BENCH_USERS || 2000);

const VU_SCALE = Number(__ENV.VU_SCALE || 1);
const TIME_SCALE = Number(__ENV.TIME_SCALE || 1);
const dur = (s) => `${Math.max(1, Math.round(s * TIME_SCALE))}s`;

// Cùng hình dạng tải với pha 1: 30s lên 50 VU, 1m lên 200, 1m lên 500, 30s về 0.
export function standardStages() {
  return [
    { duration: dur(30), target: Math.max(1, Math.round(50 * VU_SCALE)) },
    { duration: dur(60), target: Math.max(1, Math.round(200 * VU_SCALE)) },
    { duration: dur(60), target: Math.max(1, Math.round(500 * VU_SCALE)) },
    { duration: dur(30), target: 0 },
  ];
}

// Ngưỡng SLA của đề bài + ngưỡng giả (luôn đạt) để k6 xuất số theo từng endpoint.
export function thresholdsFor(endpoints) {
  // Lọc theo scenario:default để loại các request trong setup() (đăng nhập trước) khỏi số đo.
  const t = {
    "http_req_duration{scenario:default}": ["p(95)<500", "p(99)<1200"],
    "http_req_failed{scenario:default}": ["rate<0.01"],
    "http_reqs{scenario:default}": ["count>=0"],
  };
  for (const ep of endpoints) {
    t[`http_req_duration{ep:${ep}}`] = ["max>=0"];
    t[`http_reqs{ep:${ep}}`] = ["count>=0"];
    t[`http_req_failed{ep:${ep}}`] = ["rate>=0"];
  }
  return t;
}

export const SUMMARY_STATS = ["avg", "min", "med", "p(90)", "p(95)", "p(99)", "max"];

export function benchEmail(n) {
  return `cust${n}@bench.byteme.example`;
}

export function login(email, tags) {
  return http.post(`${BASE_URL}/api/auth/token`, JSON.stringify({ email, password: PASSWORD }),
    { headers: JSON_HEADERS, tags: tags || { ep: "login" } });
}

export function bearer(token) {
  return { Authorization: `Bearer ${token}`, "Content-Type": "application/json" };
}
