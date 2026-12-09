import http from "k6/http";
import { check, sleep } from "k6";
import { Counter } from "k6/metrics";

export const checkoutDeadlocks = new Counter("checkout_deadlocks");
export const checkoutSuccess = new Counter("checkout_success");
export const checkoutConflicts409 = new Counter("checkout_conflicts_409");
export const checkoutEmptyCart400 = new Counter("checkout_empty_cart_400");
export const checkoutErrors = new Counter("checkout_errors");

export const options = {
  stages: [
    { duration: "5s", target: 5 },
    { duration: "15s", target: 10 },
    { duration: "15s", target: 20 },
    { duration: "5s", target: 0 },
  ],
};

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";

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

  // 1. Add item to cart
  const foodId = Math.floor(Math.random() * 5) + 14; // foods 14..18 have abundant stock
  http.post(
    `${BASE_URL}/api/cart/items`,
    JSON.stringify({ foodId, quantity: 1 }),
    { headers }
  );

  // 2. Checkout order
  const checkoutPayload = JSON.stringify({
    orderType: "DINE_IN",
    tableNumber: `T-${__VU}`,
    paymentMethod: "CASH",
  });

  const resOrder = http.post(`${BASE_URL}/api/orders`, checkoutPayload, {
    headers,
  });

  if (resOrder.status === 201) {
    checkoutSuccess.add(1);
  } else if (resOrder.status === 409) {
    checkoutConflicts409.add(1);
  } else if (resOrder.status === 400) {
    checkoutEmptyCart400.add(1);
  } else if (resOrder.status >= 500) {
    checkoutDeadlocks.add(1);
  } else {
    checkoutErrors.add(1);
  }

  check(resOrder, {
    "POST /api/orders status is 201/400/409": (r) =>
      r.status === 201 || r.status === 400 || r.status === 409,
    "POST /api/orders zero HTTP 5xx": (r) => r.status < 500,
  });

  sleep(0.1);
}
