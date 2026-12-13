import http from "k6/http";
import { check, sleep } from "k6";

export const options = {
  stages: [
    { duration: "15s", target: 50 },
    { duration: "30s", target: 100 },
    { duration: "30s", target: 200 },
    { duration: "15s", target: 0 },
  ],
  thresholds: {
    http_req_duration: ["p(95)<1000", "p(99)<2500"],
    http_req_failed: ["rate<0.02"],
  },
};

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
const QUERY_TERMS = [
  encodeURIComponent("phở"),
  encodeURIComponent("bún"),
  encodeURIComponent("cơm"),
  encodeURIComponent("trà"),
  encodeURIComponent("gà"),
];

export function setup() {
  const users = [
    "an.customer@byteme.example",
    "binh.customer@byteme.example",
    "chi.customer@byteme.example",
  ];
  const tokens = [];
  for (const email of users) {
    const res = http.post(
      `${BASE_URL}/api/auth/token`,
      JSON.stringify({ email, password: "ByteMeDemo!2026" }),
      { headers: { "Content-Type": "application/json" } }
    );
    if (res.status === 200) {
      tokens.push(JSON.parse(res.body).accessToken);
    }
  }
  return { tokens };
}

export default function (data) {
  const roll = Math.random();
  const token = data.tokens && data.tokens.length > 0
    ? data.tokens[__VU % data.tokens.length]
    : null;
  const authH = token
    ? {
        "Content-Type": "application/json",
        Authorization: `Bearer ${token}`,
      }
    : { "Content-Type": "application/json" };

  if (roll < 0.60) {
    // 60% Catalog browsing
    const res = http.get(`${BASE_URL}/api/foods`);
    check(res, { "GET /api/foods status 200": (r) => r.status === 200 });
  } else if (roll < 0.75) {
    // 15% Search
    const q = QUERY_TERMS[Math.floor(Math.random() * QUERY_TERMS.length)];
    const res = http.get(`${BASE_URL}/api/foods/search?q=${q}`);
    check(res, { "GET /api/foods/search status 200": (r) => r.status === 200 });
  } else if (roll < 0.85) {
    // 10% Cart read / update
    if (Math.random() < 0.5) {
      const res = http.get(`${BASE_URL}/api/cart`, { headers: authH });
      check(res, { "GET /api/cart status 200": (r) => r.status === 200 });
    } else {
      const foodId = Math.floor(Math.random() * 5) + 14;
      const res = http.post(
        `${BASE_URL}/api/cart/items`,
        JSON.stringify({ foodId, quantity: 1 }),
        { headers: authH }
      );
      check(res, { "POST /api/cart/items status 200": (r) => r.status === 200 });
    }
  } else if (roll < 0.95) {
    // 10% Orders list
    const res = http.get(`${BASE_URL}/api/orders?page=0&size=10`, { headers: authH });
    check(res, { "GET /api/orders status 200": (r) => r.status === 200 });
  } else {
    // 5% Auth login
    const res = http.post(
      `${BASE_URL}/api/auth/token`,
      JSON.stringify({
        email: "binh.customer@byteme.example",
        password: "ByteMeDemo!2026",
      }),
      { headers: { "Content-Type": "application/json" } }
    );
    check(res, { "POST /api/auth/token status 200": (r) => r.status === 200 });
  }

  sleep(0.05);
}
