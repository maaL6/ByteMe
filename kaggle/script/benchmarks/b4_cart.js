import http from "k6/http";
import { check, sleep } from "k6";

export const options = {
  stages: [
    { duration: "10s", target: 20 },
    { duration: "20s", target: 50 },
    { duration: "20s", target: 100 },
    { duration: "10s", target: 0 },
  ],
  thresholds: {
    http_req_duration: ["p(95)<300", "p(99)<600"],
    http_req_failed: ["rate<0.01"],
  },
};

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
// Exclude foodId 12 (INACTIVE in seed.sql) so B4 measures cart concurrency fairly.
const ACTIVE_FOOD_IDS = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 14, 15, 16, 17, 18];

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
  if (!data.tokens || data.tokens.length === 0) return;
  const token = data.tokens[__VU % data.tokens.length];
  const headers = {
    "Content-Type": "application/json",
    Authorization: `Bearer ${token}`,
  };

  const action = Math.random();
  if (action < 0.5) {
    const resGet = http.get(`${BASE_URL}/api/cart`, { headers });
    check(resGet, { "GET /api/cart status is 200": (r) => r.status === 200 });
  } else {
    const foodId = ACTIVE_FOOD_IDS[Math.floor(Math.random() * ACTIVE_FOOD_IDS.length)];
    const resPost = http.post(
      `${BASE_URL}/api/cart/items`,
      JSON.stringify({ foodId, quantity: 1 }),
      { headers }
    );
    check(resPost, { "POST /api/cart/items status is 200": (r) => r.status === 200 });
  }

  sleep(0.05);
}
