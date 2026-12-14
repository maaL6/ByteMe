// Kịch bản gốc của pha 1 (kaggle/script/byteme_kaggle_benchmark.ipynb, cell 3), giữ nguyên
// để số pha 2 so được với mốc P95 = 8,56 s. Chỉ thêm tag theo endpoint để tách số liệu.
import http from "k6/http";
import { check, sleep, group } from "k6";

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
const SCALE = Number(__ENV.VU_SCALE || 1);
const T = Number(__ENV.TIME_SCALE || 1);
const dur = (s) => `${Math.max(1, Math.round(s * T))}s`;

export const options = {
  stages: [
    { duration: dur(30), target: Math.round(50 * SCALE) },
    { duration: dur(60), target: Math.round(200 * SCALE) },
    { duration: dur(60), target: Math.round(500 * SCALE) },
    { duration: dur(30), target: 0 },
  ],
  thresholds: {
    http_req_duration: ["p(95)<500", "p(99)<1200"],
    http_req_failed: ["rate<0.01"],
    // Ngưỡng giả (luôn đạt) chỉ để k6 xuất số theo từng endpoint vào summary.
    "http_req_duration{ep:foods}": ["max>=0"],
    "http_req_duration{ep:search}": ["max>=0"],
    "http_req_duration{ep:cart}": ["max>=0"],
    "http_req_duration{ep:login}": ["max>=0"],
    "http_reqs{ep:login}": ["count>=0"],
  },
  summaryTrendStats: ["avg", "min", "med", "p(90)", "p(95)", "p(99)", "max"],
};

export function setup() {
  const res = http.post(`${BASE_URL}/api/auth/token`, JSON.stringify({
    email: "an.customer@byteme.example", password: "ByteMeDemo!2026",
  }), { headers: { "Content-Type": "application/json" } });
  return { token: res.status === 200 ? JSON.parse(res.body).accessToken : null };
}

export default function (data) {
  group("Public Endpoints (Catalog & Search)", function () {
    const resFoods = http.get(`${BASE_URL}/api/foods`, { tags: { ep: "foods" } });
    check(resFoods, { "GET /api/foods status is 200": (r) => r.status === 200 });
    const resSearch = http.get(`${BASE_URL}/api/foods/search?q=ph%E1%BB%9F`, { tags: { ep: "search" } });
    check(resSearch, { "GET /api/foods/search status is 200": (r) => r.status === 200 });
  });
  if (data.token) {
    group("Protected Endpoints (Cart)", function () {
      const resCart = http.get(`${BASE_URL}/api/cart`, {
        headers: { Authorization: `Bearer ${data.token}` }, tags: { ep: "cart" },
      });
      check(resCart, { "GET /api/cart status is 200": (r) => r.status === 200 });
    });
  }
  group("Auth Token Generation", function () {
    const resToken = http.post(`${BASE_URL}/api/auth/token`, JSON.stringify({
      email: "binh.customer@byteme.example", password: "ByteMeDemo!2026",
    }), { headers: { "Content-Type": "application/json" }, tags: { ep: "login" } });
    check(resToken, { "POST /api/auth/token status is 200": (r) => r.status === 200 });
  });
  sleep(0.1);
}
