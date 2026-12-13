import http from "k6/http";
import { check, sleep } from "k6";
import { Counter } from "k6/metrics";

export const cartGet200 = new Counter("cart_get_200");
export const cartGetError = new Counter("cart_get_error");
export const cartAdd200 = new Counter("cart_add_200");
export const cartAdd409Conflict = new Counter("cart_add_409_conflict");
export const cartAdd409ConcurrentUpdate = new Counter("cart_add_409_concurrent_update");
export const cartAdd409ConcurrencyConflict = new Counter("cart_add_409_concurrency_conflict");
export const cartAdd409Other = new Counter("cart_add_409_other");
export const cartAddHttp5xx = new Counter("cart_add_http_5xx");
export const cartAddOtherError = new Counter("cart_add_other_error");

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

function extractErrorCode(res) {
  try {
    const body = JSON.parse(res.body);
    if (body && typeof body.code === "string" && body.code.length > 0) {
      return body.code;
    }
  } catch (e) {
    // Response is not JSON
  }
  return "UNKNOWN";
}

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
    if (resGet.status === 200) {
      cartGet200.add(1);
    } else {
      cartGetError.add(1);
    }
    check(resGet, { "GET /api/cart status is 200": (r) => r.status === 200 });
  } else {
    const foodId = ACTIVE_FOOD_IDS[Math.floor(Math.random() * ACTIVE_FOOD_IDS.length)];
    const resPost = http.post(
      `${BASE_URL}/api/cart/items`,
      JSON.stringify({ foodId, quantity: 1 }),
      { headers }
    );
    if (resPost.status === 200) {
      cartAdd200.add(1);
    } else if (resPost.status === 409) {
      const code = extractErrorCode(resPost);
      if (code === "CONFLICT") {
        cartAdd409Conflict.add(1);
      } else if (code === "CONCURRENT_UPDATE") {
        cartAdd409ConcurrentUpdate.add(1);
      } else if (code === "CONCURRENCY_CONFLICT") {
        cartAdd409ConcurrencyConflict.add(1);
      } else {
        cartAdd409Other.add(1);
      }
    } else if (resPost.status >= 500) {
      cartAddHttp5xx.add(1);
    } else {
      cartAddOtherError.add(1);
    }
    check(resPost, { "POST /api/cart/items status is 200": (r) => r.status === 200 });
  }

  sleep(0.05);
}
