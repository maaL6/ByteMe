import http from "k6/http";
import { check, sleep } from "k6";
import { Counter } from "k6/metrics";

// Cart-add counters (step 1 of checkout iteration)
export const cartAdd200 = new Counter("cart_add_200");
export const cartAdd409Conflict = new Counter("cart_add_409_conflict");
export const cartAdd409ConcurrentUpdate = new Counter("cart_add_409_concurrent_update");
export const cartAdd409ConcurrencyConflict = new Counter("cart_add_409_concurrency_conflict");
export const cartAdd409Other = new Counter("cart_add_409_other");
export const cartAddHttp5xx = new Counter("cart_add_http_5xx");
export const cartAddOtherError = new Counter("cart_add_other_error");

// Checkout counters (step 2: POST /api/orders)
export const checkoutSuccess = new Counter("checkout_success");
export const checkoutConflicts409 = new Counter("checkout_conflicts_409");
export const checkout409InsufficientStock = new Counter("checkout_409_insufficient_stock");
export const checkout409FoodUnavailable = new Counter("checkout_409_food_unavailable");
export const checkout409ConcurrentUpdate = new Counter("checkout_409_concurrent_update");
export const checkout409ConcurrencyConflict = new Counter("checkout_409_concurrency_conflict");
export const checkout409Conflict = new Counter("checkout_409_conflict");
export const checkout409Other = new Counter("checkout_409_other");
export const checkout400EmptyCart = new Counter("checkout_400_empty_cart");
export const checkout400Other = new Counter("checkout_400_other");
export const checkoutHttp5xx = new Counter("checkout_http_5xx");
export const checkoutOtherError = new Counter("checkout_other_error");

export const options = {
  stages: [
    { duration: "5s", target: 5 },
    { duration: "15s", target: 10 },
    { duration: "15s", target: 20 },
    { duration: "5s", target: 0 },
  ],
};

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";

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

  // 1. Add item to cart and classify response
  const foodId = Math.floor(Math.random() * 5) + 14; // foods 14..18
  const resCart = http.post(
    `${BASE_URL}/api/cart/items`,
    JSON.stringify({ foodId, quantity: 1 }),
    { headers }
  );

  if (resCart.status === 200) {
    cartAdd200.add(1);
  } else if (resCart.status === 409) {
    const cartCode = extractErrorCode(resCart);
    if (cartCode === "CONFLICT") {
      cartAdd409Conflict.add(1);
    } else if (cartCode === "CONCURRENT_UPDATE") {
      cartAdd409ConcurrentUpdate.add(1);
    } else if (cartCode === "CONCURRENCY_CONFLICT") {
      cartAdd409ConcurrencyConflict.add(1);
    } else {
      cartAdd409Other.add(1);
    }
  } else if (resCart.status >= 500) {
    cartAddHttp5xx.add(1);
  } else {
    cartAddOtherError.add(1);
  }

  check(resCart, {
    "POST /api/cart/items status is 200": (r) => r.status === 200,
    "POST /api/cart/items zero HTTP 5xx": (r) => r.status < 500,
  });

  // 2. Checkout order and classify response by HTTP status and business error code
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
    const code = extractErrorCode(resOrder);
    if (code === "INSUFFICIENT_STOCK") {
      checkout409InsufficientStock.add(1);
    } else if (code === "FOOD_UNAVAILABLE") {
      checkout409FoodUnavailable.add(1);
    } else if (code === "CONCURRENT_UPDATE") {
      checkout409ConcurrentUpdate.add(1);
    } else if (code === "CONCURRENCY_CONFLICT") {
      checkout409ConcurrencyConflict.add(1);
    } else if (code === "CONFLICT") {
      checkout409Conflict.add(1);
    } else {
      checkout409Other.add(1);
    }
  } else if (resOrder.status === 400) {
    const code = extractErrorCode(resOrder);
    if (code === "EMPTY_CART") {
      checkout400EmptyCart.add(1);
    } else {
      checkout400Other.add(1);
    }
  } else if (resOrder.status >= 500) {
    checkoutHttp5xx.add(1);
  } else {
    checkoutOtherError.add(1);
  }

  check(resOrder, {
    "POST /api/orders status is 201/400/409": (r) =>
      r.status === 201 || r.status === 400 || r.status === 409,
    "POST /api/orders zero HTTP 5xx": (r) => r.status < 500,
  });

  sleep(0.1);
}
